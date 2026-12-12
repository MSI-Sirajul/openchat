package com.msi.openchat.core.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.storage.AIAuditLogEntity;
import com.msi.openchat.core.ai.storage.AILogDao;

import java.util.List;

/**
 * Records structured, secret-free audit trails for AI actions, tool calls, permission checks,
 * confirmation gates, theme edits, and prompt-injection rejections.
 */
public final class AIAuditLogger {

    public static final String OUTCOME_ALLOWED = "ALLOWED";
    public static final String OUTCOME_DENIED = "DENIED";
    public static final String OUTCOME_CONFIRMED = "CONFIRMED";
    public static final String OUTCOME_CANCELLED = "CANCELLED";
    public static final String OUTCOME_FAILED = "FAILED";
    public static final String OUTCOME_BLOCKED_INJECTION = "BLOCKED_INJECTION";

    private final AILogDao logDao;

    public AIAuditLogger(@NonNull AILogDao logDao) {
        this.logDao = logDao;
    }

    public void log(
            @NonNull String userId,
            @NonNull String eventType,
            @Nullable String toolName,
            @Nullable String permissionCategory,
            @NonNull String outcome,
            @NonNull String summary,
            @Nullable String detailsJson
    ) {
        AIAuditLogEntity entity = new AIAuditLogEntity();
        entity.userId = userId;
        entity.eventType = eventType;
        entity.toolName = toolName != null ? toolName : "";
        entity.permissionCategory = permissionCategory != null ? permissionCategory : "";
        entity.outcome = outcome;
        entity.summary = AIErrorManager.sanitizeMessage(summary);
        entity.detailsJson = AIErrorManager.sanitizeMessage(detailsJson != null ? detailsJson : "{}");
        entity.timestampMs = System.currentTimeMillis();
        logDao.insertAuditLog(entity);
    }

    public void log(
            @NonNull String userId,
            @NonNull String eventType,
            @NonNull String summary,
            boolean success
    ) {
        log(
                userId,
                eventType,
                null,
                null,
                success ? OUTCOME_ALLOWED : OUTCOME_FAILED,
                summary,
                null
        );
    }

    @NonNull
    public List<AIAuditLogEntity> getRecentLogs(@NonNull String userId, int limit) {
        return logDao.getRecentAuditLogs(userId, Math.max(1, limit));
    }

    public void clearLogs(@NonNull String userId) {
        logDao.clearAuditLogsForUser(userId);
    }
}
