package com.msi.openchat.core.ai.sync

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ServerValue
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.msi.openchat.core.ai.provider.AIHttpClient
import com.msi.openchat.core.ai.provider.AIProviderManager
import com.msi.openchat.core.ai.provider.AIProviderType
import com.msi.openchat.core.ai.request.AIExecutionMode
import com.msi.openchat.core.ai.security.AIAuditLogger
import com.msi.openchat.core.ai.security.AICredentialManager
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity
import com.msi.openchat.core.ai.storage.OpenChatAIDatabase
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Manages bidirectional cloud backup & restoration (Realtime Database + Cloud Firestore) of:
 * - Master AI toggle, active provider, execution mode, personality, language & feature prefs
 * - Global AI panel switches (global mode, external web search, website reader, external reasoning, auto-backup)
 * - Per-provider settings (selectedModelId, autoSelectFree, custom HTTPS endpoints/paths/headers)
 * - User-entered API keys ONLY (never built-in C++ JNI credentials), persisted locally in Android Keystore
 */
class AICloudSyncManager(
    context: Context,
    private val database: OpenChatAIDatabase,
    private val credentialManager: AICredentialManager,
    private val providerManager: AIProviderManager,
    private val auditLogger: AIAuditLogger
) {

    sealed interface SyncUiState {
        data object Idle : SyncUiState
        data class Syncing(val userId: String) : SyncUiState
        data class Synced(
            val userId: String,
            val syncedAtMs: Long,
            val restoredFromCloud: Boolean,
            val message: String
        ) : SyncUiState
        data class Error(
            val userId: String,
            val message: String
        ) : SyncUiState
    }

    data class SyncResult(
        val success: Boolean,
        val restoredFromCloud: Boolean,
        val uploadedToCloud: Boolean,
        val syncedAtMs: Long,
        val message: String
    )

    data class CloudBackupInfo(
        val success: Boolean,
        val found: Boolean,
        val backedUpAtMs: Long,
        val activeProvider: String?,
        val configuredKeyCount: Int,
        val autoBackupEnabled: Boolean,
        val sourceLabel: String,
        val message: String
    )

    internal data class RemoteSnapshot(
        val exists: Boolean,
        val data: Map<String, Any?> = emptyMap(),
        val updatedAtMs: Long = 0L,
        val sourceLabel: String = "Cloud"
    )

    @VisibleForTesting
    internal interface CloudBackend {
        fun hasAuthenticatedSession(userId: String): Boolean
        suspend fun ensureAuthenticatedSession(userId: String): Boolean = hasAuthenticatedSession(userId)
        suspend fun fetchDocument(userId: String): RemoteSnapshot
        suspend fun createDocument(userId: String, data: Map<String, Any?>)
        suspend fun updateDocument(userId: String, data: Map<String, Any?>)
    }

    private val appContext: Context = context.applicationContext
    private val metaPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    @Volatile
    private var debounceJob: Job? = null

    @Volatile
    private var backendOverride: CloudBackend? = null

    private val _uiState = MutableStateFlow<SyncUiState>(SyncUiState.Idle)
    val uiState: StateFlow<SyncUiState> = _uiState.asStateFlow()

    private val defaultBackend = object : CloudBackend {
        private fun getFirestoreOrNull(): FirebaseFirestore? {
            return try {
                val dbId = appContext.getString(R.string.firestore_database_id).trim()
                if (dbId.isNotEmpty()) {
                    FirebaseFirestore.getInstance(dbId)
                } else {
                    Log.w(TAG, "firestore_database_id is blank; falling back to Realtime Database")
                    null
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Firestore instance unavailable, using Realtime Database: ${t.message}")
                null
            }
        }

        private fun docRef(userId: String) = getFirestoreOrNull()
            ?.collection("users")
            ?.document(userId)
            ?.collection("ai_sync")
            ?.document("config")

        private fun rtdbRef(userId: String) =
            FirebaseManager.getUserChatStatesRef().child(userId).child(RTDB_BACKUP_NODE)

        override fun hasAuthenticatedSession(userId: String): Boolean {
            return try {
                val currentUid = FirebaseManager.getAuth()?.currentUser?.uid
                    ?: FirebaseAuth.getInstance().currentUser?.uid
                !currentUid.isNullOrBlank() && currentUid == userId
            } catch (_: Throwable) {
                false
            }
        }

        override suspend fun ensureAuthenticatedSession(userId: String): Boolean {
            if (!hasAuthenticatedSession(userId)) {
                try {
                    BackendManager.ensureAuthenticatedForBackgroundSync()
                } catch (_: Throwable) {}
            }
            if (!hasAuthenticatedSession(userId)) {
                return false
            }
            try {
                val user = FirebaseManager.getAuth()?.currentUser ?: FirebaseAuth.getInstance().currentUser
                withTimeout(4_000L) {
                    user?.getIdToken(false)?.await()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {}
            return hasAuthenticatedSession(userId)
        }

        private suspend fun fetchFromRtdb(userId: String): RemoteSnapshot {
            val snap = withTimeout(NETWORK_TIMEOUT_MS) {
                rtdbRef(userId).get().await()
            }
            if (!snap.exists() || snap.value == null) {
                return RemoteSnapshot(exists = false, sourceLabel = SOURCE_RTDB)
            }
            @Suppress("UNCHECKED_CAST")
            val rawMap = normalizeRtdbValue(snap.value) as? Map<String, Any?> ?: emptyMap()
            if (rawMap.isEmpty()) {
                return RemoteSnapshot(exists = false, sourceLabel = SOURCE_RTDB)
            }
            val tsMs = extractRemoteTimestampMs(rawMap)
            return RemoteSnapshot(
                exists = true,
                data = rawMap,
                updatedAtMs = tsMs,
                sourceLabel = SOURCE_RTDB
            )
        }

        @Volatile
        private var firestoreDeniedUntilByUid: MutableMap<String, Long> = java.util.concurrent.ConcurrentHashMap()

        private fun isFirestoreInPermissionCooldown(userId: String): Boolean {
            val until = firestoreDeniedUntilByUid[userId] ?: return false
            return System.currentTimeMillis() < until
        }

        private fun markFirestorePermissionDenied(userId: String) {
            firestoreDeniedUntilByUid[userId] = System.currentTimeMillis() + FIRESTORE_PERMISSION_COOLDOWN_MS
        }

        private fun clearFirestorePermissionDenied(userId: String) {
            firestoreDeniedUntilByUid.remove(userId)
        }

        private fun isPermissionDeniedError(t: Throwable): Boolean {
            var cur: Throwable? = t
            while (cur != null) {
                if (cur is FirebaseFirestoreException && cur.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    return true
                }
                val msg = cur.message
                if (msg != null && msg.contains("PERMISSION_DENIED", ignoreCase = true)) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }

        private suspend fun refreshIdTokenOnce() {
            try {
                val user = FirebaseManager.getAuth()?.currentUser ?: FirebaseAuth.getInstance().currentUser
                withTimeout(4_000L) {
                    user?.getIdToken(true)?.await()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {}
        }

        private suspend fun fetchFromFirestore(userId: String): RemoteSnapshot {
            val ref = docRef(userId)
                ?: throw IllegalStateException("Firestore unavailable")
            val snap = try {
                withTimeout(NETWORK_TIMEOUT_MS) {
                    ref.get().await()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (!isPermissionDeniedError(t)) throw t
                refreshIdTokenOnce()
                withTimeout(NETWORK_TIMEOUT_MS) {
                    ref.get().await()
                }
            }
            clearFirestorePermissionDenied(userId)
            if (!snap.exists()) {
                return RemoteSnapshot(exists = false, sourceLabel = SOURCE_FIRESTORE)
            }
            val data = snap.data.orEmpty()
            val tsMs = extractRemoteTimestampMs(data)
            return RemoteSnapshot(
                exists = true,
                data = data,
                updatedAtMs = tsMs,
                sourceLabel = SOURCE_FIRESTORE
            )
        }

        override suspend fun fetchDocument(userId: String): RemoteSnapshot {
            var rtdbResult: RemoteSnapshot? = null
            var rtdbError: Throwable? = null
            var fsResult: RemoteSnapshot? = null
            var fsError: Throwable? = null

            try {
                rtdbResult = fetchFromRtdb(userId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                rtdbError = t
                Log.w(TAG, "RTDB fetch backup notice ($userId): ${t.message}")
            }

            if (rtdbResult == null || !isFirestoreInPermissionCooldown(userId)) {
                try {
                    fsResult = fetchFromFirestore(userId)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    fsError = t
                    if (isPermissionDeniedError(t) && rtdbResult != null) {
                        markFirestorePermissionDenied(userId)
                        Log.w(
                            TAG,
                            "Firestore mirror denied for ${docPath(userId)}; using Realtime Database backup for now."
                        )
                    } else {
                        handleFirestoreError(t, OperationType.GET, docPath(userId))
                    }
                }
            }

            if (rtdbResult == null && fsResult == null) {
                throw (rtdbError ?: fsError ?: IllegalStateException("Cloud backup unreachable."))
            }

            return when {
                rtdbResult != null && rtdbResult.exists && fsResult != null && fsResult.exists -> {
                    if (fsResult.updatedAtMs > rtdbResult.updatedAtMs) fsResult else rtdbResult
                }
                rtdbResult != null && rtdbResult.exists -> rtdbResult
                fsResult != null && fsResult.exists -> fsResult
                else -> rtdbResult ?: fsResult ?: RemoteSnapshot(exists = false)
            }
        }

        override suspend fun createDocument(userId: String, data: Map<String, Any?>) {
            var rtdbOk = false
            var fsOk = false
            var rtdbError: Throwable? = null
            var fsError: Throwable? = null

            try {
                val rtdbMap = toRtdbPayload(userId, data, includeCreatedAt = true)
                withTimeout(NETWORK_TIMEOUT_MS) {
                    rtdbRef(userId).setValue(rtdbMap).await()
                }
                rtdbOk = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                rtdbError = t
                Log.w(TAG, "RTDB create backup failed ($userId): ${t.message}", t)
            }

            if (!rtdbOk || !isFirestoreInPermissionCooldown(userId)) {
                try {
                    val ref = docRef(userId)
                    if (ref != null) {
                        try {
                            withTimeout(NETWORK_TIMEOUT_MS) {
                                ref.set(data).await()
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            if (!isPermissionDeniedError(t)) throw t
                            refreshIdTokenOnce()
                            withTimeout(NETWORK_TIMEOUT_MS) {
                                ref.set(data).await()
                            }
                        }
                        clearFirestorePermissionDenied(userId)
                        fsOk = true
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    fsError = t
                    if (isPermissionDeniedError(t) && rtdbOk) {
                        markFirestorePermissionDenied(userId)
                        Log.w(
                            TAG,
                            "Firestore mirror create denied for ${docPath(userId)}; Realtime Database backup saved."
                        )
                    } else {
                        handleFirestoreError(t, OperationType.CREATE, docPath(userId))
                    }
                }
            }

            if (!rtdbOk && !fsOk) {
                throw (rtdbError ?: fsError ?: IllegalStateException("Failed saving cloud backup."))
            }
        }

        override suspend fun updateDocument(userId: String, data: Map<String, Any?>) {
            var rtdbOk = false
            var fsOk = false
            var rtdbError: Throwable? = null
            var fsError: Throwable? = null

            try {
                val rtdbMap = toRtdbPayload(userId, data, includeCreatedAt = false)
                withTimeout(NETWORK_TIMEOUT_MS) {
                    rtdbRef(userId).updateChildren(rtdbMap).await()
                }
                rtdbOk = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                rtdbError = t
                Log.w(TAG, "RTDB update backup failed ($userId): ${t.message}", t)
            }

            if (!rtdbOk || !isFirestoreInPermissionCooldown(userId)) {
                try {
                    val ref = docRef(userId)
                    if (ref != null) {
                        try {
                            withTimeout(NETWORK_TIMEOUT_MS) {
                                ref.update(data).await()
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            if (!isPermissionDeniedError(t)) throw t
                            refreshIdTokenOnce()
                            withTimeout(NETWORK_TIMEOUT_MS) {
                                ref.update(data).await()
                            }
                        }
                        clearFirestorePermissionDenied(userId)
                        fsOk = true
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    fsError = t
                    if (isPermissionDeniedError(t) && rtdbOk) {
                        markFirestorePermissionDenied(userId)
                        Log.w(
                            TAG,
                            "Firestore mirror update denied for ${docPath(userId)}; Realtime Database backup updated."
                        )
                    } else {
                        handleFirestoreError(t, OperationType.UPDATE, docPath(userId))
                    }
                }
            }

            if (!rtdbOk && !fsOk) {
                throw (rtdbError ?: fsError ?: IllegalStateException("Failed updating cloud backup."))
            }
        }
    }

    @VisibleForTesting
    internal fun setBackendForTesting(backend: CloudBackend?) {
        backendOverride = backend
    }

    @VisibleForTesting
    fun resetForTesting() {
        debounceJob?.cancel()
        debounceJob = null
        backendOverride = null
        metaPrefs.edit().clear().apply()
        _uiState.value = SyncUiState.Idle
    }

    fun markLocalEdit(userId: String) {
        if (userId.isBlank() || userId == "guest") return
        metaPrefs.edit().putBoolean(keyHasLocalEdits(userId), true).apply()
    }

    fun hasLocalEdits(userId: String): Boolean {
        if (userId.isBlank() || userId == "guest") return false
        if (metaPrefs.getBoolean(keyHasLocalEdits(userId), false)) return true
        if (getLastSyncTimestampMs(userId) == 0L) {
            for (type in AIProviderType.values()) {
                if (credentialManager.hasEncryptedUserKey(userId, type)) {
                    return true
                }
            }
        }
        return false
    }

    fun getLastSyncTimestampMs(userId: String): Long {
        if (userId.isBlank()) return 0L
        return metaPrefs.getLong(keyLastSyncMs(userId), 0L)
    }

    fun getLastKnownCloudBackupMs(userId: String): Long {
        if (userId.isBlank()) return 0L
        return metaPrefs.getLong(keyLastKnownCloudMs(userId), getLastSyncTimestampMs(userId))
    }

    fun isAutoBackupEnabled(userId: String): Boolean {
        val clean = userId.trim()
        if (clean.isEmpty()) return true
        return database.settingsDao().getPersonalSettings(clean)?.autoCloudSyncEnabled ?: true
    }

    suspend fun setAutoBackupEnabled(userId: String, enabled: Boolean): SyncResult? =
        withContext(Dispatchers.IO) {
            val cleanUid = userId.trim()
            if (cleanUid.isEmpty() || cleanUid == "guest") return@withContext null

            val settings = providerManager.getOrCreatePersonalSettings(cleanUid)
            settings.autoCloudSyncEnabled = enabled
            settings.updatedAtMs = System.currentTimeMillis()
            database.settingsDao().upsertPersonalSettings(settings)
            auditLogger.log(
                cleanUid,
                "AI_AUTO_BACKUP_TOGGLED",
                "Auto Backup ${if (enabled) "enabled" else "disabled"}",
                true
            )

            if (!enabled) {
                debounceJob?.cancel()
                debounceJob = null
                return@withContext null
            }

            backupNow(cleanUid)
        }

    fun getCurrentSyncSummary(userId: String): String {
        if (userId.isBlank() || userId == "guest") {
            return "Sign in to back up & restore AI settings across devices"
        }
        val state = _uiState.value
        if (state is SyncUiState.Syncing && state.userId == userId) {
            return "Backing up AI configuration & keys…"
        }
        if (state is SyncUiState.Error && state.userId == userId) {
            return "Backup error: ${state.message}"
        }
        val lastMs = getLastKnownCloudBackupMs(userId)
        val status = metaPrefs.getString(keyLastSyncStatus(userId), "").orEmpty()
        return if (lastMs > 0L) {
            val formatted = android.text.format.DateFormat.format("MMM d, yyyy • h:mm a", lastMs).toString()
            if (status == STATUS_RESTORED) {
                "Last restored • $formatted"
            } else {
                "Last backup • $formatted"
            }
        } else {
            "No cloud backup yet • Tap to back up or restore"
        }
    }

    fun scheduleAutoSync(userId: String) {
        if (userId.isBlank() || userId == "guest") return
        markLocalEdit(userId)
        val settings = database.settingsDao().getPersonalSettings(userId)
        if (settings != null && !settings.autoCloudSyncEnabled) {
            return
        }
        debounceJob?.cancel()
        debounceJob = syncScope.launch {
            delay(AUTO_SYNC_DEBOUNCE_MS)
            uploadNow(userId)
        }
    }

    suspend fun syncOnLogin(userId: String): SyncResult {
        return syncNow(userId, forceUpload = false)
    }

    fun syncNowBlocking(userId: String, forceUpload: Boolean = false): SyncResult {
        return runBlocking(Dispatchers.IO) {
            syncNow(userId, forceUpload = forceUpload)
        }
    }

    suspend fun backupNow(userId: String): SyncResult {
        return syncNow(userId, forceUpload = true)
    }

    suspend fun uploadNow(userId: String): SyncResult {
        return syncNow(userId, forceUpload = true)
    }

    suspend fun checkCloudBackup(userId: String): CloudBackupInfo = withContext(Dispatchers.IO) {
        val cleanUid = userId.trim()
        val autoEnabled = isAutoBackupEnabled(cleanUid)
        if (cleanUid.isEmpty() || cleanUid == "guest") {
            return@withContext CloudBackupInfo(
                success = false,
                found = false,
                backedUpAtMs = 0L,
                activeProvider = null,
                configuredKeyCount = 0,
                autoBackupEnabled = autoEnabled,
                sourceLabel = "Cloud",
                message = "Please sign in with your account to check cloud backups."
            )
        }

        val backend = backendOverride ?: defaultBackend
        if (!backend.ensureAuthenticatedSession(cleanUid)) {
            return@withContext CloudBackupInfo(
                success = false,
                found = false,
                backedUpAtMs = 0L,
                activeProvider = null,
                configuredKeyCount = 0,
                autoBackupEnabled = autoEnabled,
                sourceLabel = "Cloud",
                message = "Sign in to your account before checking cloud backups."
            )
        }

        return@withContext try {
            val remote = backend.fetchDocument(cleanUid)
            if (!remote.exists) {
                metaPrefs.edit().putLong(keyLastKnownCloudMs(cleanUid), 0L).apply()
                CloudBackupInfo(
                    success = true,
                    found = false,
                    backedUpAtMs = 0L,
                    activeProvider = null,
                    configuredKeyCount = 0,
                    autoBackupEnabled = autoEnabled,
                    sourceLabel = remote.sourceLabel,
                    message = "No cloud backup found for this account yet."
                )
            } else {
                val remoteTs = remote.updatedAtMs
                val activeKey = remote.data["activeProvider"] as? String
                val activeDisplay = activeKey?.let { AIProviderType.fromKey(it).displayName }
                val providersMap = remote.data["providers"] as? Map<*, *>
                var keyCount = 0
                providersMap?.values?.forEach { rawEntry ->
                    val entry = rawEntry as? Map<*, *>
                    val apiKey = (entry?.get("apiKey") as? String)?.trim()
                    if (!apiKey.isNullOrEmpty()) keyCount++
                }
                if (remoteTs > 0L) {
                    metaPrefs.edit().putLong(keyLastKnownCloudMs(cleanUid), remoteTs).apply()
                }
                val dateLabel = if (remoteTs > 0L) {
                    formatDateTime(remoteTs)
                } else {
                    "Date unavailable"
                }
                CloudBackupInfo(
                    success = true,
                    found = true,
                    backedUpAtMs = remoteTs,
                    activeProvider = activeDisplay,
                    configuredKeyCount = keyCount,
                    autoBackupEnabled = autoEnabled,
                    sourceLabel = remote.sourceLabel,
                    message = "Last backup: $dateLabel"
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val friendly = mapFriendlyError(t, "Unable to check cloud backup.")
            Log.w(TAG, "checkCloudBackup failed for $cleanUid: $friendly", t)
            CloudBackupInfo(
                success = false,
                found = false,
                backedUpAtMs = 0L,
                activeProvider = null,
                configuredKeyCount = 0,
                autoBackupEnabled = autoEnabled,
                sourceLabel = "Cloud",
                message = friendly
            )
        }
    }

    suspend fun restoreFromCloud(userId: String): SyncResult = withContext(Dispatchers.IO) {
        val cleanUid = userId.trim()
        if (cleanUid.isEmpty() || cleanUid == "guest") {
            return@withContext SyncResult(
                success = false,
                restoredFromCloud = false,
                uploadedToCloud = false,
                syncedAtMs = 0L,
                message = "Please sign in with your account to restore AI settings."
            )
        }

        val backend = backendOverride ?: defaultBackend
        if (!backend.ensureAuthenticatedSession(cleanUid)) {
            val msg = "Sign in to your account before restoring AI settings."
            _uiState.value = SyncUiState.Error(cleanUid, msg)
            return@withContext SyncResult(
                success = false,
                restoredFromCloud = false,
                uploadedToCloud = false,
                syncedAtMs = 0L,
                message = msg
            )
        }

        syncMutex.withLock {
            _uiState.value = SyncUiState.Syncing(cleanUid)
            try {
                val remote = backend.fetchDocument(cleanUid)
                if (!remote.exists) {
                    val msg = "No cloud backup found to restore."
                    _uiState.value = SyncUiState.Idle
                    return@withLock SyncResult(
                        success = false,
                        restoredFromCloud = false,
                        uploadedToCloud = false,
                        syncedAtMs = 0L,
                        message = msg
                    )
                }

                val remoteTs = remote.updatedAtMs
                applyRemoteSnapshot(cleanUid, remote.data, remoteTs)
                val restoredAt = System.currentTimeMillis()
                saveSyncMeta(cleanUid, restoredAt, STATUS_RESTORED, remoteTs.takeIf { it > 0L } ?: restoredAt)
                val msg = "Restored AI settings & API keys from cloud backup."
                _uiState.value = SyncUiState.Synced(cleanUid, restoredAt, restoredFromCloud = true, message = msg)
                auditLogger.log(
                    cleanUid,
                    "AI_CLOUD_RESTORED",
                    "Restored AI settings and user keys from ${remote.sourceLabel}",
                    true
                )
                SyncResult(
                    success = true,
                    restoredFromCloud = true,
                    uploadedToCloud = false,
                    syncedAtMs = restoredAt,
                    message = msg
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val friendly = mapFriendlyError(t, "Cloud restore failed.")
                Log.w(TAG, "restoreFromCloud failed for $cleanUid: $friendly", t)
                _uiState.value = SyncUiState.Error(cleanUid, friendly)
                auditLogger.log(cleanUid, "AI_CLOUD_RESTORE_ERROR", friendly, false)
                SyncResult(
                    success = false,
                    restoredFromCloud = false,
                    uploadedToCloud = false,
                    syncedAtMs = 0L,
                    message = friendly
                )
            }
        }
    }

    suspend fun syncNow(userId: String, forceUpload: Boolean = false): SyncResult = withContext(Dispatchers.IO) {
        val cleanUid = userId.trim()
        if (cleanUid.isEmpty() || cleanUid == "guest") {
            return@withContext SyncResult(
                success = false,
                restoredFromCloud = false,
                uploadedToCloud = false,
                syncedAtMs = 0L,
                message = "Please sign in with your account to sync AI settings."
            )
        }

        val backend = backendOverride ?: defaultBackend
        if (!backend.ensureAuthenticatedSession(cleanUid)) {
            val msg = "Sign in to your account before backing up AI settings."
            _uiState.value = SyncUiState.Error(cleanUid, msg)
            return@withContext SyncResult(
                success = false,
                restoredFromCloud = false,
                uploadedToCloud = false,
                syncedAtMs = 0L,
                message = msg
            )
        }

        syncMutex.withLock {
            _uiState.value = SyncUiState.Syncing(cleanUid)
            try {
                val remote = backend.fetchDocument(cleanUid)
                val settings = providerManager.getOrCreatePersonalSettings(cleanUid)
                val localMaxTs = computeLocalUpdatedAtMs(cleanUid, settings)
                val localEdited = hasLocalEdits(cleanUid)

                if (remote.exists) {
                    val remoteTs = remote.updatedAtMs
                    val shouldRestore = !forceUpload && (!localEdited || remoteTs > localMaxTs)
                    if (shouldRestore) {
                        applyRemoteSnapshot(cleanUid, remote.data, remoteTs)
                        val syncedAt = System.currentTimeMillis()
                        saveSyncMeta(cleanUid, syncedAt, STATUS_RESTORED, remoteTs.takeIf { it > 0L } ?: syncedAt)
                        val msg = "Restored AI settings & API keys from cloud."
                        _uiState.value = SyncUiState.Synced(cleanUid, syncedAt, restoredFromCloud = true, message = msg)
                        auditLogger.log(cleanUid, "AI_CLOUD_RESTORED", "Restored AI settings and user keys from ${remote.sourceLabel}", true)
                        return@withLock SyncResult(
                            success = true,
                            restoredFromCloud = true,
                            uploadedToCloud = false,
                            syncedAtMs = syncedAt,
                            message = msg
                        )
                    } else {
                        if (needsFullDocumentRewrite(remote.data, cleanUid)) {
                            val fullPayload = buildPayload(cleanUid, settings, isCreate = true).toMutableMap()
                            val existingCreatedAt = remote.data["createdAt"] as? Timestamp
                            if (existingCreatedAt != null) {
                                fullPayload["createdAt"] = existingCreatedAt
                            }
                            backend.createDocument(cleanUid, fullPayload)
                        } else {
                            val updatePayload = buildPayload(cleanUid, settings, isCreate = false)
                            backend.updateDocument(cleanUid, updatePayload)
                        }
                        val syncedAt = System.currentTimeMillis()
                        saveSyncMeta(cleanUid, syncedAt, STATUS_SYNCED, syncedAt)
                        val msg = "Backed up AI settings & API keys to cloud."
                        _uiState.value = SyncUiState.Synced(cleanUid, syncedAt, restoredFromCloud = false, message = msg)
                        auditLogger.log(cleanUid, "AI_CLOUD_SYNCED", "Uploaded AI settings and user keys to cloud", true)
                        return@withLock SyncResult(
                            success = true,
                            restoredFromCloud = false,
                            uploadedToCloud = true,
                            syncedAtMs = syncedAt,
                            message = msg
                        )
                    }
                } else {
                    val createPayload = buildPayload(cleanUid, settings, isCreate = true)
                    backend.createDocument(cleanUid, createPayload)
                    val syncedAt = System.currentTimeMillis()
                    saveSyncMeta(cleanUid, syncedAt, STATUS_SYNCED, syncedAt)
                    val msg = "Saved AI settings & API keys to cloud."
                    _uiState.value = SyncUiState.Synced(cleanUid, syncedAt, restoredFromCloud = false, message = msg)
                    auditLogger.log(cleanUid, "AI_CLOUD_CREATED", "Initialized cloud AI backup", true)
                    return@withLock SyncResult(
                        success = true,
                        restoredFromCloud = false,
                        uploadedToCloud = true,
                        syncedAtMs = syncedAt,
                        message = msg
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val friendly = mapFriendlyError(t, "Cloud backup failed.")
                Log.w(TAG, "syncNow failed for $cleanUid: $friendly", t)
                _uiState.value = SyncUiState.Error(cleanUid, friendly)
                auditLogger.log(cleanUid, "AI_CLOUD_SYNC_ERROR", friendly, false)
                return@withLock SyncResult(
                    success = false,
                    restoredFromCloud = false,
                    uploadedToCloud = false,
                    syncedAtMs = 0L,
                    message = friendly
                )
            }
        }
    }

    private fun mapFriendlyError(t: Throwable, fallback: String): String {
        val raw = t.localizedMessage?.takeIf { it.isNotBlank() } ?: return fallback
        return if (raw.contains("PERMISSION_DENIED", ignoreCase = true) ||
            raw.contains("Permission denied", ignoreCase = true)
        ) {
            "Cloud backup permission error. Please sign out and sign back in, then try again."
        } else {
            raw
        }
    }

    private fun computeLocalUpdatedAtMs(userId: String, settings: AIPersonalSettingsEntity): Long {
        var maxTs = settings.updatedAtMs
        for (type in AIProviderType.values()) {
            val cfg = database.providerDao().getProviderConfig(AIProviderManager.configId(userId, type))
            if (cfg != null && cfg.updatedAtMs > maxTs) {
                maxTs = cfg.updatedAtMs
            }
        }
        return maxTs
    }

    internal fun buildPayload(
        userId: String,
        settings: AIPersonalSettingsEntity,
        isCreate: Boolean
    ): Map<String, Any?> {
        val masterEnabled = readMasterAiEnabled()
        val nowMs = System.currentTimeMillis()
        val effectiveUpdatedAtMs = maxOf(settings.updatedAtMs, nowMs)

        val prefsMap = linkedMapOf<String, Any?>(
            "memoryEnabled" to settings.memoryEnabled,
            "userProfileMemoryEnabled" to settings.userProfileMemoryEnabled,
            "conversationMemoryEnabled" to settings.conversationMemoryEnabled,
            "taskMemoryEnabled" to settings.taskMemoryEnabled,
            "smartSuggestionsEnabled" to settings.smartSuggestionsEnabled,
            "messageAssistanceEnabled" to settings.messageAssistanceEnabled,
            "friendSearchEnabled" to settings.friendSearchEnabled,
            "themeAssistanceEnabled" to settings.themeAssistanceEnabled,
            "automationEnabled" to settings.automationEnabled,
            "streamingEnabled" to settings.streamingEnabled,
            "allowFallback" to settings.allowFallback,
            "syncPreferencesWithAccount" to settings.syncPreferencesWithAccount
        )

        val providersMap = linkedMapOf<String, Any?>()
        for (type in AIProviderType.values()) {
            val cfg = providerManager.getOrCreateProviderConfig(userId, type)
            val entry = linkedMapOf<String, Any?>(
                "providerType" to type.storageKey,
                "autoSelectFree" to cfg.autoSelectFree,
                "enabled" to cfg.enabled,
                "updatedAtMs" to cfg.updatedAtMs.coerceAtLeast(0L)
            )
            cfg.displayName.trim().takeIf { it.isNotEmpty() }?.let {
                entry["displayName"] = it.take(80)
            }
            cfg.endpointUrl.trim().takeIf { it.isNotEmpty() }?.let {
                entry["endpointUrl"] = it.take(500)
            }
            if (type == AIProviderType.CUSTOM_OPENAI) {
                cfg.chatPath.trim().takeIf { it.isNotEmpty() }?.let {
                    entry["chatCompletionPath"] = it.take(128)
                }
                cfg.modelsPath.trim().takeIf { it.isNotEmpty() }?.let {
                    entry["modelsPath"] = it.take(128)
                }
                cfg.customHeadersJson?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 }?.let {
                    entry["customHeadersJson"] = it
                }
            }
            cfg.selectedModelId?.trim()?.takeIf { it.isNotEmpty() }?.let {
                entry["selectedModelId"] = it.take(160)
            }

            // ONLY read user-supplied Keystore keys, never C++ JNI bridge credentials
            credentialManager.consumeEncryptedUserKey(userId, type) { transientUserKey ->
                val cleanKey = transientUserKey?.trim().orEmpty()
                if (cleanKey.isNotEmpty() && cleanKey.length <= 512) {
                    entry["apiKey"] = cleanKey
                }
                Unit
            }

            providersMap[type.storageKey] = entry
        }

        val activeProviderKey = AIProviderType.fromKey(settings.activeProvider).storageKey
        val modeKey = AIExecutionMode.fromKey(settings.executionMode).name
        val payload = linkedMapOf<String, Any?>(
            "masterAiEnabled" to masterEnabled,
            "activeProvider" to activeProviderKey,
            "executionMode" to modeKey,
            "personality" to settings.personality.trim().ifEmpty { "HELPFUL" }.take(32),
            "responseLength" to settings.responseLength.trim().ifEmpty { "BALANCED" }.take(32),
            "responseLanguage" to settings.responseLanguage.trim().ifEmpty { "Auto" }.take(40),
            "globalAiEnabled" to settings.globalAiEnabled,
            "externalSearchEnabled" to settings.externalSearchEnabled,
            "webReaderEnabled" to settings.webReaderEnabled,
            "externalCommandEnabled" to settings.externalCommandEnabled,
            "autoCloudSyncEnabled" to settings.autoCloudSyncEnabled,
            "prefs" to prefsMap,
            "providers" to providersMap,
            "updatedAtMs" to effectiveUpdatedAtMs,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (isCreate) {
            payload["userId"] = userId
            payload["createdAt"] = FieldValue.serverTimestamp()
        }
        return payload
    }

    private fun applyRemoteSnapshot(userId: String, remote: Map<String, Any?>, remoteTs: Long) {
        val current = providerManager.getOrCreatePersonalSettings(userId)

        (remote["masterAiEnabled"] as? Boolean)?.let { enabled ->
            writeMasterAiEnabled(enabled)
        }

        (remote["activeProvider"] as? String)?.let {
            current.activeProvider = AIProviderType.fromKey(it).storageKey
        }
        (remote["executionMode"] as? String)?.let {
            current.executionMode = AIExecutionMode.fromKey(it).name
        }
        (remote["personality"] as? String)?.takeIf { it.isNotBlank() }?.let {
            current.personality = it.trim().take(32)
        }
        (remote["responseLength"] as? String)?.takeIf { it.isNotBlank() }?.let {
            current.responseLength = it.trim().take(32)
        }
        (remote["responseLanguage"] as? String)?.takeIf { it.isNotBlank() }?.let {
            current.responseLanguage = it.trim().take(40)
        }
        (remote["globalAiEnabled"] as? Boolean)?.let { current.globalAiEnabled = it }
        (remote["externalSearchEnabled"] as? Boolean)?.let { current.externalSearchEnabled = it }
        (remote["webReaderEnabled"] as? Boolean)?.let { current.webReaderEnabled = it }
        (remote["externalCommandEnabled"] as? Boolean)?.let { current.externalCommandEnabled = it }
        (remote["autoCloudSyncEnabled"] as? Boolean)?.let { current.autoCloudSyncEnabled = it }

        val prefsMap = remote["prefs"] as? Map<*, *>
        if (prefsMap != null) {
            (prefsMap["memoryEnabled"] as? Boolean)?.let { current.memoryEnabled = it }
            (prefsMap["userProfileMemoryEnabled"] as? Boolean)?.let { current.userProfileMemoryEnabled = it }
            (prefsMap["conversationMemoryEnabled"] as? Boolean)?.let { current.conversationMemoryEnabled = it }
            (prefsMap["taskMemoryEnabled"] as? Boolean)?.let { current.taskMemoryEnabled = it }
            (prefsMap["smartSuggestionsEnabled"] as? Boolean)?.let { current.smartSuggestionsEnabled = it }
            (prefsMap["messageAssistanceEnabled"] as? Boolean)?.let { current.messageAssistanceEnabled = it }
            (prefsMap["friendSearchEnabled"] as? Boolean)?.let { current.friendSearchEnabled = it }
            (prefsMap["themeAssistanceEnabled"] as? Boolean)?.let { current.themeAssistanceEnabled = it }
            (prefsMap["automationEnabled"] as? Boolean)?.let { current.automationEnabled = it }
            (prefsMap["streamingEnabled"] as? Boolean)?.let { current.streamingEnabled = it }
            (prefsMap["allowFallback"] as? Boolean)?.let { current.allowFallback = it }
            (prefsMap["syncPreferencesWithAccount"] as? Boolean)?.let { current.syncPreferencesWithAccount = it }
        }

        current.updatedAtMs = if (remoteTs > 0L) remoteTs else System.currentTimeMillis()
        database.settingsDao().upsertPersonalSettings(current)
        try {
            if (ServiceLocator.contextOrNull() != null) {
                ServiceLocator.sessionManager.setGlobalAiEnabled(current.globalAiEnabled, userId)
            }
        } catch (_: Throwable) {}

        val providersMap = remote["providers"] as? Map<*, *>
        if (providersMap != null) {
            for (type in AIProviderType.values()) {
                val entry = providersMap[type.storageKey] as? Map<*, *> ?: continue
                val cfg = providerManager.getOrCreateProviderConfig(userId, type)

                (entry["displayName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    cfg.displayName = it.take(80)
                }
                (entry["endpointUrl"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    if (type == AIProviderType.CUSTOM_OPENAI) {
                        val validated = AIHttpClient.validateAndNormalizeHttpsEndpoint(it)
                        if (validated.valid) {
                            cfg.endpointUrl = validated.normalizedBaseUrl
                        }
                    } else {
                        cfg.endpointUrl = it.take(500)
                    }
                }
                if (type == AIProviderType.CUSTOM_OPENAI) {
                    (entry["chatCompletionPath"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        cfg.chatPath = AIHttpClient.normalizeRelativePath(it, "/chat/completions")
                    }
                    (entry["modelsPath"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        cfg.modelsPath = AIHttpClient.normalizeRelativePath(it, "/models")
                    }
                    (entry["customHeadersJson"] as? String)?.trim()?.let {
                        cfg.customHeadersJson = it.takeIf { h -> h.isNotEmpty() }
                    }
                }
                val remoteSelected = (entry["selectedModelId"] as? String)?.trim()
                cfg.selectedModelId = remoteSelected?.takeIf { it.isNotEmpty() }?.take(160)
                (entry["autoSelectFree"] as? Boolean)?.let { cfg.autoSelectFree = it }
                (entry["enabled"] as? Boolean)?.let { cfg.enabled = it }

                val remoteApiKey = (entry["apiKey"] as? String)?.trim().orEmpty()
                if (remoteApiKey.isNotEmpty()) {
                    credentialManager.saveUserApiKey(userId, type, remoteApiKey)
                } else {
                    credentialManager.clearUserApiKey(userId, type)
                }

                val entryTs = extractLong(entry["updatedAtMs"])
                cfg.updatedAtMs = if (entryTs > 0L) entryTs else current.updatedAtMs
                cfg.lastStatus = if (remoteApiKey.isNotEmpty() || providerManager.getProvider(type).isConfigured(userId)) {
                    "CONFIGURED"
                } else {
                    "UNCONFIGURED"
                }
                database.providerDao().upsertProviderConfig(cfg)
            }
        }
    }

    private fun readMasterAiEnabled(): Boolean {
        return try {
            ServiceLocator.sessionManager.isOpenChatAiEnabled()
        } catch (_: Throwable) {
            true
        }
    }

    private fun writeMasterAiEnabled(enabled: Boolean) {
        try {
            ServiceLocator.sessionManager.setOpenChatAiEnabled(enabled)
        } catch (_: Throwable) {}
    }

    private fun saveSyncMeta(
        userId: String,
        syncedAtMs: Long,
        status: String,
        cloudTsMs: Long = syncedAtMs
    ) {
        metaPrefs.edit()
            .putLong(keyLastSyncMs(userId), syncedAtMs)
            .putLong(keyLastKnownCloudMs(userId), cloudTsMs)
            .putString(keyLastSyncStatus(userId), status)
            .putBoolean(keyHasLocalEdits(userId), false)
            .apply()
    }

    private fun keyHasLocalEdits(userId: String): String = "has_local_edits_${sanitize(userId)}"
    private fun keyLastSyncMs(userId: String): String = "last_sync_ms_${sanitize(userId)}"
    private fun keyLastKnownCloudMs(userId: String): String = "last_cloud_ms_${sanitize(userId)}"
    private fun keyLastSyncStatus(userId: String): String = "last_sync_status_${sanitize(userId)}"

    private fun sanitize(userId: String): String {
        val clean = userId.trim().replace(Regex("[^a-zA-Z0-9_]"), "_")
        return clean.ifEmpty { "guest" }
    }

    private fun docPath(userId: String): String = "users/$userId/ai_sync/config"

    companion object {
        private const val TAG = "AICloudSyncManager"
        private const val PREFS_META = "openchat_ai_cloud_sync_meta"
        private const val AUTO_SYNC_DEBOUNCE_MS = 800L
        private const val NETWORK_TIMEOUT_MS = 12_000L
        private const val FIRESTORE_PERMISSION_COOLDOWN_MS = 5 * 60_000L
        private const val RTDB_BACKUP_NODE = "_ai_backup"
        private const val SOURCE_RTDB = "Firebase Cloud Database"
        private const val SOURCE_FIRESTORE = "Cloud Firestore"
        private const val STATUS_SYNCED = "SYNCED"
        private const val STATUS_RESTORED = "RESTORED"

        @JvmStatic
        fun getInstance(@Suppress("UNUSED_PARAMETER") context: Context): AICloudSyncManager {
            return ServiceLocator.openChatAIEngine.cloudSyncManager
        }

        fun formatDateTime(timestampMs: Long): String {
            if (timestampMs <= 0L) return ""
            return android.text.format.DateFormat.format("MMM d, yyyy • h:mm a", timestampMs).toString()
        }

        private val ALLOWED_TOP_LEVEL_KEYS = setOf(
            "userId", "masterAiEnabled", "activeProvider", "executionMode",
            "personality", "responseLength", "responseLanguage",
            "globalAiEnabled", "externalSearchEnabled", "webReaderEnabled",
            "externalCommandEnabled", "autoCloudSyncEnabled",
            "prefs", "providers", "updatedAtMs", "createdAt", "updatedAt"
        )

        private val REQUIRED_TOP_LEVEL_KEYS = setOf(
            "userId", "masterAiEnabled", "activeProvider", "executionMode",
            "personality", "responseLength", "responseLanguage",
            "globalAiEnabled", "externalSearchEnabled", "webReaderEnabled",
            "externalCommandEnabled", "autoCloudSyncEnabled",
            "createdAt", "updatedAt"
        )

        internal fun needsFullDocumentRewrite(remoteData: Map<String, Any?>, expectedUserId: String): Boolean {
            if (remoteData["userId"] != expectedUserId) return true
            if (remoteData["createdAt"] !is Timestamp) return true
            if (!remoteData.keys.containsAll(REQUIRED_TOP_LEVEL_KEYS)) return true
            if (!remoteData.keys.all { it in ALLOWED_TOP_LEVEL_KEYS }) return true
            return false
        }

        internal fun toRtdbPayload(
            userId: String,
            data: Map<String, Any?>,
            includeCreatedAt: Boolean
        ): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            for ((k, v) in data) {
                if (k == "createdAt" || k == "updatedAt") continue
                val converted = convertForRtdb(v)
                if (converted != null) {
                    out[k] = converted
                }
            }
            out["userId"] = userId
            out["serverUpdatedAtMs"] = ServerValue.TIMESTAMP
            if (includeCreatedAt) {
                out["createdAtMs"] = (data["updatedAtMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
            }
            return out
        }

        private fun convertForRtdb(value: Any?): Any? {
            return when (value) {
                null -> null
                is FieldValue -> ServerValue.TIMESTAMP
                is Timestamp -> value.toDate().time
                is Map<*, *> -> {
                    val m = linkedMapOf<String, Any?>()
                    for ((mk, mv) in value) {
                        val keyStr = mk?.toString() ?: continue
                        val conv = convertForRtdb(mv)
                        if (conv != null) m[keyStr] = conv
                    }
                    m
                }
                is List<*> -> value.mapNotNull { convertForRtdb(it) }
                else -> value
            }
        }

        private fun normalizeRtdbValue(value: Any?): Any? {
            return when (value) {
                is Map<*, *> -> {
                    val m = linkedMapOf<String, Any?>()
                    for ((k, v) in value) {
                        val ks = k?.toString() ?: continue
                        m[ks] = normalizeRtdbValue(v)
                    }
                    m
                }
                else -> value
            }
        }

        internal fun extractRemoteTimestampMs(data: Map<String, Any?>): Long {
            val explicit = extractLong(data["updatedAtMs"])
            val serverRtdb = extractLong(data["serverUpdatedAtMs"])
            val bestNumeric = maxOf(explicit, serverRtdb)
            if (bestNumeric > 0L) return bestNumeric
            val ts = data["updatedAt"] as? Timestamp
            return ts?.toDate()?.time ?: 0L
        }

        private fun extractLong(raw: Any?): Long {
            return when (raw) {
                is Number -> raw.toLong()
                is Timestamp -> raw.toDate().time
                else -> 0L
            }
        }
    }
}
