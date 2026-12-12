package com.msi.openchat.core.ai.context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.security.AIErrorManager;
import com.msi.openchat.core.ai.storage.AIMemoryDao;
import com.msi.openchat.core.ai.storage.AIMemoryEntity;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.ai.storage.AISettingsDao;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Manages user-controlled AI memory across 3 distinct categories:
 * <ul>
 *     <li>{@link MemoryCategory#USER_PROFILE}: user preferences, tone, preferred style.</li>
 *     <li>{@link MemoryCategory#CONVERSATION}: user-approved conversation facts/context.</li>
 *     <li>{@link MemoryCategory#TASK_AUTOMATION}: task habits and automation preferences.</li>
 * </ul>
 * Credentials and sensitive tokens are never stored or synced as memory.
 */
public final class AIMemoryManager {

    public enum MemoryCategory {
        USER_PROFILE("USER_PROFILE", "User Profile Memory"),
        CONVERSATION("CONVERSATION", "Conversation Context Memory"),
        TASK_AUTOMATION("TASK_AUTOMATION", "Task & Automation Memory");

        @NonNull public final String key;
        @NonNull public final String label;

        MemoryCategory(@NonNull String key, @NonNull String label) {
            this.key = key;
            this.label = label;
        }

        @NonNull
        public static MemoryCategory fromKey(@Nullable String raw) {
            if (raw != null) {
                for (MemoryCategory c : values()) {
                    if (c.key.equalsIgnoreCase(raw.trim())) return c;
                }
            }
            return CONVERSATION;
        }
    }

    private static final Pattern SECRET_LIKE_PATTERN = Pattern.compile(
            "(?i)(AIza[0-9A-Za-z_\\-]{20,}|sk-[A-Za-z0-9_\\-]{12,}|sk-or-v1-[A-Za-z0-9_\\-]{12,}|bearer\\s+[A-Za-z0-9._\\-]{12,})"
    );

    private final AIMemoryDao memoryDao;
    private final AISettingsDao settingsDao;

    public AIMemoryManager(@NonNull AIMemoryDao memoryDao, @NonNull AISettingsDao settingsDao) {
        this.memoryDao = memoryDao;
        this.settingsDao = settingsDao;
    }

    public boolean isCategoryEnabled(@NonNull String userId, @NonNull MemoryCategory category) {
        AIPersonalSettingsEntity settings = settingsDao.getPersonalSettings(userId);
        if (settings == null) return true;
        if (!settings.memoryEnabled) return false;
        switch (category) {
            case USER_PROFILE:
                return settings.userProfileMemoryEnabled;
            case TASK_AUTOMATION:
                return settings.taskMemoryEnabled;
            case CONVERSATION:
            default:
                return settings.conversationMemoryEnabled;
        }
    }

    @Nullable
    public AIMemoryEntity saveMemory(
            @NonNull String userId,
            @NonNull MemoryCategory category,
            @NonNull String title,
            @NonNull String content,
            @Nullable String sourceConversationId,
            int importance,
            boolean syncWithAccount
    ) {
        if (!isCategoryEnabled(userId, category)) {
            return null;
        }
        String cleanContent = AIErrorManager.sanitizeMessage(content).trim();
        if (cleanContent.isEmpty() || SECRET_LIKE_PATTERN.matcher(content).find()) {
            // Never store raw credentials or API keys in memory
            return null;
        }
        long now = System.currentTimeMillis();
        AIMemoryEntity e = new AIMemoryEntity();
        e.id = UUID.randomUUID().toString();
        e.userId = userId;
        e.category = category.key;
        e.title = title.trim().isEmpty() ? category.label : title.trim();
        e.content = cleanContent;
        e.sourceConversationId = sourceConversationId;
        e.importance = Math.max(1, Math.min(5, importance));
        e.syncWithAccount = syncWithAccount;
        e.createdAtMs = now;
        e.updatedAtMs = now;
        memoryDao.upsertMemory(e);
        return e;
    }

    @NonNull
    public List<AIMemoryEntity> getAllMemories(@NonNull String userId) {
        return memoryDao.getAllMemoriesForUser(userId);
    }

    @NonNull
    public List<AIMemoryEntity> getMemoriesByCategory(
            @NonNull String userId,
            @NonNull MemoryCategory category
    ) {
        return memoryDao.getMemoriesByCategory(userId, category.key);
    }

    @NonNull
    public List<AIMemoryEntity> getEnabledMemoriesForPrompt(
            @NonNull String userId,
            @Nullable String activeConversationId,
            int maxItems
    ) {
        AIPersonalSettingsEntity settings = settingsDao.getPersonalSettings(userId);
        if (settings != null && !settings.memoryEnabled) {
            return new ArrayList<>();
        }
        List<AIMemoryEntity> all = memoryDao.getAllMemoriesForUser(userId);
        List<AIMemoryEntity> filtered = new ArrayList<>();
        for (AIMemoryEntity m : all) {
            MemoryCategory cat = MemoryCategory.fromKey(m.category);
            if (!isCategoryEnabled(userId, cat)) continue;
            if (cat == MemoryCategory.CONVERSATION
                    && m.sourceConversationId != null
                    && !m.sourceConversationId.isEmpty()
                    && activeConversationId != null
                    && !activeConversationId.isEmpty()
                    && !m.sourceConversationId.equals(activeConversationId)) {
                // Keep conversation-scoped memories isolated to their conversation
                continue;
            }
            filtered.add(m);
            if (filtered.size() >= Math.max(1, maxItems)) break;
        }
        return filtered;
    }

    public void deleteMemory(@NonNull String userId, @NonNull String memoryId) {
        memoryDao.deleteMemory(userId, memoryId);
    }

    public void deleteCategory(@NonNull String userId, @NonNull MemoryCategory category) {
        memoryDao.deleteMemoriesByCategory(userId, category.key);
    }

    public void clearAll(@NonNull String userId) {
        memoryDao.clearAllMemoriesForUser(userId);
    }
}
