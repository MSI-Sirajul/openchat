package com.msi.openchat.core.di

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.StringRes
import com.msi.openchat.core.security.FirebaseAuthManager
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.data.repository.AuthRepository
import com.msi.openchat.data.repository.CallRepository
import com.msi.openchat.data.repository.ChatRepository
import com.msi.openchat.data.repository.FriendRepository
import com.msi.openchat.data.repository.FriendsRepository
import com.msi.openchat.data.repository.UserRepository
import com.msi.openchat.feature.voice.AudioPlayerHelper
import com.msi.openchat.feature.voice.AudioRecorderHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

object ServiceLocator {
    private var appContext: Context? = null
    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @Volatile private var _networkMonitor: com.msi.openchat.core.common.NetworkMonitor? = null
    @Volatile private var _themeRepository: com.msi.openchat.core.theme.ThemeRepository? = null
    @Volatile private var _themeResolver: com.msi.openchat.core.theme.ThemeResolver? = null
    @Volatile private var _themeRuntime: com.msi.openchat.core.theme.ThemeRuntime? = null
    @Volatile private var _themeManager: com.msi.openchat.core.theme.ThemeManager? = null
    @Volatile private var _sessionManager: SessionManager? = null
    @Volatile private var _authManager: FirebaseAuthManager? = null
    @Volatile private var _userRepository: UserRepository? = null
    @Volatile private var _presenceManager: com.msi.openchat.core.presence.PresenceManager? = null
    @Volatile private var _authRepository: AuthRepository? = null
    @Volatile private var _friendsRepository: FriendsRepository? = null
    @Volatile private var _userEnvironmentSyncManager: com.msi.openchat.core.sync.UserEnvironmentSyncManager? = null
    @Volatile private var _callRepository: CallRepository? = null
    @Volatile private var _audioRecorderHelper: AudioRecorderHelper? = null
    @Volatile private var _openChatAIEngine: com.msi.openchat.core.ai.OpenChatAIEngine? = null
    @Volatile private var _emojiRepository: com.msi.openchat.core.emoji.EmojiRepository? = null
    @Volatile private var _reactionManager: com.msi.openchat.feature.chat.interaction.ReactionManager? = null

    fun initialize(context: Context) {
        val nextAppContext = context.applicationContext
        synchronized(this) {
            val prevAppContext = appContext
            if (prevAppContext != null && prevAppContext !== nextAppContext) {
                resetContextBoundSingletonsLocked()
            }
            appContext = nextAppContext
        }
        com.msi.openchat.core.common.CoreAppContext.init(nextAppContext)
        com.msi.openchat.core.common.CoreAppContext.networkConnectivityProvider = {
            networkMonitor.status.value.isConnected
        }
        com.msi.openchat.core.security.SecureStorageManager.pinHashSyncDelegate =
            com.msi.openchat.core.security.SecureStorageManager.PinHashSyncDelegate { ctx, pin ->
                if (!pin.isNullOrBlank()) {
                    com.msi.openchat.core.privacy.PrivacyPinManager.storePinHashOnly(ctx, pin)
                } else {
                    com.msi.openchat.core.privacy.PrivacyPinManager.clearPinHash(ctx)
                }
            }
        com.msi.openchat.service.notification.OpenChatNotificationManager.initChannels(nextAppContext)
    }

    private fun resetContextBoundSingletonsLocked() {
        _themeManager?.dispose()
        _themeManager = null
        _themeRuntime = null
        _themeRepository = null
        _themeResolver = null
        _sessionManager = null
        _authManager = null
        _userRepository = null
        _presenceManager = null
        _authRepository = null
        _friendsRepository = null
        _networkMonitor = null
        _userEnvironmentSyncManager = null
        _callRepository = null
        _audioRecorderHelper = null
        _openChatAIEngine = null
        _emojiRepository = null
        _reactionManager = null
        activeDatabase = null
        activeChatRepository = null
        activeUserId = null
    }

    val context: Context
        get() = appContext ?: throw IllegalStateException("ServiceLocator not initialized")

    @SuppressLint("PrivateApi")
    fun contextOrNull(): Context? {
        appContext?.let { return it }
        return try {
            val cls = Class.forName("android.app.ActivityThread")
            val app = cls.getMethod("currentApplication").invoke(null) as? Context
            app?.applicationContext
        } catch (_: Exception) {
            null
        }
    }

    fun getString(@StringRes resId: Int, vararg formatArgs: Any): String {
        val ctx = contextOrNull() ?: throw IllegalStateException("ServiceLocator not initialized")
        return if (formatArgs.isEmpty()) {
            ctx.getString(resId)
        } else {
            ctx.getString(resId, *formatArgs)
        }
    }

    val networkMonitor: com.msi.openchat.core.common.NetworkMonitor
        get() = _networkMonitor ?: synchronized(this) {
            _networkMonitor ?: com.msi.openchat.core.common.NetworkMonitor(context).also { _networkMonitor = it }
        }

    val themeRepository: com.msi.openchat.core.theme.ThemeRepository
        get() = _themeRepository ?: synchronized(this) {
            _themeRepository ?: com.msi.openchat.core.theme.ThemeRepository(context).also { _themeRepository = it }
        }

    val themeResolver: com.msi.openchat.core.theme.ThemeResolver
        get() = _themeResolver ?: synchronized(this) {
            _themeResolver ?: com.msi.openchat.core.theme.ThemeResolver().also { _themeResolver = it }
        }

    val themeRuntime: com.msi.openchat.core.theme.ThemeRuntime
        get() = _themeRuntime ?: synchronized(this) {
            _themeRuntime ?: com.msi.openchat.core.theme.ThemeRuntime(
                context = context,
                repository = themeRepository,
                resolver = themeResolver
            ).also { _themeRuntime = it }
        }

    val themeManager: com.msi.openchat.core.theme.ThemeManager
        get() = _themeManager ?: synchronized(this) {
            _themeManager ?: com.msi.openchat.core.theme.ThemeManager(context, themeRuntime).also { _themeManager = it }
        }

    val sessionManager: SessionManager
        get() = _sessionManager ?: synchronized(this) {
            _sessionManager ?: SessionManager(context).also { _sessionManager = it }
        }

    val authManager: FirebaseAuthManager
        get() = _authManager ?: synchronized(this) {
            _authManager ?: FirebaseAuthManager(
                context = context,
                sessionManager = sessionManager
            ).also { _authManager = it }
        }

    val firebaseManager: FirebaseManager by lazy {
        FirebaseManager.getInstance()
    }

    val userRepository: UserRepository
        get() = _userRepository ?: synchronized(this) {
            _userRepository ?: UserRepository(sessionManager).also { _userRepository = it }
        }

    val presenceManager: com.msi.openchat.core.presence.PresenceManager
        get() = _presenceManager ?: synchronized(this) {
            _presenceManager ?: com.msi.openchat.core.presence.PresenceManager(
                userRepository = userRepository,
                sessionManager = sessionManager,
                networkMonitor = networkMonitor
            ).also { _presenceManager = it }
        }

    val authRepository: AuthRepository
        get() = _authRepository ?: synchronized(this) {
            _authRepository ?: AuthRepository(sessionManager, authManager, userRepository).also { _authRepository = it }
        }

    val friendRepository: FriendRepository
        get() = friendsRepository

    val friendsRepository: FriendsRepository
        get() = _friendsRepository ?: synchronized(this) {
            _friendsRepository ?: FriendsRepository(sessionManager, userRepository).also { _friendsRepository = it }
        }

    @Volatile
    private var activeUserId: String? = null
    @Volatile
    private var activeDatabase: com.msi.openchat.data.local.OpenChatDatabase? = null
    @Volatile
    private var activeChatRepository: ChatRepository? = null

    val database: com.msi.openchat.data.local.OpenChatDatabase
        get() {
            val uid = try { sessionManager.getUserId() } catch (_: Exception) { null }
            if (activeDatabase == null || activeUserId != uid) {
                synchronized(this) {
                    if (activeDatabase == null || activeUserId != uid) {
                        activeUserId = uid
                        activeDatabase = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)
                        activeChatRepository = null
                        if (!uid.isNullOrBlank()) {
                            com.msi.openchat.core.backend.BackendManager.ensureBoundForUser(context, uid)
                        }
                    }
                }
            }
            return activeDatabase!!
        }

    val messageDao: com.msi.openchat.data.local.dao.MessageDao
        get() = database.messageDao()

    val conversationDao: com.msi.openchat.data.local.dao.ConversationDao
        get() = database.conversationDao()

    val chatRepository: ChatRepository
        get() {
            val uid = try { sessionManager.getUserId() } catch (_: Exception) { null }
            val db = database
            if (activeChatRepository == null || activeUserId != uid) {
                synchronized(this) {
                    if (activeChatRepository == null || activeUserId != uid) {
                        activeUserId = uid
                        activeChatRepository = ChatRepository(
                            sessionManager = sessionManager,
                            userRepository = userRepository,
                            messageDao = db.messageDao(),
                            conversationDao = db.conversationDao()
                        )
                    }
                }
            }
            return activeChatRepository!!
        }

    fun onUserLoggedIn(userId: String) {
        synchronized(this) {
            activeUserId = userId
            activeDatabase = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, userId)
            activeChatRepository = ChatRepository(
                sessionManager = sessionManager,
                userRepository = userRepository,
                messageDao = activeDatabase!!.messageDao(),
                conversationDao = activeDatabase!!.conversationDao()
            )
            com.msi.openchat.core.backend.BackendManager.onUserLoggedIn(context, userId)
        }
    }

    fun onUserLoggedOut() {
        val oldUserId = activeUserId
        synchronized(this) {
            activeUserId = null
            activeChatRepository = null
            activeDatabase = null
            userEnvironmentSyncManager.reset()
            if (!oldUserId.isNullOrBlank()) {
                com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, oldUserId)
            }
            userRepository.clearCache()
            com.msi.openchat.core.backend.BackendManager.onUserLoggedOut()
            try {
                val imageLoader = coil.Coil.imageLoader(context)
                imageLoader.memoryCache?.clear()
                imageLoader.diskCache?.clear()
            } catch (_: Exception) {}
            try {
                com.msi.openchat.core.privacy.LocalDataCleanupManager.runLogoutCleanupIfEnabled(context)
            } catch (_: Exception) {}
        }
    }

    val userEnvironmentSyncManager: com.msi.openchat.core.sync.UserEnvironmentSyncManager
        get() = _userEnvironmentSyncManager ?: synchronized(this) {
            _userEnvironmentSyncManager ?: com.msi.openchat.core.sync.UserEnvironmentSyncManager(context)
                .also { _userEnvironmentSyncManager = it }
        }

    fun clearAllInMemoryCaches() {
        userRepository.clearCache()
        try {
            coil.Coil.imageLoader(context).memoryCache?.clear()
        } catch (_: Exception) {}
    }

    val callRepository: CallRepository
        get() = _callRepository ?: synchronized(this) {
            _callRepository ?: CallRepository(sessionManager, userRepository).also { _callRepository = it }
        }

    val videoCallRepository: com.msi.openchat.feature.videocall.VideoCallRepository by lazy {
        com.msi.openchat.feature.videocall.VideoCallRepository()
    }

    val audioRecorderHelper: AudioRecorderHelper
        get() = _audioRecorderHelper ?: synchronized(this) {
            _audioRecorderHelper ?: AudioRecorderHelper(context).also { _audioRecorderHelper = it }
        }

    val audioPlayerHelper: AudioPlayerHelper by lazy {
        AudioPlayerHelper()
    }

    val openChatAiRepository: com.msi.openchat.core.ai.OpenChatAiRepository by lazy {
        com.msi.openchat.core.ai.OpenChatAiRepository()
    }

    val openChatAIEngine: com.msi.openchat.core.ai.OpenChatAIEngine
        get() = _openChatAIEngine ?: synchronized(this) {
            _openChatAIEngine ?: com.msi.openchat.core.ai.OpenChatAIEngine(context).also {
                _openChatAIEngine = it
            }
        }

    val emojiRepository: com.msi.openchat.core.emoji.EmojiRepository
        get() = _emojiRepository ?: synchronized(this) {
            _emojiRepository ?: com.msi.openchat.core.emoji.EmojiRepository(context).also {
                _emojiRepository = it
            }
        }

    val reactionManager: com.msi.openchat.feature.chat.interaction.ReactionManager
        get() = _reactionManager ?: synchronized(this) {
            _reactionManager ?: com.msi.openchat.feature.chat.interaction.ReactionManager(
                emojiRepositoryProvider = { contextOrNull()?.let { emojiRepository } }
            ).also {
                _reactionManager = it
            }
        }

    @androidx.annotation.VisibleForTesting
    fun resetOpenChatAIEngineForTests() {
        synchronized(this) {
            _openChatAIEngine = null
        }
    }
}
