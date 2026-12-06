package com.msi.openchat.data.local

import android.content.Context
import com.msi.openchat.data.local.dao.ConversationDao
import com.msi.openchat.data.local.dao.MessageDao
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight native JSON database replacing Room/SQLite.
 * Strictly namespaces data per logged-in user under filesDir/openchat_json_store/<uid>/.
 */
class OpenChatDatabase private constructor(
    private val userDir: File,
    private val userKey: String
) {
    private val msgDao = JsonMessageDao(userDir, userKey)
    private val convDao = JsonConversationDao(userDir, userKey)
    private val envStore = UserEnvironmentJsonStore(userDir, userKey)

    fun messageDao(): MessageDao = msgDao

    fun conversationDao(): ConversationDao = convDao

    fun userEnvironmentStore(): UserEnvironmentJsonStore = envStore

    fun close() {
        // JSON stores use atomic per-write persistence; nothing to close.
    }

    companion object {
        private const val STORE_ROOT_DIR = "openchat_json_store"
        private const val BASE_DB_PREFIX = "openchat_user_"
        private const val DEFAULT_DB_NAME = "openchat_v5.json"

        private val userInstances = ConcurrentHashMap<String, OpenChatDatabase>()

        fun sanitizeUserId(userId: String): String {
            return userId.replace("[^a-zA-Z0-9_]".toRegex(), "_")
        }

        fun getDatabaseNameForUser(userId: String?): String {
            if (userId.isNullOrBlank()) return DEFAULT_DB_NAME
            return "${BASE_DB_PREFIX}${sanitizeUserId(userId)}.json"
        }

        private fun getLegacyRoomDbNameForUser(userId: String?): String {
            if (userId.isNullOrBlank()) return "openchat_v5.db"
            return "${BASE_DB_PREFIX}${sanitizeUserId(userId)}.db"
        }

        private fun deleteLegacyRoomDatabase(context: Context, dbName: String) {
            try {
                val dbFile = context.applicationContext.getDatabasePath(dbName)
                if (dbFile.exists()) {
                    dbFile.delete()
                }
                val walFile = File(dbFile.path + "-wal")
                if (walFile.exists()) walFile.delete()
                val shmFile = File(dbFile.path + "-shm")
                if (shmFile.exists()) shmFile.delete()
            } catch (_: Exception) {}
        }

        private fun getUserStoreDir(context: Context, userId: String?): File {
            val folderKey = if (userId.isNullOrBlank()) "default" else sanitizeUserId(userId)
            val dir = File(File(context.applicationContext.filesDir, STORE_ROOT_DIR), folderKey)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

        fun getInstance(context: Context, userId: String? = null): OpenChatDatabase {
            val key = if (userId.isNullOrBlank()) "default" else sanitizeUserId(userId)
            return userInstances.getOrPut(key) {
                synchronized(this) {
                    userInstances[key] ?: run {
                        // Best-effort cleanup of legacy Room SQLite file to keep device storage light
                        deleteLegacyRoomDatabase(context, getLegacyRoomDbNameForUser(userId))
                        OpenChatDatabase(
                            userDir = getUserStoreDir(context, userId),
                            userKey = key
                        ).also { userInstances[key] = it }
                    }
                }
            }
        }

        fun closeDatabaseForUser(userId: String?) {
            val key = if (userId.isNullOrBlank()) "default" else sanitizeUserId(userId)
            synchronized(this) {
                userInstances.remove(key)?.close()
            }
        }

        fun deleteDatabaseForUser(context: Context, userId: String?) {
            closeDatabaseForUser(userId)
            try {
                val dir = getUserStoreDir(context, userId)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            } catch (_: Exception) {}
            deleteLegacyRoomDatabase(context, getLegacyRoomDbNameForUser(userId))
        }

        fun closeAllDatabases() {
            synchronized(this) {
                userInstances.values.forEach { it.close() }
                userInstances.clear()
            }
        }

        fun resetDatabase(context: Context) {
            closeAllDatabases()
            try {
                val root = File(context.applicationContext.filesDir, STORE_ROOT_DIR)
                if (root.exists()) {
                    root.deleteRecursively()
                }
            } catch (_: Exception) {}
            deleteLegacyRoomDatabase(context, "openchat_v5.db")
        }
    }
}
