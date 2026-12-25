package com.msi.openchat.feature.videocall

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityVideoCallBinding
import com.google.android.material.color.DynamicColors
import com.google.firebase.FirebaseApp
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.service.AppServiceManager
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeManager
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.Profile
import com.msi.openchat.core.audio.AudioDeviceRepository
import com.msi.openchat.core.audio.AudioRouteListener
import com.msi.openchat.core.audio.AudioRouteState
import com.msi.openchat.core.audio.AudioRouteType
import com.msi.openchat.core.audio.AudioRoutingManager
import com.msi.openchat.feature.calls.ui.AudioOutputBottomSheet
import com.msi.openchat.feature.calls.ui.CallBackgroundFragment
import com.msi.openchat.feature.calls.ui.CallControlBarFragment
import com.msi.openchat.feature.calls.ui.CallHeaderFragment
import com.msi.openchat.feature.calls.ui.CallIncomingActionsFragment
import com.msi.openchat.feature.calls.ui.CallProfileFragment
import com.msi.openchat.service.call.AudioRoute
import com.msi.openchat.service.call.CallMediaType
import com.msi.openchat.service.call.CallPhase
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import com.msi.openchat.service.call.CallUiAnimator
import com.msi.openchat.service.call.CallUiState
import com.msi.openchat.service.call.phase
import com.msi.openchat.service.call.toCallUiState
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Single unified Activity for ALL video call states:
 * OutgoingRinging, IncomingRinging, Connected, and Ended.
 *
 * Composes 6 reusable modular Fragments:
 * - [CallBackgroundFragment]: full-screen blurred peer photo / wallpaper backdrop
 * - [CallHeaderFragment]: back button, peer avatar/name/quality subtitle & live timer pill
 * - [CallProfileFragment]: peer avatar/name/status stage when waiting or remote cam off (no pulse ring)
 * - [LocalVideoPreviewFragment]: full-screen outgoing camera morphing smoothly into floating rounded overlay
 * - [CallControlBarFragment]: outgoing/connected Mute, Camera, Switch Camera, Audio Route & End dock
 * - [CallIncomingActionsFragment]: animated pull-up-to-accept & pull-up-to-decline controls
 */
class VideoCallActivity : AppCompatActivity() {

    private val tag = "OpenChat_VideoCallUI"

    private lateinit var binding: ActivityVideoCallBinding
    private lateinit var backgroundFragment: CallBackgroundFragment
    private lateinit var headerFragment: CallHeaderFragment
    private lateinit var profileFragment: CallProfileFragment
    private lateinit var controlBarFragment: CallControlBarFragment
    private lateinit var incomingActionsFragment: CallIncomingActionsFragment
    private lateinit var localPreviewFragment: LocalVideoPreviewFragment

    private var videoService: VideoCallService? = null
    private var isServiceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? VideoCallService.LocalBinder ?: return
            videoService = binder.getService()
            isServiceBound = true
            if (!isFinishing && hasCameraAndMicPermissions()) {
                attachRenderers()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            videoService = null
            isServiceBound = false
        }
    }

    private var activeCallWakeLock: PowerManager.WakeLock? = null
    private var dismissReceiver: BroadcastReceiver? = null
    private var incomingSessionJob: Job? = null
    private var peerProfileJob: Job? = null

    private var isOutgoing = false
    private var isIncoming = false
    private var autoAccept = false
    private var hasAcceptedIncoming = false
    private var targetPeerId = ""
    private var targetPeerName = ""
    private var targetCallId = ""

    private var hasHandledCallStart = false
    private var isTerminating = false
    private var localRendererAttached = false
    private var remoteRendererAttached = false
    private var lastRenderedPhase: CallPhase? = null
    private var latestResolvedTheme: ResolvedTheme? = null
    private var isRemoteVideoShowing: Boolean = false
    private var isLocalPreviewFullscreen: Boolean = false
    private var isVideoSwapped: Boolean = false
    private var hasCheckedOverlayPermissionThisSession: Boolean = false
    private var activeAudioOutputSheet: AudioOutputBottomSheet? = null
    private var latestControlVisualKey: ControlVisualKey = ControlVisualKey(
        isMuted = false,
        isCameraEnabled = true,
        activeAudioRoute = AudioRoute.SPEAKER,
        activeAudioRouteType = AudioRouteType.SPEAKER,
        isAudioSwitching = false,
        isReconnecting = false
    )

    private var hasRequestedBluetoothPermissionThisCall: Boolean = false
    private var pendingAcceptIncomingAfterPermissions: Boolean = false
    private val liveAudioRouteState = MutableStateFlow<AudioRouteState?>(null)
    private val audioRouteListener = AudioRouteListener { state ->
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                liveAudioRouteState.value = state
            }
        }
    }

    private val _uiState = MutableStateFlow<CallUiState>(
        CallUiState.OutgoingRinging(
            peerId = "",
            peerName = "",
            callType = CallMediaType.VIDEO
        )
    )
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            permissions.containsKey(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            hasRequestedBluetoothPermissionThisCall = true
            val btGranted = permissions[Manifest.permission.BLUETOOTH_CONNECT] == true ||
                AudioDeviceRepository.hasBluetoothConnectPermission(this)
            if (!btGranted) {
                Toast.makeText(this, getString(R.string.call_bt_permission_rationale), Toast.LENGTH_SHORT).show()
            }
        }

        val cameraGranted = permissions[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micGranted = permissions[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        if (cameraGranted && micGranted) {
            val shouldAcceptIncoming = pendingAcceptIncomingAfterPermissions
            pendingAcceptIncomingAfterPermissions = false
            syncAudioRoutingBeforeCall()
            if (shouldAcceptIncoming) {
                performAcceptIncomingCall()
            } else {
                attachRenderers()
                proceedWithCall()
            }
        } else {
            pendingAcceptIncomingAfterPermissions = false
            val camBlocked = !cameraGranted &&
                !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)
            val micBlocked = !micGranted &&
                !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
            if (isIncoming && targetCallId.isNotBlank()) {
                Toast.makeText(
                    this,
                    getString(R.string.call_video_permissions_required_caps),
                    Toast.LENGTH_LONG
                ).show()
                VideoCallManager.initialize(applicationContext)
                VideoCallManager.declineIncomingCall(applicationContext, targetCallId, targetPeerId)
                finish()
            } else if (camBlocked || micBlocked) {
                com.msi.openchat.core.common.PermissionSettingsHelper.showPermissionSettingsDialog(
                    activity = this,
                    message = getString(R.string.perm_camera_mic_rationale),
                    onDismiss = { finish() }
                )
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.call_video_permissions_required_caps),
                    Toast.LENGTH_LONG
                ).show()
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_PEER_ID = "extra_peer_id"
        const val EXTRA_PEER_NAME = "extra_peer_name"
        const val EXTRA_IS_OUTGOING = "extra_is_outgoing"
        const val EXTRA_IS_INCOMING = "extra_is_incoming"
        const val EXTRA_AUTO_ACCEPT = "autoAccept"

        fun createAutoAcceptIntent(
            context: Context,
            callId: String,
            peerUserId: String,
            peerName: String
        ): Intent {
            return Intent(context, VideoCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                putExtra("callId", callId)
                putExtra("peerUserId", peerUserId)
                putExtra(EXTRA_AUTO_ACCEPT, true)
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_PEER_ID, peerUserId)
                putExtra(EXTRA_PEER_NAME, peerName)
                putExtra(EXTRA_IS_INCOMING, true)
            }
        }

        fun createIncomingIntent(
            context: Context,
            callId: String,
            callerId: String,
            callerName: String
        ): Intent {
            return Intent(context, VideoCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                putExtra(EXTRA_IS_INCOMING, true)
                putExtra(EXTRA_CALL_ID, callId)
                putExtra("callId", callId)
                putExtra(EXTRA_PEER_ID, callerId)
                putExtra("peerUserId", callerId)
                putExtra(EXTRA_PEER_NAME, callerName)
            }
        }

        fun startIncoming(context: Context, callId: String, callerId: String, callerName: String) {
            if (CallSessionGuard.isAudioCallId(callId) ||
                CallSessionGuard.isAudioCallActive() ||
                CallSessionCoordinator.isActive()
            ) {
                return
            }
            context.startActivity(createIncomingIntent(context, callId, callerId, callerName))
        }

        fun startOutgoing(context: Context, peerId: String, peerName: String) {
            if (CallSessionGuard.isAudioCallActive() || CallSessionCoordinator.isActive()) {
                Toast.makeText(context, context.getString(R.string.call_video_blocked_by_voice_colon), Toast.LENGTH_SHORT).show()
                return
            }
            if (VideoCallManager.isCallActive()) {
                Toast.makeText(context, context.getString(R.string.call_video_already_active), Toast.LENGTH_SHORT).show()
                return
            }
            val intent = Intent(context, VideoCallActivity::class.java).apply {
                flags = if (context !is android.app.Activity) {
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                } else {
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                putExtra(EXTRA_IS_OUTGOING, true)
                putExtra(EXTRA_PEER_ID, peerId)
                putExtra("peerUserId", peerId)
                putExtra(EXTRA_PEER_NAME, peerName)
            }
            context.startActivity(intent)
        }

        fun createResumeIntent(context: Context): Intent {
            return Intent(context, VideoCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        ServiceLocator.initialize(applicationContext)
        DynamicColors.applyToActivityIfAvailable(this)
        if (ServiceLocator.themeManager.isAmoledMode(this)) {
            theme.applyStyle(R.style.ThemeOverlay_OpenChat_Amoled, true)
        }
        setupWindowAndLockScreen()

        parseIntentExtras(intent)
        if (CallSessionGuard.isAudioCallId(targetCallId) ||
            CallSessionGuard.isAudioCallActive() ||
            CallSessionCoordinator.isActive()
        ) {
            Toast.makeText(this, getString(R.string.call_video_blocked_by_voice), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding = ActivityVideoCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupFragments()
        ensureKeepScreenOn()
        acquireCallWakeLock()

        VideoCallManager.initialize(applicationContext)
        VideoCallManager.resumeActivityClassName = VideoCallActivity::class.java.name

        setupEdgeToEdge()
        setupBackNavigation()
        registerDismissReceiver()
        bindVideoService()

        emitInitialState()
        if (_uiState.value is CallUiState.OutgoingRinging) {
            binding.fragmentCallProfile.visibility = View.GONE
        }
        observeVideoManagerState()
        observeReactiveUi()
        checkPermissionsAndStart()
    }

    private fun setupFragments() {
        val fm = supportFragmentManager
        backgroundFragment = (fm.findFragmentById(R.id.fragment_call_background) as? CallBackgroundFragment)
            ?: CallBackgroundFragment()
        headerFragment = (fm.findFragmentById(R.id.fragment_call_header) as? CallHeaderFragment)
            ?: CallHeaderFragment()
        profileFragment = (fm.findFragmentById(R.id.fragment_call_profile) as? CallProfileFragment)
            ?: CallProfileFragment()
        controlBarFragment = (fm.findFragmentById(R.id.fragment_call_control_bar) as? CallControlBarFragment)
            ?: CallControlBarFragment()
        incomingActionsFragment = (fm.findFragmentById(R.id.fragment_call_incoming_actions) as? CallIncomingActionsFragment)
            ?: CallIncomingActionsFragment()
        localPreviewFragment = (fm.findFragmentById(R.id.fragment_local_video_preview) as? LocalVideoPreviewFragment)
            ?: LocalVideoPreviewFragment()

        if (fm.findFragmentById(R.id.fragment_call_background) == null) {
            fm.beginTransaction()
                .replace(R.id.fragment_call_background, backgroundFragment)
                .replace(R.id.fragment_local_video_preview, localPreviewFragment)
                .replace(R.id.fragment_call_profile, profileFragment)
                .replace(R.id.fragment_call_header, headerFragment)
                .replace(R.id.fragment_call_control_bar, controlBarFragment)
                .replace(R.id.fragment_call_incoming_actions, incomingActionsFragment)
                .commitNow()
        }

        backgroundFragment.setBackdropPolarityListener {
            applyDynamicVideoTheme()
        }
        headerFragment.configure(isVideo = true) {
            onBackPressedDispatcher.onBackPressed()
        }
        profileFragment.configure(isVideoCall = true)
        controlBarFragment.configure(
            isVideo = true,
            callback = object : CallControlBarFragment.Listener {
                override fun onMuteClicked() {
                    videoService?.toggleMute() ?: VideoCallManager.toggleMute()
                }

                override fun onAudioRouteClicked() {
                    showAudioOutputSelector()
                }

                override fun onCameraToggleClicked() {
                    videoService?.toggleCamera() ?: VideoCallManager.toggleCamera()
                }

                override fun onSwitchCameraClicked() {
                    videoService?.switchCamera() ?: VideoCallManager.switchCamera()
                }

                override fun onEndCallClicked() {
                    val reason = if (_uiState.value is CallUiState.OutgoingRinging) {
                        getString(R.string.call_cancelled_by_caller)
                    } else {
                        getString(R.string.call_ended_by_user)
                    }
                    endOrCancelCall(reason)
                }
            }
        )
        incomingActionsFragment.configure(
            isVideo = true,
            onAcceptAction = { acceptIncomingCall() },
            onDeclineAction = { declineIncomingCall() }
        )
        localPreviewFragment.setOnRendererReadyListener { renderer ->
            renderer.keepScreenOn = true
            if (hasCameraAndMicPermissions()) {
                attachRenderers()
            }
        }
        localPreviewFragment.setOnPreviewTapListener {
            toggleVideoViewSwap()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val previousCallId = targetCallId
        parseIntentExtras(intent)
        if (autoAccept ||
            (isOutgoing && !VideoCallManager.isCallActive()) ||
            (targetCallId.isNotBlank() && targetCallId != previousCallId)
        ) {
            hasHandledCallStart = false
            hasRequestedBluetoothPermissionThisCall = false
            pendingAcceptIncomingAfterPermissions = false
            isTerminating = false
            lastRenderedPhase = null
            emitInitialState()
            checkPermissionsAndStart()
        } else {
            syncFromVideoManager(VideoCallManager.uiState.value)
        }
    }

    private fun parseIntentExtras(sourceIntent: Intent?) {
        val currentState = VideoCallManager.uiState.value
        isOutgoing = sourceIntent?.getBooleanExtra(EXTRA_IS_OUTGOING, false) ?: false
        isIncoming = sourceIntent?.getBooleanExtra(EXTRA_IS_INCOMING, false) ?: false
        autoAccept = sourceIntent?.getBooleanExtra(EXTRA_AUTO_ACCEPT, false)
            ?: sourceIntent?.getBooleanExtra("auto_accept", false)
            ?: false
        targetCallId = sourceIntent?.getStringExtra("callId")?.ifBlank { null }
            ?: sourceIntent?.getStringExtra(EXTRA_CALL_ID)?.ifBlank { null }
            ?: currentState.callId
        targetPeerId = sourceIntent?.getStringExtra("peerUserId")?.ifBlank { null }
            ?: sourceIntent?.getStringExtra(EXTRA_PEER_ID)?.ifBlank { null }
            ?: currentState.peerId
        targetPeerName = sourceIntent?.getStringExtra(EXTRA_PEER_NAME)?.takeIf { it.isNotBlank() }
            ?: currentState.peerName.ifBlank { getString(R.string.home_openchat_contact) }

        if (autoAccept) {
            isIncoming = true
            hasAcceptedIncoming = true
        } else if (!isIncoming && !isOutgoing) {
            when (currentState.status) {
                is VideoCallStatus.IncomingRinging -> isIncoming = true
                is VideoCallStatus.OutgoingCalling -> isOutgoing = true
                is VideoCallStatus.Connecting,
                is VideoCallStatus.Connected,
                is VideoCallStatus.Reconnecting -> {
                    hasAcceptedIncoming = true
                }
                else -> Unit
            }
        }
    }

    private fun emitInitialState() {
        val current = VideoCallManager.uiState.value
        val matchesCall = when {
            current.status is VideoCallStatus.Idle -> false
            isOutgoing && targetCallId.isBlank() ->
                current.status is VideoCallStatus.OutgoingCalling &&
                    (targetPeerId.isBlank() || current.peerId == targetPeerId)
            targetCallId.isNotBlank() && current.callId.isNotBlank() -> current.callId == targetCallId
            targetCallId.isNotBlank() && current.callId.isBlank() -> false
            else -> true
        }
        if (matchesCall) {
            syncFromVideoManager(current)
            return
        }
        _uiState.value = when {
            isIncoming && !hasAcceptedIncoming -> CallUiState.IncomingRinging(
                callId = targetCallId,
                peerId = targetPeerId,
                peerName = targetPeerName,
                callType = CallMediaType.VIDEO,
                statusText = getString(R.string.call_video_incoming_ellipsis)
            )
            isIncoming && hasAcceptedIncoming -> CallUiState.Connected(
                callId = targetCallId,
                peerId = targetPeerId,
                peerName = targetPeerName,
                callType = CallMediaType.VIDEO,
                statusText = getString(R.string.call_video_connecting),
                isConnecting = true,
                isSpeakerOn = true
            )
            else -> CallUiState.OutgoingRinging(
                callId = targetCallId,
                peerId = targetPeerId,
                peerName = targetPeerName,
                callType = CallMediaType.VIDEO,
                statusText = getString(R.string.call_video_calling_ellipsis)
            )
        }
    }

    private fun setupWindowAndLockScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) {
                km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {})
            }
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        ensureKeepScreenOn()
    }

    private fun ensureKeepScreenOn() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::binding.isInitialized) {
            binding.rootVideoCall.keepScreenOn = true
            binding.remoteVideoView.keepScreenOn = true
            localPreviewFragment.getLocalVideoView()?.keepScreenOn = true
        }
    }

    private fun setupEdgeToEdge() {
        val topBase = binding.fragmentCallHeader.paddingTop
        val bottomLp = binding.layoutBottomControls.layoutParams as? ViewGroup.MarginLayoutParams
        val baseBottomMargin = bottomLp?.bottomMargin ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootVideoCall) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.fragmentCallHeader.updatePadding(top = systemBars.top + topBase)
            (binding.layoutBottomControls.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.bottomMargin = baseBottomMargin + systemBars.bottom
                binding.layoutBottomControls.layoutParams = lp
            }
            insets
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isCallPipEligible()) {
                    if (!isFinishing && !isInPictureInPictureMode) {
                        promptOverlayPermissionIfNeeded {
                            if (!isFinishing && !isInPictureInPictureMode && !enterPipMode()) {
                                finish()
                            }
                        }
                        return
                    }
                    finish()
                    return
                }
                if (_uiState.value is CallUiState.IncomingRinging) {
                    moveTaskToBack(true)
                    return
                }
                endOrCancelCall(getString(R.string.call_cancelled_by_caller))
            }
        })
    }

    internal fun isCallPipEligible(): Boolean {
        val status = VideoCallManager.uiState.value.status
        return status is VideoCallStatus.Connected ||
            status is VideoCallStatus.Connecting ||
            status is VideoCallStatus.Reconnecting ||
            _uiState.value is CallUiState.Connected
    }

    private fun bindVideoService() {
        if (isServiceBound) return
        try {
            bindService(VideoCallService.bindIntent(this), serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.w(tag, "Unable to bind VideoCallService: ${e.message}")
        }
    }

    private fun acquireCallWakeLock() {
        try {
            if (activeCallWakeLock?.isHeld == true) return
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            activeCallWakeLock = (activeCallWakeLock ?: powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "OpenChat:VideoCallWakeLock"
            )).apply {
                setReferenceCounted(false)
                if (!isHeld) {
                    acquire(60 * 60 * 1000L)
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "Video call WakeLock error: ${e.message}")
        }
    }

    private fun releaseCallWakeLock() {
        try {
            if (activeCallWakeLock?.isHeld == true) {
                activeCallWakeLock?.release()
            }
        } catch (_: Exception) {}
        activeCallWakeLock = null
    }

    private fun registerDismissReceiver() {
        dismissReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != VideoCallActionReceiver.ACTION_DISMISS_INCOMING_VIDEO_UI) return
                val dismissId = intent.getStringExtra(VideoCallActionReceiver.EXTRA_CALL_ID).orEmpty()
                if (dismissId.isNotBlank() && targetCallId.isNotBlank() && dismissId != targetCallId) return
                if (!hasAcceptedIncoming && !isFinishing) {
                    AppServiceManager.stopCallRinging(this@VideoCallActivity)
                    finish()
                }
            }
        }
        val filter = IntentFilter(VideoCallActionReceiver.ACTION_DISMISS_INCOMING_VIDEO_UI)
        ContextCompat.registerReceiver(this, dismissReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun hasCameraAndMicPermissions(): Boolean {
        val hasCamera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        return hasCamera && hasMic
    }

    private fun getMissingCallPermissions(): Array<String> {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !hasRequestedBluetoothPermissionThisCall &&
            !AudioDeviceRepository.hasBluetoothConnectPermission(this)
        ) {
            missing.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        return missing.toTypedArray()
    }

    private fun syncAudioRoutingBeforeCall() {
        val routingManager = AudioRoutingManager.getInstance(applicationContext)
        routingManager.syncDevicesBeforeCall(true)
        liveAudioRouteState.value = routingManager.state
    }

    private fun attachRenderers() {
        if (!hasCameraAndMicPermissions()) return
        val inPip = isInPictureInPictureMode
        val localView = localPreviewFragment.getLocalVideoView()
        val swapActive = isVideoSwapped && !inPip && localView != null && binding.fragmentLocalVideoPreview.visibility == View.VISIBLE

        if (swapActive && localView != null) {
            if (!localRendererAttached) {
                videoService?.attachLocalRenderer(binding.remoteVideoView)
                    ?: VideoCallManager.attachLocalRenderer(binding.remoteVideoView)
                localRendererAttached = true
            }
            if (!remoteRendererAttached) {
                videoService?.attachRemoteRenderer(localView)
                    ?: VideoCallManager.attachRemoteRenderer(localView)
                localView.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                remoteRendererAttached = true
            }
            return
        }

        if (!inPip && !localRendererAttached && localView != null && binding.fragmentLocalVideoPreview.visibility == View.VISIBLE) {
            videoService?.attachLocalRenderer(localView)
                ?: VideoCallManager.attachLocalRenderer(localView)
            localRendererAttached = true
        }
        if (!remoteRendererAttached) {
            videoService?.attachRemoteRenderer(binding.remoteVideoView)
                ?: VideoCallManager.attachRemoteRenderer(binding.remoteVideoView)
            remoteRendererAttached = true
        }
    }

    internal fun toggleVideoViewSwap() {
        if (isInPictureInPictureMode || isLocalPreviewFullscreen || !isRemoteVideoShowing) return
        if (!hasCameraAndMicPermissions()) return
        isVideoSwapped = !isVideoSwapped
        localPreviewFragment.setCameraEnabled(if (isVideoSwapped) true else latestControlVisualKey.isCameraEnabled)
        try {
            videoService?.detachRenderers() ?: VideoCallManager.detachRenderers()
        } catch (_: Throwable) {}
        localRendererAttached = false
        remoteRendererAttached = false
        binding.remoteVideoView.visibility = View.VISIBLE
        attachRenderers()
    }

    private fun promptOverlayPermissionIfNeeded(onContinue: () -> Unit) {
        if (isFinishing || isDestroyed) return
        if (hasCheckedOverlayPermissionThisSession || VideoCallPipHelper.canDrawOverlays(this)) {
            onContinue()
            return
        }
        val prefs = getSharedPreferences("openchat_call_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("overlay_perm_prompted", false)) {
            hasCheckedOverlayPermissionThisSession = true
            onContinue()
            return
        }
        hasCheckedOverlayPermissionThisSession = true
        prefs.edit().putBoolean("overlay_perm_prompted", true).apply()
        val dlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.call_overlay_perm_title)
            .setMessage(R.string.call_overlay_perm_message)
            .setPositiveButton(R.string.call_overlay_perm_allow) { _, _ ->
                VideoCallPipHelper.openOverlayPermissionSettings(this)
            }
            .setNegativeButton(R.string.common_cancel) { _, _ ->
                onContinue()
            }
            .setOnCancelListener {
                onContinue()
            }
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(this, dlg)
    }

    private fun detachLocalRendererOnly() {
        try {
            videoService?.detachLocalRenderer() ?: VideoCallManager.detachLocalRenderer()
        } catch (_: Throwable) {}
        if (isVideoSwapped) {
            remoteRendererAttached = false
        } else {
            localRendererAttached = false
        }
    }

    private fun detachAllRenderersOnly() {
        try {
            videoService?.detachRenderers() ?: VideoCallManager.detachRenderers()
        } catch (_: Throwable) {}
        localRendererAttached = false
        remoteRendererAttached = false
    }

    private fun releaseRenderers() {
        detachAllRenderersOnly()
        val localView = localPreviewFragment.getLocalVideoView()
        VideoCallManager.releaseRenderer(localView)
        VideoCallManager.releaseRenderer(binding.remoteVideoView)
    }

    private fun endOrCancelCall(reason: String) {
        if (isTerminating) return
        isTerminating = true
        incomingSessionJob?.cancel()
        AppServiceManager.stopCallRinging(this)
        releaseCallWakeLock()
        releaseRenderers()
        videoService?.endCall(reason) ?: VideoCallManager.endCall(reason)
        finish()
    }

    private fun checkPermissionsAndStart() {
        if (isIncoming && !autoAccept && !hasAcceptedIncoming) {
            proceedWithCall()
            return
        }
        val missing = getMissingCallPermissions()
        if (missing.isEmpty()) {
            syncAudioRoutingBeforeCall()
            proceedWithCall()
        } else {
            permissionLauncher.launch(missing)
        }
    }

    private fun proceedWithCall() {
        if (hasHandledCallStart) return
        hasHandledCallStart = true

        if (hasCameraAndMicPermissions()) {
            attachRenderers()
        }

        when {
            autoAccept && targetCallId.isNotBlank() -> acceptIncomingCall()
            isOutgoing && targetPeerId.isNotBlank() -> {
                acquireCallWakeLock()
                VideoCallService.startService(this, targetPeerName)
                videoService?.startOutgoingCall(targetPeerId, targetPeerName)
                    ?: VideoCallManager.startOutgoingCall(applicationContext, targetPeerId, targetPeerName)
            }
            isIncoming && targetCallId.isNotBlank() -> {
                acquireCallWakeLock()
                AppServiceManager.startCallRinging(
                    this,
                    targetCallId,
                    com.msi.openchat.core.common.Constants.CHANNEL_INCOMING_VIDEO_CALLS
                )
                observeIncomingSessionBeforeAccept()
            }
        }
    }

    private fun observeIncomingSessionBeforeAccept() {
        val cid = targetCallId
        if (cid.isBlank()) return
        incomingSessionJob?.cancel()
        incomingSessionJob = lifecycleScope.launch {
            val signaling = VideoCallSignaling(ServiceLocator.sessionManager)
            signaling.listenCallSession(cid).collectLatest { session ->
                if (hasAcceptedIncoming || isTerminating) return@collectLatest
                if (session == null || session.status in listOf("ended", "declined", "missed", "failed", "busy", "cancelled", "canceled")) {
                    _uiState.value = CallUiState.Ended(
                        callId = cid,
                        peerId = targetPeerId,
                        peerName = targetPeerName,
                        callType = CallMediaType.VIDEO,
                        reason = session?.endReason ?: getString(R.string.call_ended_sentence)
                    )
                }
            }
        }
    }

    private fun acceptIncomingCall() {
        if (targetCallId.isBlank() || isTerminating) return
        val missing = getMissingCallPermissions()
        if (missing.isNotEmpty()) {
            pendingAcceptIncomingAfterPermissions = true
            hasHandledCallStart = false
            AppServiceManager.stopCallRinging(this)
            OpenChatNotificationManager.cancelIncomingVideoCallNotification(this)
            permissionLauncher.launch(missing)
            return
        }
        syncAudioRoutingBeforeCall()
        performAcceptIncomingCall()
    }

    private fun performAcceptIncomingCall() {
        if (targetCallId.isBlank() || isTerminating) return
        hasAcceptedIncoming = true
        acquireCallWakeLock()
        incomingSessionJob?.cancel()
        AppServiceManager.stopCallRinging(this)
        OpenChatNotificationManager.cancelIncomingVideoCallNotification(this)

        val routeState = liveAudioRouteState.value ?: AudioRoutingManager.getInstance(applicationContext).state
        _uiState.value = CallUiState.Connected(
            callId = targetCallId,
            peerId = targetPeerId,
            peerName = targetPeerName,
            callType = CallMediaType.VIDEO,
            statusText = getString(R.string.call_video_connecting),
            isConnecting = true,
            activeAudioRoute = routeState.activeRoute.toLegacyAudioRoute(),
            activeAudioRouteType = routeState.activeRoute,
            activeAudioDeviceName = routeState.getActiveDeviceName(),
            isSpeakerOn = routeState.activeRoute == AudioRouteType.SPEAKER,
            isAudioSwitching = routeState.isSwitching
        )

        VideoCallService.startAndAcceptCall(
            context = this,
            callId = targetCallId,
            peerUserId = targetPeerId,
            peerName = targetPeerName,
            targetActivityClass = VideoCallActivity::class.java.name
        )
        attachRenderers()
    }

    private fun declineIncomingCall() {
        if (isTerminating) return
        isTerminating = true
        incomingSessionJob?.cancel()
        AppServiceManager.stopCallRinging(this)
        OpenChatNotificationManager.cancelIncomingVideoCallNotification(this)
        releaseCallWakeLock()
        if (targetCallId.isNotBlank()) {
            VideoCallManager.declineIncomingCall(applicationContext, targetCallId, targetPeerId)
        }
        finish()
    }

    private fun observeVideoManagerState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                VideoCallManager.uiState.collect { mgrState ->
                    syncFromVideoManager(mgrState)
                }
            }
        }
    }

    private fun syncFromVideoManager(mgrState: VideoCallUiState) {
        if (isOutgoing && targetCallId.isBlank()) {
            val matchesPeer = targetPeerId.isBlank() || mgrState.peerId == targetPeerId
            if (mgrState.status is VideoCallStatus.OutgoingCalling && matchesPeer) {
                if (mgrState.callId.isNotBlank()) {
                    targetCallId = mgrState.callId
                }
            } else if (!matchesPeer ||
                mgrState.status is VideoCallStatus.Connecting ||
                mgrState.status is VideoCallStatus.Connected ||
                mgrState.status is VideoCallStatus.Reconnecting ||
                mgrState.status is VideoCallStatus.IncomingRinging ||
                mgrState.status is VideoCallStatus.Idle
            ) {
                return
            }
        }
        if (targetCallId.isNotBlank() && mgrState.callId.isNotBlank() && mgrState.callId != targetCallId) {
            return
        }
        if (mgrState.status is VideoCallStatus.Ended &&
            targetCallId.isNotBlank() && mgrState.callId.isBlank() &&
            targetPeerId.isNotBlank() && mgrState.peerId != targetPeerId
        ) {
            return
        }
        if (mgrState.status is VideoCallStatus.Idle && _uiState.value !is CallUiState.Ended) {
            if (isIncoming && !hasAcceptedIncoming) return
            if (isOutgoing && mgrState.callId.isBlank()) return
        }
        if (isIncoming && !hasAcceptedIncoming && mgrState.callId.isBlank() && mgrState.status !is VideoCallStatus.IncomingRinging) {
            return
        }
        _uiState.value = mgrState.toCallUiState(
            fallbackCallId = targetCallId,
            fallbackPeerId = targetPeerId,
            fallbackPeerName = targetPeerName,
            isIncomingMode = isIncoming,
            hasAcceptedIncoming = hasAcceptedIncoming,
            defaultDialingLabel = getString(R.string.call_video_calling_ellipsis),
            defaultIncomingLabel = getString(R.string.call_video_incoming_ellipsis),
            defaultConnectingLabel = getString(R.string.call_video_connecting),
            defaultEndedLabel = getString(R.string.call_ended_sentence)
        )
    }

    private fun observeReactiveUi() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        latestResolvedTheme = resolved
                        applyDynamicVideoTheme()
                    }
                }

                launch {
                    uiState
                        .map { it.phase() }
                        .distinctUntilChanged()
                        .collect { newPhase ->
                            renderPhaseTransition(newPhase)
                        }
                }

                launch {
                    uiState
                        .map { it.peerId to it.peerName }
                        .distinctUntilChanged()
                        .collect { (peerId, name) ->
                            val resolved = name.ifBlank { getString(R.string.home_openchat_contact) }
                            headerFragment.setPeerIdentity(resolved, null)
                            profileFragment.setPeerProfile(resolved, null)
                            loadAndObservePeerProfile(peerId, resolved)
                        }
                }

                launch {
                    uiState
                        .map { state ->
                            val timerLabel = when (state) {
                                is CallUiState.OutgoingRinging -> state.statusText.ifBlank { getString(R.string.call_calling_ellipsis) }
                                is CallUiState.IncomingRinging -> state.statusText.ifBlank { getString(R.string.call_ringing_ellipsis) }
                                is CallUiState.Connected -> state.statusText.ifBlank { getString(R.string.common_connecting) }
                                is CallUiState.Ended -> state.reason.ifBlank { getString(R.string.call_ended_sentence) }
                            }
                            val stageLabel = when (state) {
                                is CallUiState.OutgoingRinging -> state.statusText.ifBlank { getString(R.string.call_video_calling_ellipsis) }
                                is CallUiState.IncomingRinging -> state.statusText.ifBlank { getString(R.string.call_video_incoming_ellipsis) }
                                is CallUiState.Connected -> if (state.isConnecting) {
                                    getString(R.string.call_video_connecting)
                                } else {
                                    getString(R.string.call_video_waiting_remote)
                                }
                                is CallUiState.Ended -> state.reason
                            }
                            val indicatorState = when {
                                state is CallUiState.Connected && state.isReconnecting -> 2
                                state is CallUiState.Connected && !state.isConnecting -> 1
                                else -> 0
                            }
                            val showDot = state is CallUiState.Connected && !state.isConnecting
                            Quad(timerLabel, stageLabel, indicatorState, showDot)
                        }
                        .distinctUntilChanged()
                        .collect { (timerLabel, stageLabel, indicatorState, showDot) ->
                            headerFragment.setTimerAndIndicator(timerLabel, indicatorState)
                            profileFragment.setStatus(stageLabel, showDot)
                        }
                }

                launch {
                    uiState
                        .map { state -> state is CallUiState.Connected && state.hasRemoteVideo }
                        .distinctUntilChanged()
                        .collect { hasRemoteVideo ->
                            isRemoteVideoShowing = hasRemoteVideo
                            binding.remoteVideoView.visibility =
                                if (hasRemoteVideo) View.VISIBLE else View.INVISIBLE
                            val showProfileStage = !hasRemoteVideo &&
                                lastRenderedPhase != CallPhase.OUTGOING_RINGING &&
                                lastRenderedPhase != CallPhase.ENDED &&
                                _uiState.value !is CallUiState.OutgoingRinging &&
                                _uiState.value !is CallUiState.Ended
                            CallUiAnimator.fadeVisibility(
                                view = binding.fragmentCallProfile,
                                visible = showProfileStage,
                                animate = lastRenderedPhase != null && showProfileStage
                            )
                            applyDynamicVideoTheme()
                        }
                }

                launch {
                    combine(uiState, liveAudioRouteState) { state, routeState ->
                        when (state) {
                            is CallUiState.Connected -> {
                                val resolvedRouteType = routeState?.activeRoute ?: state.activeAudioRouteType
                                val resolvedRoute = routeState?.activeRoute?.toLegacyAudioRoute() ?: state.activeAudioRoute
                                ControlVisualKey(
                                    isMuted = state.isMuted,
                                    isCameraEnabled = state.isCameraEnabled,
                                    activeAudioRoute = resolvedRoute,
                                    activeAudioRouteType = resolvedRouteType,
                                    deviceName = routeState?.getActiveDeviceName() ?: state.activeAudioDeviceName,
                                    isAudioSwitching = state.isAudioSwitching || (routeState?.isSwitching == true),
                                    isReconnecting = state.isReconnecting
                                )
                            }
                            is CallUiState.OutgoingRinging -> {
                                val resolvedRouteType = routeState?.activeRoute ?: state.activeAudioRouteType
                                val resolvedRoute = routeState?.activeRoute?.toLegacyAudioRoute() ?: state.activeAudioRoute
                                ControlVisualKey(
                                    isMuted = false,
                                    isCameraEnabled = state.isCameraEnabled,
                                    activeAudioRoute = resolvedRoute,
                                    activeAudioRouteType = resolvedRouteType,
                                    deviceName = routeState?.getActiveDeviceName() ?: state.activeAudioDeviceName,
                                    isAudioSwitching = state.isAudioSwitching || (routeState?.isSwitching == true),
                                    isReconnecting = false
                                )
                            }
                            else -> {
                                val resolvedRouteType = routeState?.activeRoute ?: AudioRouteType.SPEAKER
                                ControlVisualKey(
                                    isMuted = false,
                                    isCameraEnabled = true,
                                    activeAudioRoute = resolvedRouteType.toLegacyAudioRoute(),
                                    activeAudioRouteType = resolvedRouteType,
                                    deviceName = routeState?.getActiveDeviceName(),
                                    isAudioSwitching = routeState?.isSwitching == true,
                                    isReconnecting = false
                                )
                            }
                        }
                    }
                        .distinctUntilChanged()
                        .collect { key ->
                            latestControlVisualKey = key
                            localPreviewFragment.setCameraEnabled(if (isVideoSwapped) true else key.isCameraEnabled)
                            controlBarFragment.renderStates(
                                muted = key.isMuted,
                                cameraEnabled = key.isCameraEnabled,
                                activeRoute = key.activeAudioRoute,
                                deviceName = key.deviceName,
                                activeRouteType = key.activeAudioRouteType,
                                isSwitching = key.isAudioSwitching
                            )

                            val inPip = isInPictureInPictureMode
                            binding.textReconnectingBanner.visibility =
                                if (!inPip && key.isReconnecting) View.VISIBLE else View.GONE

                            if (inPip || isCallPipEligible()) {
                                VideoCallPipHelper.updateParamsForCallState(
                                    this@VideoCallActivity,
                                    binding.remoteVideoView,
                                    key.isMuted,
                                    autoEnterEnabled = isCallPipEligible()
                                )
                            }
                        }
                }

                launch {
                    uiState
                        .map { state ->
                            if (state is CallUiState.Connected && !state.isConnecting) {
                                when {
                                    state.isReconnecting -> getString(R.string.common_reconnecting_ellipsis)
                                    state.qualityLabel.isNotBlank() -> state.qualityLabel
                                    else -> ""
                                }
                            } else {
                                ""
                            }
                        }
                        .distinctUntilChanged()
                        .collect { subtitle ->
                            if (subtitle.isNotBlank()) {
                                headerFragment.setSubtitle(subtitle)
                            }
                        }
                }
            }
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun applyDynamicVideoTheme() {
        val resolved = latestResolvedTheme ?: return
        backgroundFragment.applyTheme(resolved)

        val liveBackdrop = isRemoteVideoShowing ||
            isLocalPreviewFullscreen ||
            backgroundFragment.isUsingBlurredPhotoOrWallpaper()
        val overlayDark = resolved.isDark || liveBackdrop

        window.decorView.setBackgroundColor(resolved.global.background)
        binding.rootVideoCall.setBackgroundColor(resolved.global.background)

        val insetsController = WindowCompat.getInsetsController(window, binding.rootVideoCall)
        insetsController.isAppearanceLightStatusBars = !overlayDark
        insetsController.isAppearanceLightNavigationBars = !overlayDark

        val showTopScrim = isRemoteVideoShowing || isLocalPreviewFullscreen
        binding.viewBottomVideoScrim.visibility =
            if (!isInPictureInPictureMode && showTopScrim) View.VISIBLE else View.GONE
        headerFragment.applyTheme(resolved, overlayDark = overlayDark, showTopScrim = showTopScrim)
        profileFragment.applyTheme(resolved, useLightForegrounds = overlayDark)
        controlBarFragment.applyTheme(resolved, darkSurface = overlayDark)
        incomingActionsFragment.applyTheme(resolved, useLightForegrounds = overlayDark)
    }

    private data class ControlVisualKey(
        val isMuted: Boolean,
        val isCameraEnabled: Boolean,
        val activeAudioRoute: AudioRoute,
        val activeAudioRouteType: AudioRouteType,
        val deviceName: String? = null,
        val isAudioSwitching: Boolean,
        val isReconnecting: Boolean
    )

    private fun showAudioOutputSelector() {
        presentAudioOutputSheet()
    }

    private fun presentAudioOutputSheet() {
        if (isFinishing || isDestroyed) return
        activeAudioOutputSheet?.dismiss()
        val liveBackdrop = isRemoteVideoShowing ||
            isLocalPreviewFullscreen ||
            backgroundFragment.isUsingBlurredPhotoOrWallpaper()
        val darkSheet = (latestResolvedTheme?.isDark == true) || liveBackdrop
        val sheet = AudioOutputBottomSheet(
            this,
            latestResolvedTheme,
            darkSheet
        ) { device ->
            videoService?.selectAudioDevice(device) ?: VideoCallManager.selectAudioDevice(device)
        }
        sheet.setOnDismissListener {
            if (activeAudioOutputSheet === sheet) activeAudioOutputSheet = null
        }
        activeAudioOutputSheet = sheet
        sheet.show()
    }

    private fun renderPhaseTransition(newPhase: CallPhase) {
        val prevPhase = lastRenderedPhase
        val animate = prevPhase != null && prevPhase != newPhase
        lastRenderedPhase = newPhase
        val inPip = isInPictureInPictureMode

        when (newPhase) {
            CallPhase.OUTGOING_RINGING -> {
                incomingActionsFragment.setRowVisible(false)
                binding.fragmentCallIncomingActions.visibility = View.GONE
                binding.fragmentCallProfile.visibility = View.GONE
                if (!inPip) {
                    controlBarFragment.setRowVisible(true)
                    binding.fragmentCallControlBar.visibility = View.VISIBLE
                    val canShowLocal = hasCameraAndMicPermissions()
                    binding.fragmentLocalVideoPreview.visibility = if (canShowLocal) View.VISIBLE else View.GONE
                    isLocalPreviewFullscreen = canShowLocal
                    if (canShowLocal) {
                        localPreviewFragment.applyLayoutMode(
                            container = binding.fragmentLocalVideoPreview,
                            parent = binding.rootVideoCall,
                            fullscreen = true,
                            animate = false
                        )
                    }
                }
                controlBarFragment.setControlsEnabled(enabled = false, animate = false)
                applyDynamicVideoTheme()
            }

            CallPhase.INCOMING_RINGING -> {
                controlBarFragment.setRowVisible(false)
                binding.fragmentCallControlBar.visibility = View.GONE
                binding.fragmentCallProfile.visibility = View.VISIBLE
                isLocalPreviewFullscreen = false
                if (!inPip) {
                    incomingActionsFragment.setRowVisible(true)
                    binding.fragmentCallIncomingActions.visibility = View.VISIBLE
                    binding.fragmentLocalVideoPreview.visibility = View.GONE
                }
                applyDynamicVideoTheme()
            }

            CallPhase.CONNECTED -> {
                AppServiceManager.stopCallRinging(this)
                val morphFromFullscreen = isLocalPreviewFullscreen && prevPhase == CallPhase.OUTGOING_RINGING
                isLocalPreviewFullscreen = false

                if (!inPip) {
                    binding.fragmentCallProfile.visibility =
                        if (isRemoteVideoShowing) View.GONE else View.VISIBLE
                    binding.fragmentLocalVideoPreview.visibility = View.VISIBLE
                    localPreviewFragment.applyLayoutMode(
                        container = binding.fragmentLocalVideoPreview,
                        parent = binding.rootVideoCall,
                        fullscreen = false,
                        animate = morphFromFullscreen
                    )
                    if (hasCameraAndMicPermissions()) {
                        attachRenderers()
                    }
                }

                if (animate && prevPhase == CallPhase.INCOMING_RINGING) {
                    controlBarFragment.resetGroupAlphas()
                    controlBarFragment.setRowVisible(true)
                    incomingActionsFragment.setRowVisible(false)
                    CallUiAnimator.crossFadeIncomingToActive(
                        incomingRow = binding.fragmentCallIncomingActions,
                        activeRow = binding.fragmentCallControlBar,
                        activeButtonsToEnable = controlBarFragment.getActiveButtons()
                    )
                } else {
                    incomingActionsFragment.setRowVisible(false)
                    binding.fragmentCallIncomingActions.visibility = View.GONE
                    if (!inPip) {
                        controlBarFragment.setRowVisible(true)
                        binding.fragmentCallControlBar.visibility = View.VISIBLE
                    }
                    controlBarFragment.setControlsEnabled(enabled = true, animate = animate)
                }
                applyDynamicVideoTheme()
            }

            CallPhase.ENDED -> {
                activeAudioOutputSheet?.dismiss()
                activeAudioOutputSheet = null
                incomingSessionJob?.cancel()
                AppServiceManager.stopCallRinging(this)
                incomingActionsFragment.setRowVisible(false)
                releaseRenderers()
                val reason = (_uiState.value as? CallUiState.Ended)?.reason.orEmpty()
                if (reason.isNotBlank() && !isTerminating) {
                    Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
                }
                if (!isFinishing) {
                    finish()
                }
            }
        }
    }

    private fun enterPipMode(): Boolean {
        val isMuted = VideoCallManager.uiState.value.isMicMuted
        return VideoCallPipHelper.enterPip(this, binding.remoteVideoView, isMuted)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isInPictureInPictureMode && binding.fragmentLocalVideoPreview.visibility == View.VISIBLE) {
            localPreviewFragment.applyLayoutMode(
                container = binding.fragmentLocalVideoPreview,
                parent = binding.rootVideoCall,
                fullscreen = isLocalPreviewFullscreen,
                animate = false
            )
        }
        if (isInPictureInPictureMode || isCallPipEligible()) {
            VideoCallPipHelper.updateParamsForCallState(
                this,
                binding.remoteVideoView,
                latestControlVisualKey.isMuted,
                autoEnterEnabled = isCallPipEligible()
            )
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isFinishing &&
            !isInPictureInPictureMode &&
            isCallPipEligible()
        ) {
            enterPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            if (isVideoSwapped) {
                isVideoSwapped = false
                try {
                    videoService?.detachRenderers() ?: VideoCallManager.detachRenderers()
                } catch (_: Throwable) {}
                localRendererAttached = false
                remoteRendererAttached = false
                if (hasCameraAndMicPermissions()) {
                    videoService?.attachRemoteRenderer(binding.remoteVideoView)
                        ?: VideoCallManager.attachRemoteRenderer(binding.remoteVideoView)
                    remoteRendererAttached = true
                }
            } else {
                detachLocalRendererOnly()
            }
            binding.fragmentCallHeader.visibility = View.GONE
            binding.viewBottomVideoScrim.visibility = View.GONE
            binding.layoutBottomControls.visibility = View.GONE
            binding.fragmentLocalVideoPreview.visibility = View.GONE
            binding.textReconnectingBanner.visibility = View.GONE
        } else {
            binding.fragmentCallHeader.visibility = View.VISIBLE
            binding.layoutBottomControls.visibility = View.VISIBLE
            binding.fragmentLocalVideoPreview.visibility = View.VISIBLE
            localPreviewFragment.applyLayoutMode(
                container = binding.fragmentLocalVideoPreview,
                parent = binding.rootVideoCall,
                fullscreen = isLocalPreviewFullscreen,
                animate = false
            )
            applyDynamicVideoTheme()
            if (!isFinishing && VideoCallManager.isCallActive() && hasCameraAndMicPermissions()) {
                attachRenderers()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val routingManager = AudioRoutingManager.getInstance(applicationContext)
        routingManager.addListener(audioRouteListener)
        liveAudioRouteState.value = routingManager.state
        if (!isFinishing && VideoCallManager.isCallActive() && hasCameraAndMicPermissions()) {
            attachRenderers()
        }
    }

    override fun onResume() {
        super.onResume()
        ensureKeepScreenOn()
        if (!isTerminating && !isFinishing) {
            acquireCallWakeLock()
        }
    }

    override fun onPause() {
        if (isTerminating || isFinishing) {
            releaseCallWakeLock()
        }
        super.onPause()
    }

    override fun onStop() {
        AudioRoutingManager.getInstance(applicationContext).removeListener(audioRouteListener)
        if (isTerminating || isFinishing) {
            releaseRenderers()
            releaseCallWakeLock()
        } else {
            // Detach sinks without destroying EGL contexts during transient backgrounding
            // so returning to the call avoids unnecessary EGL re-creation races.
            detachAllRenderersOnly()
        }
        super.onStop()
    }

    private fun loadAndObservePeerProfile(peerId: String, fallbackName: String) {
        peerProfileJob?.cancel()
        val cached = runCatching {
            if (peerId.isNotBlank()) ServiceLocator.userRepository.getCachedProfile(peerId) else null
        }.getOrNull()
        renderPeerAvatar(cached, fallbackName)

        if (peerId.isBlank()) return
        if (runCatching { FirebaseApp.getApps(this).isEmpty() }.getOrDefault(true)) return

        peerProfileJob = lifecycleScope.launch {
            runCatching {
                ServiceLocator.userRepository.observeUserProfile(peerId)
                    .catch { }
                    .collectLatest { profile ->
                        if (profile != null) {
                            renderPeerAvatar(profile, fallbackName)
                        }
                    }
            }
        }
    }

    private fun renderPeerAvatar(profile: Profile?, fallbackName: String) {
        val resolvedName = when {
            profile?.isDeleted == true -> profile.getResolvedName()
            profile != null -> listOfNotNull(profile.name, profile.displayName, profile.username)
                .firstOrNull { it.isNotBlank() } ?: fallbackName
            else -> fallbackName
        }
        val avatarUrl = AvatarHelper.resolveAvatarUrl(profile)
        headerFragment.setPeerIdentity(resolvedName, avatarUrl)
        profileFragment.setPeerProfile(resolvedName, avatarUrl)
        backgroundFragment.setPeerAvatarUrl(avatarUrl)
    }

    override fun onDestroy() {
        activeAudioOutputSheet?.dismiss()
        activeAudioOutputSheet = null
        AppServiceManager.stopCallRinging(this)
        incomingSessionJob?.cancel()
        peerProfileJob?.cancel()
        dismissReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
            dismissReceiver = null
        }
        releaseCallWakeLock()
        releaseRenderers()
        if (isServiceBound) {
            try { unbindService(serviceConnection) } catch (_: Exception) {}
            isServiceBound = false
        }
        videoService = null
        super.onDestroy()
    }
}
