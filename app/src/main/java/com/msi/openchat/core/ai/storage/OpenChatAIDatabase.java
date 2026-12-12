package com.msi.openchat.core.ai.storage;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

/**
 * Dedicated Room database for the OpenChat AI Engine:
 * provider configurations (without API keys), model metadata cache, memories,
 * automation rules, personal AI preferences, granular permissions, usage metrics, and audit logs.
 */
@Database(
        entities = {
                AIProviderConfigEntity.class,
                AIModelCacheEntity.class,
                AIMemoryEntity.class,
                AIAutomationRuleEntity.class,
                AIUsageLogEntity.class,
                AIAuditLogEntity.class,
                AIPersonalSettingsEntity.class,
                AIPermissionEntity.class
        },
        version = 1,
        exportSchema = false
)
public abstract class OpenChatAIDatabase extends RoomDatabase {

    private static final String DB_NAME = "openchat_ai_engine_v1.db";
    private static volatile OpenChatAIDatabase instance;

    public abstract AIProviderDao providerDao();
    public abstract AISettingsDao settingsDao();
    public abstract AIMemoryDao memoryDao();
    public abstract AILogDao logDao();

    @NonNull
    public static OpenChatAIDatabase getInstance(@NonNull Context context) {
        OpenChatAIDatabase local = instance;
        if (local == null) {
            synchronized (OpenChatAIDatabase.class) {
                local = instance;
                if (local == null) {
                    local = Room.databaseBuilder(
                                    context.getApplicationContext(),
                                    OpenChatAIDatabase.class,
                                    DB_NAME
                            )
                            .allowMainThreadQueries()
                            .fallbackToDestructiveMigration(true)
                            .build();
                    instance = local;
                }
            }
        }
        return local;
    }

    @VisibleForTesting
    public static void setInMemoryInstanceForTests(@NonNull Context context) {
        synchronized (OpenChatAIDatabase.class) {
            if (instance != null && instance.isOpen()) {
                instance.close();
            }
            instance = Room.inMemoryDatabaseBuilder(
                            context.getApplicationContext(),
                            OpenChatAIDatabase.class
                    )
                    .allowMainThreadQueries()
                    .build();
        }
    }

    @VisibleForTesting
    public static void resetForTests() {
        synchronized (OpenChatAIDatabase.class) {
            if (instance != null && instance.isOpen()) {
                instance.close();
            }
            instance = null;
        }
    }
}
