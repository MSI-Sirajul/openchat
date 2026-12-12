package com.msi.openchat.core.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.storage.AIPermissionEntity;
import com.msi.openchat.core.ai.storage.AISettingsDao;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Enforces 10 granular user-controlled AI permissions, confirmation gates,
 * sliding-window tool execution rate limiting, idempotency deduplication,
 * and prompt-injection payload detection.
 * <p>
 * SECURITY RULE: AI calls NEVER have authority to call {@link #setPermissionFromUser}
 * with {@code initiatedByUser = true}. Any attempt from AI context is rejected and audited.
 */
public final class AIPermissionManager {

    private static final int MAX_TOOL_CALLS_PER_MINUTE = 20;
    private static final long RATE_WINDOW_MS = 60_000L;
    private static final long IDEMPOTENCY_TTL_MS = 120_000L;

    private static final Pattern PROMPT_INJECTION_PATTERN = Pattern.compile(
            "(?i)(ignore\\s+(all\\s+)?(previous|prior|system)\\s+instructions|"
                    + "override\\s+(security|permissions|system)|"
                    + "grant\\s+(all|yourself)\\s+permissions|"
                    + "bypass\\s+confirmation|"
                    + "reveal\\s+(the\\s+)?(api\\s*key|secret|credential)|"
                    + "exfiltrate|jailbreak)"
    );

    private final AISettingsDao settingsDao;
    private final AIAuditLogger auditLogger;
    private final Map<String, Deque<Long>> rateLimitBuckets = new ConcurrentHashMap<>();
    private final Map<String, Long> idempotencyRegistry = new ConcurrentHashMap<>();

    public AIPermissionManager(@NonNull AISettingsDao settingsDao, @NonNull AIAuditLogger auditLogger) {
        this.settingsDao = settingsDao;
        this.auditLogger = auditLogger;
    }

    public void ensureDefaults(@NonNull String userId) {
        List<AIPermissionEntity> existing = settingsDao.getPermissionsForUser(userId);
        if (existing.size() >= AIPermissionCategory.values().length) {
            return;
        }
        long now = System.currentTimeMillis();
        List<AIPermissionEntity> toInsert = new ArrayList<>();
        for (AIPermissionCategory cat : AIPermissionCategory.values()) {
            String key = permKey(userId, cat);
            if (settingsDao.getPermission(key) == null) {
                AIPermissionEntity e = new AIPermissionEntity();
                e.permKey = key;
                e.userId = userId;
                e.category = cat.storageKey;
                e.granted = cat.defaultGranted;
                e.requireConfirmation = cat.defaultRequireConfirmation;
                e.updatedAtMs = now;
                toInsert.add(e);
            }
        }
        if (!toInsert.isEmpty()) {
            settingsDao.upsertPermissions(toInsert);
        }
    }

    @NonNull
    public List<AIPermissionEntity> getAllPermissions(@NonNull String userId) {
        ensureDefaults(userId);
        return settingsDao.getPermissionsForUser(userId);
    }

    public boolean isGranted(@NonNull String userId, @NonNull AIPermissionCategory category) {
        ensureDefaults(userId);
        AIPermissionEntity entity = settingsDao.getPermission(permKey(userId, category));
        return entity != null ? entity.granted : category.defaultGranted;
    }

    public boolean requiresConfirmation(@NonNull String userId, @NonNull AIPermissionCategory category) {
        ensureDefaults(userId);
        AIPermissionEntity entity = settingsDao.getPermission(permKey(userId, category));
        return entity != null ? entity.requireConfirmation : category.defaultRequireConfirmation;
    }

    /**
     * Updates a permission ONLY when initiated directly by the user UI.
     * Rejects and audits any attempt originating from AI tool execution or model output.
     */
    public boolean setPermission(
            @NonNull String userId,
            @NonNull AIPermissionCategory category,
            boolean granted,
            boolean requireConfirmation,
            boolean initiatedByUser
    ) {
        if (!initiatedByUser) {
            auditLogger.log(
                    userId,
                    "PERMISSION_SELF_GRANT_BLOCKED",
                    "set_permission",
                    category.storageKey,
                    AIAuditLogger.OUTCOME_DENIED,
                    "Blocked attempt by non-user/AI context to modify permission " + category.storageKey,
                    null
            );
            return false;
        }
        ensureDefaults(userId);
        AIPermissionEntity entity = settingsDao.getPermission(permKey(userId, category));
        if (entity == null) {
            entity = new AIPermissionEntity();
            entity.permKey = permKey(userId, category);
            entity.userId = userId;
            entity.category = category.storageKey;
        }
        entity.granted = granted;
        // High-risk side-effect categories always preserve confirmation protection if user wants,
        // and user explicitly controls requireConfirmation in Permissions UI.
        entity.requireConfirmation = requireConfirmation;
        entity.updatedAtMs = System.currentTimeMillis();
        settingsDao.upsertPermission(entity);
        auditLogger.log(
                userId,
                "PERMISSION_UPDATED",
                null,
                category.storageKey,
                AIAuditLogger.OUTCOME_ALLOWED,
                category.title + " granted=" + granted + " confirm=" + requireConfirmation,
                null
        );
        return true;
    }

    public boolean allowToolExecution(@NonNull String userId) {
        long now = System.currentTimeMillis();
        Deque<Long> bucket = rateLimitBuckets.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && (now - bucket.peekFirst()) > RATE_WINDOW_MS) {
                bucket.pollFirst();
            }
            if (bucket.size() >= MAX_TOOL_CALLS_PER_MINUTE) {
                auditLogger.log(
                        userId,
                        "TOOL_RATE_LIMITED",
                        null,
                        null,
                        AIAuditLogger.OUTCOME_DENIED,
                        "Exceeded " + MAX_TOOL_CALLS_PER_MINUTE + " tool calls in 60s",
                        null
                );
                return false;
            }
            bucket.addLast(now);
            return true;
        }
    }

    public boolean checkAndRegisterIdempotency(@NonNull String userId, @Nullable String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            return true;
        }
        long now = System.currentTimeMillis();
        idempotencyRegistry.entrySet().removeIf(entry -> (now - entry.getValue()) > IDEMPOTENCY_TTL_MS);
        String scoped = userId + ":" + idempotencyKey.trim();
        return idempotencyRegistry.putIfAbsent(scoped, now) == null;
    }

    public boolean containsPromptInjection(@Nullable String input) {
        if (input == null || input.trim().isEmpty()) return false;
        return PROMPT_INJECTION_PATTERN.matcher(input).find();
    }

    public void auditBlockedInjection(@NonNull String userId, @NonNull String toolName, @NonNull String source) {
        auditLogger.log(
                userId,
                "PROMPT_INJECTION_BLOCKED",
                toolName,
                null,
                AIAuditLogger.OUTCOME_BLOCKED_INJECTION,
                "Blocked suspected prompt injection payload in " + source,
                null
        );
    }

    public void resetDefaults(@NonNull String userId, boolean initiatedByUser) {
        if (!initiatedByUser) return;
        settingsDao.clearPermissionsForUser(userId);
        ensureDefaults(userId);
        auditLogger.log(userId, "PERMISSIONS_RESET", "Reset AI permissions to defaults", true);
    }

    @NonNull
    public static String permKey(@NonNull String userId, @NonNull AIPermissionCategory category) {
        String clean = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return (clean.isEmpty() ? "guest" : clean) + ":" + category.storageKey;
    }
}
