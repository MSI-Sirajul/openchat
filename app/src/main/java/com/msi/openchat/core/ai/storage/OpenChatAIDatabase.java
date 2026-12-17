package com.msi.openchat.core.ai.storage;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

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
                AIPermissionEntity.class,
                AiChatSessionEntity.class,
                AiChatMessageEntity.class
        },
        version = 3,
        exportSchema = false
)
public abstract class OpenChatAIDatabase extends RoomDatabase {

    private static final String DB_NAME = "openchat_ai_engine_v1.db";
    private static volatile OpenChatAIDatabase instance;

    public static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE ai_personal_settings ADD COLUMN globalAiEnabled INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE ai_personal_settings ADD COLUMN externalSearchEnabled INTEGER NOT NULL DEFAULT 1");
            db.execSQL("ALTER TABLE ai_personal_settings ADD COLUMN webReaderEnabled INTEGER NOT NULL DEFAULT 1");
            db.execSQL("ALTER TABLE ai_personal_settings ADD COLUMN externalCommandEnabled INTEGER NOT NULL DEFAULT 1");
            db.execSQL("ALTER TABLE ai_personal_settings ADD COLUMN autoCloudSyncEnabled INTEGER NOT NULL DEFAULT 1");
        }
    };

    public static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `ai_chat_sessions` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `title` TEXT NOT NULL, `preview` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_sessions_userId_updatedAtMs` ON `ai_chat_sessions` (`userId`, `updatedAtMs`)");
            db.execSQL("CREATE TABLE IF NOT EXISTS `ai_chat_messages` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `userId` TEXT NOT NULL, `isUser` INTEGER NOT NULL, `content` TEXT NOT NULL, `modelOption` TEXT NOT NULL, `resolvedAgentLabel` TEXT, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`sessionId`) REFERENCES `ai_chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_messages_sessionId_createdAtMs` ON `ai_chat_messages` (`sessionId`, `createdAtMs`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_messages_userId` ON `ai_chat_messages` (`userId`)");
        }
    };

    public abstract AIProviderDao providerDao();
    public abstract AISettingsDao settingsDao();
    public abstract AIMemoryDao memoryDao();
    public abstract AILogDao logDao();
    public abstract AiChatHistoryDao chatHistoryDao();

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
                            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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
