package com.example

import android.content.Intent
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.databinding.ActivityMainBinding
import com.google.android.material.color.DynamicColors
import android.content.res.Configuration
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.SystemBarsThemeAdapter
import com.msi.openchat.core.theme.ThemeResolver
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.feature.auth.AuthFragment
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.chat.ChatFragment
import com.msi.openchat.feature.friends.AddFriendFragment
import com.msi.openchat.feature.friends.FriendRequestsFragment
import com.msi.openchat.feature.home.HomeFragment
import com.msi.openchat.feature.profile.ProfileFragment
import com.msi.openchat.feature.security.AppLockFragment
import com.msi.openchat.feature.settings.SettingsFragment
import com.msi.openchat.feature.sync.PostLoginSyncFragment
import com.msi.openchat.feature.videocall.VideoCallActivity
import com.msi.openchat.feature.videocall.VideoCallManager
import com.msi.openchat.feature.videocall.VideoCallStatus
import com.msi.openchat.feature.videocall.VideoCallUiState
import com.msi.openchat.service.call.AudioCallSessionState
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.WebRtcCallState
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(),
    com.msi.openchat.core.privacy.SecurityAutomationController.InactivityLockListener,
    com.msi.openchat.core.privacy.SecurityAutomationController.SecureSurfaceProvider {

    private data class PendingChatNav(
        val conversationId: String,
        val contactName: String,
        val contactId: String,
        val autoSendHi: Boolean
    )

    private lateinit var binding: ActivityMainBinding
    private var pendingPostSyncIntent: Intent? = null
    private var pendingNavigateBackToChatList: Boolean = false
    private var pendingLockedChatNav: PendingChatNav? = null

    private val lockedChatAuthLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pending = pendingLockedChatNav
        pendingLockedChatNav = null
        if (result.resultCode == RESULT_OK && pending != null) {
            com.msi.openchat.core.privacy.ChatPrivacyManager.markUnlocked(pending.conversationId)
            openChatFragmentInternal(
                conversationId = pending.conversationId,
                contactName = pending.contactName,
                contactId = pending.contactId,
                autoSendHi = pending.autoSendHi
            )
        }
    }

    private val fragmentLifecycleCallbacks = object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(
            fm: androidx.fragment.app.FragmentManager,
            f: androidx.fragment.app.Fragment,
            v: View,
            savedInstanceState: Bundle?
        ) {
            refreshActiveCallBanner()
            syncStatusBarColor()
            syncAppBackground()
            if (::binding.isInitialized) {
                ViewCompat.requestApplyInsets(binding.rootCoordinator)
            }
        }

        override fun onFragmentResumed(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
            refreshActiveCallBanner()
            syncStatusBarColor()
            syncAppBackground()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Ensure saved theme mode is applied before inflating views
        com.msi.openchat.core.theme.ThemeManager.applySavedTheme(this)

        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI or Firebase operations
        com.msi.openchat.core.ai.configureAppCheck(this, intent)

        // When activity is recreated (e.g. theme change), apply smooth fade transition
        if (savedInstanceState != null) {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(android.app.Activity.OVERRIDE_TRANSITION_OPEN, R.anim.fade_in, R.anim.fade_out)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
            }
        }

        // Initialize core dependencies
        ServiceLocator.initialize(applicationContext)

        // Material You dynamic colors
        DynamicColors.applyToActivityIfAvailable(this)

        if (ServiceLocator.themeManager.isAmoledMode(this)) {
            theme.applyStyle(R.style.ThemeOverlay_OpenChat_Amoled, true)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdgeInsets()

        binding.layoutActiveCallBanner.setOnClickListener {
            openActiveCallScreen()
        }
        supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentLifecycleCallbacks, false)
        supportFragmentManager.addOnBackStackChangedListener {
            refreshActiveCallBanner()
            syncStatusBarColor()
            syncAppBackground()
        }

        // Sync status bar color, icon appearance, and global background overlay
        syncStatusBarColor()
        syncAppBackground()

        // Relaunch Credential Check: If user credentials exist in secure storage, validate and refresh token
        if (ServiceLocator.sessionManager.hasSecureCredentials()) {
            ServiceLocator.applicationScope.launch {
                try {
                    ServiceLocator.authManager.getValidAccessToken()
                    val uid = ServiceLocator.sessionManager.getUserId()
                    if (!uid.isNullOrBlank()) {
                        ServiceLocator.authRepository.syncAppLockFromRemote(uid)
                    }
                } catch (_: Exception) {}
            }
        }

        // Initialize notification channels for calls and messages
        OpenChatNotificationManager.initChannels(applicationContext)

        // Sync FCM push notification token
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val token = task.result
                    val uid = ServiceLocator.sessionManager.getUserId()
                    if (!token.isNullOrBlank() && !uid.isNullOrBlank()) {
                        ServiceLocator.applicationScope.launch {
                            try {
                                ServiceLocator.userRepository.updateFcmToken(uid, token)
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        observeNetwork()
        observeAuthState()
        observeActiveCall()
        observeTheme()

        if (savedInstanceState == null) {
            setupInitialFragment()
            handleIntent(intent)
        }
    }

    private var lastObservedThemeConfigHash: Int? = null

    private fun setupEdgeToEdgeInsets() {
        val netLeft = binding.layoutNetworkBanner.paddingLeft
        val netTop = binding.layoutNetworkBanner.paddingTop
        val netRight = binding.layoutNetworkBanner.paddingRight
        val netBottom = binding.layoutNetworkBanner.paddingBottom

        val callLeft = binding.layoutActiveCallBanner.paddingLeft
        val callTop = binding.layoutActiveCallBanner.paddingTop
        val callRight = binding.layoutActiveCallBanner.paddingRight
        val callBottom = binding.layoutActiveCallBanner.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootCoordinator) { _, insets ->
            val topInset = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            val networkVisible = binding.layoutNetworkBanner.visibility == View.VISIBLE
            val callVisible = binding.layoutActiveCallBanner.visibility == View.VISIBLE
            binding.layoutNetworkBanner.setPadding(
                netLeft,
                netTop + if (networkVisible) topInset else 0,
                netRight,
                netBottom
            )
            binding.layoutActiveCallBanner.setPadding(
                callLeft,
                callTop + if (!networkVisible && callVisible) topInset else 0,
                callRight,
                callBottom
            )
            buildFragmentChildInsets(insets, networkVisible || callVisible)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.fragmentContainer) { _, insets ->
            val anyBannerVisible = binding.layoutNetworkBanner.visibility == View.VISIBLE ||
                binding.layoutActiveCallBanner.visibility == View.VISIBLE
            buildFragmentChildInsets(insets, anyBannerVisible)
        }
        ViewCompat.requestApplyInsets(binding.rootCoordinator)
    }

    private fun buildFragmentChildInsets(
        insets: WindowInsetsCompat,
        bannerVisible: Boolean
    ): WindowInsetsCompat {
        if (!bannerVisible) return insets
        val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        val sysIgnoring = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())
        val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        return WindowInsetsCompat.Builder(insets)
            .setInsets(
                WindowInsetsCompat.Type.systemBars(),
                androidx.core.graphics.Insets.of(sys.left, 0, sys.right, sys.bottom)
            )
            .setInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars(),
                androidx.core.graphics.Insets.of(sysIgnoring.left, 0, sysIgnoring.right, sysIgnoring.bottom)
            )
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                androidx.core.graphics.Insets.of(cutout.left, 0, cutout.right, cutout.bottom)
            )
            .build()
    }

    private fun observeTheme() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                    val prevHash = lastObservedThemeConfigHash
                    lastObservedThemeConfigHash = resolved.configHash
                    val configChanged = prevHash != null && prevHash != resolved.configHash
                    syncStatusBarColor()
                    syncAppBackground()
                    refreshActiveCallBanner()
                    if (configChanged) {
                        com.msi.openchat.core.motion.AppMotion.animateThemeCrossfade(this@MainActivity)
                    }
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ServiceLocator.themeRuntime.refreshForConfiguration(this)
    }

    private fun observeAuthState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.authRepository.authState.collect { authState ->
                    when (authState) {
                        is com.msi.openchat.core.security.AuthState.LoggedOut,
                        is com.msi.openchat.core.security.AuthState.Unauthenticated -> {
                            if (!ServiceLocator.sessionManager.isAuthenticated()) {
                                navigateToAuth()
                            }
                        }
                        is com.msi.openchat.core.security.AuthState.SessionExpired -> {
                            navigateToAuth()
                        }
                        is com.msi.openchat.core.security.AuthState.Authenticated -> {
                            // Navigation from AuthFragment is driven by AuthViewModel.uiState.isAuthenticated
                            // after sessionManager and profile persistence finish in AuthRepository.
                        }
                        else -> Unit
                    }
                    refreshActiveCallBanner()
                }
            }
        }
    }

    private var lastObservedNetConnected: Boolean? = null
    private var networkBannerAutoHideJob: kotlinx.coroutines.Job? = null
    private var currentBannerState: BannerNetState = BannerNetState.HIDDEN

    private enum class BannerNetState {
        HIDDEN,
        NO_INTERNET,
        RECONNECTING,
        CONNECTED
    }

    private fun observeNetwork() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.networkMonitor.status.collect { status ->
                    val wasConnected = lastObservedNetConnected
                    lastObservedNetConnected = status.isConnected

                    val refreshInsets = Runnable {
                        if (::binding.isInitialized) {
                            ViewCompat.requestApplyInsets(binding.rootCoordinator)
                        }
                    }

                    when {
                        !status.isConnected -> {
                            networkBannerAutoHideJob?.cancel()
                            currentBannerState = BannerNetState.NO_INTERNET
                            binding.layoutNetworkBanner.setBackgroundColor(android.graphics.Color.parseColor("#D32F2F"))
                            binding.progressNetworkBanner.visibility = View.GONE
                            binding.textNetworkBanner.text = getString(R.string.network_no_internet_connection)
                            com.msi.openchat.core.motion.AppMotion.setVisibleAnimated(
                                binding.layoutNetworkBanner,
                                true,
                                onEnd = refreshInsets
                            )
                            refreshInsets.run()
                        }
                        status.isUnstable -> {
                            networkBannerAutoHideJob?.cancel()
                            currentBannerState = BannerNetState.RECONNECTING
                            binding.layoutNetworkBanner.setBackgroundColor(android.graphics.Color.parseColor("#ED6C02"))
                            binding.progressNetworkBanner.visibility = View.VISIBLE
                            binding.textNetworkBanner.text = getString(R.string.network_reconnecting)
                            com.msi.openchat.core.motion.AppMotion.setVisibleAnimated(
                                binding.layoutNetworkBanner,
                                true,
                                onEnd = refreshInsets
                            )
                            refreshInsets.run()
                        }
                        wasConnected == false || currentBannerState == BannerNetState.NO_INTERNET || currentBannerState == BannerNetState.RECONNECTING -> {
                            networkBannerAutoHideJob?.cancel()
                            currentBannerState = BannerNetState.RECONNECTING
                            binding.layoutNetworkBanner.setBackgroundColor(android.graphics.Color.parseColor("#ED6C02"))
                            binding.progressNetworkBanner.visibility = View.VISIBLE
                            binding.textNetworkBanner.text = getString(R.string.network_reconnecting)
                            com.msi.openchat.core.motion.AppMotion.setVisibleAnimated(binding.layoutNetworkBanner, true)
                            refreshInsets.run()
                            try {
                                com.msi.openchat.core.backend.BackendManager.outbox.retryAllFailedAndDrain()
                            } catch (_: Exception) {}
                            networkBannerAutoHideJob = lifecycleScope.launch {
                                kotlinx.coroutines.delay(900L)
                                if (!::binding.isInitialized) return@launch
                                currentBannerState = BannerNetState.CONNECTED
                                binding.layoutNetworkBanner.setBackgroundColor(android.graphics.Color.parseColor("#2E7D32"))
                                binding.progressNetworkBanner.visibility = View.GONE
                                binding.textNetworkBanner.text = getString(R.string.network_connected)
                                kotlinx.coroutines.delay(1800L)
                                if (!::binding.isInitialized) return@launch
                                currentBannerState = BannerNetState.HIDDEN
                                com.msi.openchat.core.motion.AppMotion.setVisibleAnimated(
                                    binding.layoutNetworkBanner,
                                    false,
                                    onEnd = refreshInsets
                                )
                            }
                        }
                        else -> {
                            if (currentBannerState != BannerNetState.CONNECTED && binding.layoutNetworkBanner.visibility == View.VISIBLE) {
                                currentBannerState = BannerNetState.HIDDEN
                                com.msi.openchat.core.motion.AppMotion.setVisibleAnimated(
                                    binding.layoutNetworkBanner,
                                    false,
                                    onEnd = refreshInsets
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun observeActiveCall() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    CallSessionCoordinator.uiState,
                    VideoCallManager.uiState
                ) { audioState, videoState ->
                    audioState to videoState
                }.collect { (audioState, videoState) ->
                    renderActiveCallBanner(audioState, videoState)
                }
            }
        }
    }

    private fun refreshActiveCallBanner() {
        if (!::binding.isInitialized) return
        renderActiveCallBanner(CallSessionCoordinator.uiState.value, VideoCallManager.uiState.value)
    }

    private var lastCallBannerSignature: Triple<Int, Boolean, String>? = null

    internal fun renderActiveCallBanner(
        audioState: AudioCallSessionState = CallSessionCoordinator.uiState.value,
        videoState: VideoCallUiState = VideoCallManager.uiState.value
    ) {
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (!ServiceLocator.sessionManager.isAuthenticated() ||
            currentFragment is AuthFragment ||
            currentFragment is AppLockFragment
        ) {
            if (binding.layoutActiveCallBanner.visibility != View.GONE) {
                binding.layoutActiveCallBanner.visibility = View.GONE
                lastCallBannerSignature = null
                ViewCompat.requestApplyInsets(binding.rootCoordinator)
            }
            return
        }

        val isAudioActive = audioState.isCallActive &&
            audioState.callId.isNotBlank() &&
            audioState.connectionState != WebRtcCallState.ENDED &&
            audioState.connectionState != WebRtcCallState.FAILED
        if (isAudioActive) {
            val peerName = audioState.contactName
                .ifBlank { CallSessionCoordinator.contactName.value }
                .ifBlank { getString(R.string.common_contact) }
            val isReconnecting = audioState.connectionState == WebRtcCallState.RECONNECTING ||
                audioState.connectionState == WebRtcCallState.DISCONNECTED
            val durationText = if (audioState.durationSeconds > 0 ||
                audioState.connectionState == WebRtcCallState.CONNECTED
            ) {
                val mins = audioState.durationSeconds / 60
                val secs = audioState.durationSeconds % 60
                getString(R.string.common_duration_mm_ss, mins, secs)
            } else {
                audioState.callStatus.ifBlank { getString(R.string.common_connecting) }
            }

            val wasVisible = binding.layoutActiveCallBanner.visibility == View.VISIBLE
            if (!wasVisible) {
                binding.layoutActiveCallBanner.visibility = View.VISIBLE
            }
            val sig = Triple(1, isReconnecting, peerName)
            if (lastCallBannerSignature != sig) {
                lastCallBannerSignature = sig
                binding.layoutActiveCallBanner.setBackgroundColor(
                    ContextCompat.getColor(
                        this,
                        if (isReconnecting) R.color.color_active_call_banner_reconnecting_bg
                        else R.color.color_active_call_banner_bg
                    )
                )
                binding.imgActiveCallIcon.setImageResource(R.drawable.outline_call_24)
                binding.textActiveCallTitle.text = getString(R.string.active_call_voice_label, peerName)
                binding.textActiveCallSubtitle.text = getString(R.string.active_call_tap_to_return)
            }
            if (binding.textActiveCallDuration.text?.toString() != durationText) {
                binding.textActiveCallDuration.text = durationText
            }
            if (!wasVisible) ViewCompat.requestApplyInsets(binding.rootCoordinator)
            return
        }

        val videoStatus = videoState.status
        val isVideoActive = videoStatus !is VideoCallStatus.Idle && videoStatus !is VideoCallStatus.Ended
        if (isVideoActive) {
            val peerName = videoState.peerName.ifBlank { getString(R.string.common_contact) }
            val isReconnecting = videoStatus is VideoCallStatus.Reconnecting || videoState.isReconnecting
            val durationText = when {
                videoStatus is VideoCallStatus.Connected -> videoState.formattedDuration
                isReconnecting -> getString(R.string.common_reconnecting_ellipsis)
                videoStatus is VideoCallStatus.OutgoingCalling -> getString(R.string.call_calling_ellipsis)
                videoStatus is VideoCallStatus.IncomingRinging -> getString(R.string.call_ringing_ellipsis)
                else -> getString(R.string.common_connecting)
            }

            val wasVisible = binding.layoutActiveCallBanner.visibility == View.VISIBLE
            if (!wasVisible) {
                binding.layoutActiveCallBanner.visibility = View.VISIBLE
            }
            val sig = Triple(2, isReconnecting, peerName)
            if (lastCallBannerSignature != sig) {
                lastCallBannerSignature = sig
                binding.layoutActiveCallBanner.setBackgroundColor(
                    ContextCompat.getColor(
                        this,
                        if (isReconnecting) R.color.color_active_call_banner_reconnecting_bg
                        else R.color.color_active_call_banner_bg
                    )
                )
                binding.imgActiveCallIcon.setImageResource(R.drawable.baseline_videocam_24)
                binding.textActiveCallTitle.text = getString(R.string.active_call_video_label, peerName)
                binding.textActiveCallSubtitle.text = getString(R.string.active_call_tap_to_return)
            }
            if (binding.textActiveCallDuration.text?.toString() != durationText) {
                binding.textActiveCallDuration.text = durationText
            }
            if (!wasVisible) ViewCompat.requestApplyInsets(binding.rootCoordinator)
            return
        }

        if (binding.layoutActiveCallBanner.visibility != View.GONE) {
            binding.layoutActiveCallBanner.visibility = View.GONE
            lastCallBannerSignature = null
            ViewCompat.requestApplyInsets(binding.rootCoordinator)
        }
    }

    internal fun openActiveCallScreen(
        audioState: AudioCallSessionState = CallSessionCoordinator.uiState.value,
        videoState: VideoCallUiState = VideoCallManager.uiState.value
    ) {
        val isAudioActive = audioState.isCallActive &&
            audioState.callId.isNotBlank() &&
            audioState.connectionState != WebRtcCallState.ENDED &&
            audioState.connectionState != WebRtcCallState.FAILED
        if (isAudioActive) {
            val peerId = audioState.contactId.ifBlank { CallSessionCoordinator.contactId.value }
            val peerName = audioState.contactName
                .ifBlank { CallSessionCoordinator.contactName.value }
                .ifBlank { getString(R.string.common_contact) }
            val targetIntent = if (audioState.isIncomingWaiting) {
                AudioCallActivity.createIncomingIntent(
                    context = this,
                    callId = audioState.callId,
                    callerId = peerId,
                    callerName = peerName
                )
            } else {
                AudioCallActivity.createResumeIntent(
                    context = this,
                    callId = audioState.callId,
                    contactId = peerId,
                    contactName = peerName,
                    isIncoming = !audioState.isCaller
                )
            }
            startActivity(targetIntent)
            return
        }

        val videoStatus = videoState.status
        if (videoStatus !is VideoCallStatus.Idle && videoStatus !is VideoCallStatus.Ended) {
            val peerName = videoState.peerName.ifBlank { getString(R.string.common_contact) }
            val targetIntent = when (videoStatus) {
                is VideoCallStatus.IncomingRinging -> VideoCallActivity.createIncomingIntent(
                    context = this,
                    callId = videoState.callId.ifBlank { videoStatus.callId },
                    callerId = videoState.peerId.ifBlank { videoStatus.callerId },
                    callerName = peerName
                )
                else -> VideoCallActivity.createResumeIntent(this)
            }
            startActivity(targetIntent)
        }
    }

    private fun setupInitialFragment() {
        val uid = ServiceLocator.sessionManager.getUserId()
        val initialFragment = when {
            !ServiceLocator.sessionManager.isAuthenticated() -> AuthFragment.newInstance()
            ServiceLocator.sessionManager.secureStorage.isAppLockRequired() &&
                    !ServiceLocator.sessionManager.secureStorage.isAppUnlocked() -> AppLockFragment.newInstance()
            !ServiceLocator.userEnvironmentSyncManager.isEnvironmentReadyFor(uid) ->
                PostLoginSyncFragment.newInstance(forceRefresh = false)
            else -> HomeFragment.newInstance()
        }

        supportFragmentManager.commit {
            replace(R.id.fragment_container, initialFragment)
        }
    }

    fun navigateToPostLoginSync(forceRefresh: Boolean = true) {
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (currentFragment is PostLoginSyncFragment) return
        try {
            while (supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStackImmediate()
            }
        } catch (_: Exception) {
            supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        supportFragmentManager.commit(allowStateLoss = true) {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(
                this,
                this@MainActivity,
                com.msi.openchat.core.motion.AppMotion.FragmentStyle.ROOT_FADE
            )
            replace(R.id.fragment_container, PostLoginSyncFragment.newInstance(forceRefresh))
        }
        refreshActiveCallBanner()
    }

    fun onUserEnvironmentSyncCompleted() {
        navigateToHome(requestNotificationSetup = true)
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        if (pendingNavigateBackToChatList) {
            pendingNavigateBackToChatList = false
            navigateBackToChatList()
        }
    }

    fun navigateBackToChatList() {
        try {
            val homeVm = ViewModelProvider(this)[com.msi.openchat.feature.home.HomeViewModel::class.java]
            homeVm.clearSelection()
            homeVm.selectTab(0)
        } catch (_: Exception) {}

        if (supportFragmentManager.isStateSaved) {
            pendingNavigateBackToChatList = true
            return
        }

        try {
            supportFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        } catch (_: IllegalStateException) {
            pendingNavigateBackToChatList = true
            if (!isFinishing && !isDestroyed) {
                window.decorView.post {
                    if (!isFinishing && !isDestroyed && !supportFragmentManager.isDestroyed && !supportFragmentManager.isStateSaved) {
                        pendingNavigateBackToChatList = false
                        navigateBackToChatList()
                    }
                }
            }
            return
        } catch (_: Exception) {
            try {
                while (supportFragmentManager.backStackEntryCount > 0) {
                    supportFragmentManager.popBackStackImmediate()
                }
            } catch (_: Exception) {}
        }

        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (currentFragment !is HomeFragment) {
            navigateToHome()
        } else {
            refreshActiveCallBanner()
            syncStatusBarColor()
            syncAppBackground()
        }
    }

    fun navigateToHome(requestNotificationSetup: Boolean = false) {
        try {
            while (supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStackImmediate()
            }
        } catch (_: Exception) {
            supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        supportFragmentManager.commit(allowStateLoss = true) {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(
                this,
                this@MainActivity,
                com.msi.openchat.core.motion.AppMotion.FragmentStyle.ROOT_FADE
            )
            replace(
                R.id.fragment_container,
                HomeFragment.newInstance(requestNotificationSetup = requestNotificationSetup)
            )
        }
        val uid = ServiceLocator.sessionManager.getUserId()
        val deferred = pendingPostSyncIntent
        if (deferred != null && ServiceLocator.userEnvironmentSyncManager.isEnvironmentReadyFor(uid)) {
            pendingPostSyncIntent = null
            handleIntent(deferred)
        }
    }

    fun navigateToAuth() {
        try {
            while (supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStackImmediate()
            }
        } catch (_: Exception) {
            supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (currentFragment !is AuthFragment) {
            supportFragmentManager.commit(allowStateLoss = true) {
                com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(
                    this,
                    this@MainActivity,
                    com.msi.openchat.core.motion.AppMotion.FragmentStyle.ROOT_FADE
                )
                replace(R.id.fragment_container, AuthFragment.newInstance())
            }
        }
    }

    fun navigateToChat(
        conversationId: String,
        contactName: String,
        contactId: String,
        autoSendHi: Boolean = false
    ) {
        if (com.msi.openchat.core.privacy.ChatPrivacyManager.requiresAuthToOpen(this, conversationId)) {
            pendingLockedChatNav = PendingChatNav(conversationId, contactName, contactId, autoSendHi)
            lockedChatAuthLauncher.launch(
                com.msi.openchat.feature.privacy.PrivacyAuthActivity.createVerifyIntent(
                    this,
                    getString(R.string.privacy_auth_chat_subtitle),
                    "open_chat",
                    conversationId
                )
            )
            com.msi.openchat.core.motion.AppMotion.applyActivityOpenTransition(
                this,
                com.msi.openchat.core.motion.AppMotion.ActivityStyle.MODAL
            )
            return
        }
        openChatFragmentInternal(conversationId, contactName, contactId, autoSendHi)
    }

    private fun openChatFragmentInternal(
        conversationId: String,
        contactName: String,
        contactId: String,
        autoSendHi: Boolean
    ) {
        supportFragmentManager.commit(allowStateLoss = true) {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(
                this,
                this@MainActivity,
                com.msi.openchat.core.motion.AppMotion.FragmentStyle.CHAT_ZOOM_FADE
            )
            replace(
                R.id.fragment_container,
                ChatFragment.newInstance(conversationId, contactName, contactId, autoSendHi)
            )
            addToBackStack("chat")
        }
    }

    fun navigateToCall(
        contactId: String,
        contactName: String,
        callId: String? = null,
        isIncoming: Boolean = false,
        isAlreadyAnswered: Boolean = false
    ) {
        if (isIncoming && !callId.isNullOrBlank()) {
            if (isAlreadyAnswered) {
                startActivity(
                    AudioCallActivity.createActiveIntent(
                        context = this,
                        callId = callId,
                        contactId = contactId,
                        contactName = contactName,
                        isIncoming = true
                    )
                )
            } else {
                startActivity(
                    AudioCallActivity.createIncomingIntent(
                        context = this,
                        callId = callId,
                        callerId = contactId,
                        callerName = contactName
                    )
                )
            }
        } else {
            AudioCallActivity.startOutgoing(
                context = this,
                contactId = contactId,
                contactName = contactName
            )
        }
        com.msi.openchat.core.motion.AppMotion.applyActivityOpenTransition(
            this,
            com.msi.openchat.core.motion.AppMotion.ActivityStyle.CALL
        )
    }

    fun navigateToVideoCall(peerId: String, peerName: String) {
        VideoCallActivity.startOutgoing(this, peerId, peerName)
        com.msi.openchat.core.motion.AppMotion.applyActivityOpenTransition(
            this,
            com.msi.openchat.core.motion.AppMotion.ActivityStyle.CALL
        )
    }

    fun navigateToAddFriends() {
        supportFragmentManager.commit {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(this, this@MainActivity)
            replace(R.id.fragment_container, AddFriendFragment.newInstance())
            addToBackStack("add_friends")
        }
    }

    fun navigateToNewChat(mode: String = com.msi.openchat.feature.chat.NewChatFragment.MODE_CHAT) {
        supportFragmentManager.commit {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(
                this,
                this@MainActivity,
                com.msi.openchat.core.motion.AppMotion.FragmentStyle.MODAL_RISE
            )
            replace(R.id.fragment_container, com.msi.openchat.feature.chat.NewChatFragment.newInstance(mode))
            addToBackStack("new_chat")
        }
    }

    fun navigateToFriendRequests() {
        supportFragmentManager.commit {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(this, this@MainActivity)
            replace(R.id.fragment_container, FriendRequestsFragment.newInstance())
            addToBackStack("friend_requests")
        }
    }

    fun navigateToProfile(userId: String) {
        supportFragmentManager.commit {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(this, this@MainActivity)
            replace(R.id.fragment_container, ProfileFragment.newInstance(userId))
            addToBackStack("profile")
        }
    }

    fun navigateToSettings() {
        supportFragmentManager.commit {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(this, this@MainActivity)
            replace(R.id.fragment_container, SettingsFragment.newInstance())
            addToBackStack("settings")
        }
    }

    fun navigateToOpenChatAi(initialPrompt: String? = null) {
        supportFragmentManager.commit {
            com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(this, this@MainActivity)
            replace(
                R.id.fragment_container,
                com.msi.openchat.feature.ai.OpenChatAiFragment.newInstance(initialPrompt)
            )
            addToBackStack("openchat_ai")
        }
    }

    override fun onStart() {
        super.onStart()
        if (ServiceLocator.sessionManager.isAuthenticated()) {
            com.msi.openchat.core.backend.BackendManager.recallService(
                context = applicationContext,
                target = com.msi.openchat.core.backend.ServiceRecallCoordinator.ServiceTarget.KEEP_ALIVE_BRIDGE,
                reason = "main_activity_start"
            )
        }
        if (com.msi.openchat.OpenChatApplication.shouldEnforceAppLock()) {
            val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
            if (currentFragment !is AppLockFragment && currentFragment !is AuthFragment) {
                supportFragmentManager.commit(allowStateLoss = true) {
                    com.msi.openchat.core.motion.AppMotion.applyFragmentTransition(
                        this,
                        this@MainActivity,
                        com.msi.openchat.core.motion.AppMotion.FragmentStyle.ROOT_FADE
                    )
                    replace(R.id.fragment_container, AppLockFragment.newInstance())
                }
            }
            refreshActiveCallBanner()
        }

        val activeAudioCallId = com.msi.openchat.service.call.CallSessionCoordinator.currentCallId.value
        if (com.msi.openchat.service.call.CallSessionCoordinator.isActive() &&
            !activeAudioCallId.isNullOrBlank() &&
            !com.msi.openchat.service.call.CallSessionCoordinator.hasPresentedUiFor(activeAudioCallId)
        ) {
            startActivity(AudioCallActivity.createResumeIntent(this))
        }
    }

    override fun onResume() {
        super.onResume()
        syncStatusBarColor()
        syncAppBackground()
        refreshActiveCallBanner()
        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(this, getPrivacyScreenSurface())
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev?.action == android.view.MotionEvent.ACTION_DOWN) {
            com.msi.openchat.core.privacy.SecurityAutomationController.onUserInteraction(this)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun getPrivacyScreenSurface(): com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface {
        return when (val current = supportFragmentManager.findFragmentById(R.id.fragment_container)) {
            is AppLockFragment -> com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.LOCKED_SECTION
            is ChatFragment -> current.getActivePrivacySurface()
            else -> com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.STANDARD
        }
    }

    override fun onInactivityLockTriggered() {
        if (isFinishing || isDestroyed) return
        if (com.msi.openchat.OpenChatApplication.shouldEnforceAppLock()) {
            val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
            if (currentFragment !is AppLockFragment && currentFragment !is AuthFragment) {
                supportFragmentManager.commit(allowStateLoss = true) {
                    setCustomAnimations(R.anim.fade_in, R.anim.fade_out)
                    replace(R.id.fragment_container, AppLockFragment.newInstance())
                }
            }
            refreshActiveCallBanner()
        }
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) {
            com.msi.openchat.OpenChatApplication.lockAppImmediatelyIfEnabled()
        }
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentLifecycleCallbacks)
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing && !isChangingConfigurations) {
            com.msi.openchat.OpenChatApplication.lockAppImmediatelyIfEnabled()
        }
    }

    fun syncStatusBarColor() {
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value

        val statusBarBgColor: Int
        val navBarBgColor: Int
        val useTransparentSystemBars: Boolean

        when (currentFragment) {
            is HomeFragment -> {
                val wallpaperCfg = resolved.global.wallpaper.toAppBackgroundConfig()
                val hasWallpaper = wallpaperCfg.isCustom && wallpaperCfg.applyToHome
                useTransparentSystemBars = hasWallpaper
                if (hasWallpaper) {
                    val alphaFrac = AppBackgroundManager.computeBackgroundAlpha(wallpaperCfg.opacityPercent)
                    val barAlpha = kotlin.math.round(255f - (140f * alphaFrac)).toInt().coerceIn(96, 255)
                    statusBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(
                        resolved.home.toolbarBackground,
                        barAlpha
                    )
                    navBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(
                        resolved.home.bottomNavBg,
                        barAlpha
                    )
                } else {
                    statusBarBgColor = resolved.home.toolbarBackground
                    navBarBgColor = resolved.home.bottomNavBg
                }
            }
            is ChatFragment -> {
                val wallpaperCfg = resolved.chat.effectiveWallpaper.toAppBackgroundConfig()
                val hasWallpaper = wallpaperCfg.isCustom
                useTransparentSystemBars = hasWallpaper
                if (hasWallpaper) {
                    val alphaFrac = AppBackgroundManager.computeBackgroundAlpha(wallpaperCfg.opacityPercent)
                    val barAlpha = kotlin.math.round(255f - (115f * alphaFrac)).toInt().coerceIn(120, 255)
                    statusBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(
                        resolved.chat.toolbarBackground,
                        barAlpha
                    )
                    navBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(
                        resolved.chat.composerBg,
                        barAlpha
                    )
                } else {
                    statusBarBgColor = resolved.chat.toolbarBackground
                    navBarBgColor = resolved.chat.composerBg
                }
            }
            is ProfileFragment -> {
                val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()
                useTransparentSystemBars = wpCfg.isCustom
                if (wpCfg.isCustom) {
                    val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)
                    statusBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(resolved.global.surface, barAlpha)
                    navBarBgColor = statusBarBgColor
                } else {
                    statusBarBgColor = resolved.profile.statusBarColor
                    navBarBgColor = resolved.profile.screenBg
                }
            }
            is AppLockFragment -> {
                val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()
                useTransparentSystemBars = wpCfg.isCustom
                if (wpCfg.isCustom) {
                    val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)
                    statusBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(resolved.global.background, barAlpha)
                    navBarBgColor = statusBarBgColor
                } else {
                    statusBarBgColor = resolved.global.background
                    navBarBgColor = resolved.global.background
                }
            }
            else -> {
                val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()
                useTransparentSystemBars = wpCfg.isCustom
                if (wpCfg.isCustom) {
                    val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)
                    statusBarBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(resolved.global.surface, barAlpha)
                    navBarBgColor = statusBarBgColor
                } else {
                    statusBarBgColor = resolved.global.surface
                    navBarBgColor = resolved.global.surface
                }
            }
        }

        val rootView = if (::binding.isInitialized) binding.rootCoordinator else null
        SystemBarsThemeAdapter.apply(
            activity = this,
            rootView = rootView,
            statusBarColor = statusBarBgColor,
            navigationBarColor = navBarBgColor,
            transparentSystemBars = useTransparentSystemBars
        )
    }

    fun syncAppBackground() {
        if (!::binding.isInitialized) return
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()

        when (currentFragment) {
            is PostLoginSyncFragment -> {
                AppBackgroundManager.clearBackground(binding.imgMainAppBackground, binding.viewMainAppBackgroundScrim)
                window.decorView.setBackgroundColor(resolved.global.background)
            }
            is HomeFragment -> {
                window.decorView.setBackgroundColor(resolved.global.background)
                AppBackgroundManager.applyBackground(
                    imageView = binding.imgMainAppBackground,
                    scrimView = binding.viewMainAppBackgroundScrim,
                    config = wpCfg,
                    isDark = resolved.isDark,
                    forHome = true,
                    blurRadiusDp = resolved.glass.wallpaperBlurDp
                )
            }
            is ChatFragment -> {
                val hasIndependentChatWallpaper =
                    resolved.chat.effectiveWallpaper != resolved.global.wallpaper &&
                        resolved.chat.effectiveWallpaper.toAppBackgroundConfig().isCustom
                if (hasIndependentChatWallpaper) {
                    AppBackgroundManager.clearBackground(binding.imgMainAppBackground, binding.viewMainAppBackgroundScrim)
                    window.decorView.setBackgroundColor(resolved.chat.chatBackground)
                } else {
                    window.decorView.setBackgroundColor(resolved.chat.chatBackground)
                    AppBackgroundManager.applyBackground(
                        imageView = binding.imgMainAppBackground,
                        scrimView = binding.viewMainAppBackgroundScrim,
                        config = wpCfg,
                        isDark = resolved.isDark,
                        forHome = false,
                        blurRadiusDp = resolved.glass.wallpaperBlurDp
                    )
                }
            }
            else -> {
                window.decorView.setBackgroundColor(resolved.global.background)
                AppBackgroundManager.applyBackground(
                    imageView = binding.imgMainAppBackground,
                    scrimView = binding.viewMainAppBackgroundScrim,
                    config = wpCfg,
                    isDark = resolved.isDark,
                    forHome = false,
                    blurRadiusDp = resolved.glass.wallpaperBlurDp
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return

        // Intercept Firebase Email Link / email verification redirect URLs before deferring
        // unauthenticated intents so users clicking the verification link log directly in.
        val incomingAuthLink = intent.dataString
        if (!incomingAuthLink.isNullOrBlank() &&
            ServiceLocator.authRepository.isAuthVerificationLink(incomingAuthLink)
        ) {
            ViewModelProvider(this)[com.msi.openchat.feature.auth.AuthViewModel::class.java]
                .handleIncomingVerificationLink(incomingAuthLink)
            return
        }

        // Phase 0 security fix: defer call / deep-link / notification navigation intents until the
        // user is authenticated and the app lock is satisfied. Prevents unauthenticated apps or web
        // pages from driving call or chat navigation through the exported activity.
        val isWaitingOnAuthOrLock =
            !ServiceLocator.sessionManager.isAuthenticated() ||
            (ServiceLocator.sessionManager.secureStorage.isAppLockRequired() &&
                !ServiceLocator.sessionManager.secureStorage.isAppUnlocked())
        if (isWaitingOnAuthOrLock) {
            pendingPostSyncIntent = intent
            return
        }

        val action = intent.action
        val callType = intent.getStringExtra("call_type") ?: intent.getStringExtra("incoming_call_type")
        val incomingCallId = intent.getStringExtra(OpenChatNotificationManager.EXTRA_CALL_ID)
            ?: intent.getStringExtra("incoming_call_id")

        if (callType == "video" ||
            action?.contains("VIDEO") == true ||
            intent.hasExtra("extra_video_call_id") ||
            com.msi.openchat.service.call.CallSessionGuard.isVideoCall(incomingCallId, callType)
        ) {
            // Strictly ignore video calls in MainActivity - handled exclusively by video activities/receivers
            return
        }

        val incomingCallerId = intent.getStringExtra(OpenChatNotificationManager.EXTRA_CALLER_ID)
            ?: intent.getStringExtra("incoming_caller_id")
        val incomingCallerName = intent.getStringExtra(OpenChatNotificationManager.EXTRA_CALLER_NAME)
            ?: intent.getStringExtra("incoming_caller_name")
            ?: getString(R.string.call_incoming_caller_fallback)

        // Handle decline call action directly from notification
        if (action == OpenChatNotificationManager.ACTION_DECLINE_CALL && !incomingCallId.isNullOrBlank()) {
            OpenChatNotificationManager.cancelIncomingCallNotification(this)
            ServiceLocator.applicationScope.launch {
                val uid = com.msi.openchat.data.remote.firebase.FirebaseManager.auth.currentUser?.uid
                    ?: ServiceLocator.sessionManager.getUserId()
                if (!uid.isNullOrBlank()) {
                    ServiceLocator.callRepository.clearIncomingAudioCall(uid)
                }
                ServiceLocator.callRepository.updateCallStatus(
                    callId = incomingCallId,
                    status = "declined",
                    endReason = getString(R.string.call_declined_from_notif)
                )
            }
            return
        }

        // Handle active or incoming call
        if (!incomingCallId.isNullOrBlank() && !incomingCallerId.isNullOrBlank()) {
            OpenChatNotificationManager.cancelIncomingCallNotification(this)
            val isAnswered = action == OpenChatNotificationManager.ACTION_ACCEPT_CALL ||
                    intent.getBooleanExtra("is_already_answered", false)

            if (isAnswered) {
                if (action == OpenChatNotificationManager.ACTION_ACCEPT_CALL) {
                    com.msi.openchat.service.call.OpenChatCallService.acceptCallService(
                        context = this,
                        callId = incomingCallId,
                        contactId = incomingCallerId,
                        contactName = incomingCallerName
                    )
                } else {
                    val uid = com.msi.openchat.data.remote.firebase.FirebaseManager.auth.currentUser?.uid
                        ?: ServiceLocator.sessionManager.getUserId()
                    if (!uid.isNullOrBlank()) {
                        ServiceLocator.callRepository.clearIncomingAudioCall(uid)
                    }
                }
                val activeIntent = AudioCallActivity.createActiveIntent(
                    context = this,
                    callId = incomingCallId,
                    contactId = incomingCallerId,
                    contactName = incomingCallerName,
                    isIncoming = true
                )
                startActivity(activeIntent)
            } else {
                val incomingIntent = AudioCallActivity.createIncomingIntent(
                    context = this,
                    callId = incomingCallId,
                    callerId = incomingCallerId,
                    callerName = incomingCallerName
                )
                startActivity(incomingIntent)
            }
            return
        }

        // Handle navigation intents (defer until PostLoginSync completes if app is still patching user data)
        val conversationId = intent.getStringExtra(OpenChatNotificationManager.EXTRA_CONVERSATION_ID)
            ?: intent.getStringExtra("navigate_conversation_id")
            ?: intent.getStringExtra("open_chat_conversation_id")
        val navigateFriendRequests = intent.getBooleanExtra(OpenChatNotificationManager.EXTRA_NAVIGATE_FRIEND_REQUESTS, false)
            || intent.getBooleanExtra("navigate_friend_requests", false)
        val data: Uri? = intent.data

        val hasDeferredDestination = !conversationId.isNullOrBlank() || navigateFriendRequests || data != null
        if (hasDeferredDestination) {
            val uid = ServiceLocator.sessionManager.getUserId()
            val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
            val isWaitingForSync = !ServiceLocator.sessionManager.isAuthenticated() ||
                currentFragment is AuthFragment ||
                currentFragment is AppLockFragment ||
                currentFragment is PostLoginSyncFragment ||
                !ServiceLocator.userEnvironmentSyncManager.isEnvironmentReadyFor(uid)
            if (isWaitingForSync) {
                pendingPostSyncIntent = intent
                return
            }
        }

        val contactName = intent.getStringExtra(OpenChatNotificationManager.EXTRA_CONTACT_NAME)
            ?: intent.getStringExtra("contact_name")
            ?: intent.getStringExtra("open_chat_other_user_name")
            ?: getString(R.string.home_conversation_fallback)
        val contactId = intent.getStringExtra(OpenChatNotificationManager.EXTRA_CONTACT_ID)
            ?: intent.getStringExtra("contact_id")
            ?: intent.getStringExtra("open_chat_other_user_id")
            ?: ""

        val autoSendHi = intent.getBooleanExtra(OpenChatNotificationManager.EXTRA_AUTO_SEND_HI, false)
        if (!conversationId.isNullOrBlank()) {
            navigateToChat(
                conversationId = conversationId,
                contactName = contactName,
                contactId = contactId,
                autoSendHi = autoSendHi
            )
            return
        }

        // Handle navigation to Friend Requests screen
        if (navigateFriendRequests) {
            navigateToFriendRequests()
            return
        }

        // Handle Deep Link URLs (openchat://... or https://openchat.app/...)
        if (data != null) {
            handleDeepLink(data)
        }
    }

    private fun handleDeepLink(uri: Uri) {
        val scheme = uri.scheme
        val host = uri.host

        val isCustomScheme = scheme == "openchat"
        val isWebScheme = scheme == "https" && host == "openchat.app"

        if (!isCustomScheme && !isWebScheme) return

        val path = uri.path.orEmpty()
        val isCall = host == "call" || path.contains("call")
        val isChat = host == "chat" || path.contains("chat")

        if (isCall) {
            val callId = uri.getQueryParameter("callId") ?: uri.getQueryParameter("id").orEmpty()
            val contactId = uri.getQueryParameter("contactId") ?: uri.getQueryParameter("callerId").orEmpty()
            val contactName = uri.getQueryParameter("contactName") ?: uri.getQueryParameter("name") ?: getString(R.string.call_service_notification_title)
            val callType = uri.getQueryParameter("type") ?: uri.getQueryParameter("callType") ?: "audio"

            if (contactId.isNotBlank()) {
                if (callType == "video") {
                    navigateToVideoCall(contactId, contactName)
                } else {
                    navigateToCall(
                        contactId = contactId,
                        contactName = contactName,
                        callId = callId,
                        isIncoming = callId.isNotBlank()
                    )
                }
            }
        } else if (isChat) {
            val convId = uri.getQueryParameter("conversationId") ?: uri.getQueryParameter("id").orEmpty()
            val contactName = uri.getQueryParameter("contactName") ?: uri.getQueryParameter("name") ?: getString(R.string.home_conversation_fallback)
            val contactId = uri.getQueryParameter("contactId").orEmpty()

            if (convId.isNotBlank()) {
                navigateToChat(
                    conversationId = convId,
                    contactName = contactName,
                    contactId = contactId
                )
            }
        }
    }
}
