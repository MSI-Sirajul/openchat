package com.msi.openchat.feature.videocall

import android.Manifest
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Single unified Activity for ALL video call states:
 * OutgoingRinging, IncomingRinging, Connected, and Ended.
 *
 * Uses one layout (`activity_video_call.xml`) with zero Activity/Fragment transitions,
 * zero layout swaps, zero `setContentView` re-calls, PiP support, and 200-300ms animations
 * triggered strictly on [CallPhase] changes via `distinctUntilChanged()`.
 */
class VideoCallActivity : AppCompatActivity() {

    private val tag = "OpenChat_VideoCallUI"

    private lateinit var binding: ActivityVideoCallBinding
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
    private var pulseAnimator: ObjectAnimator? = null
    private var dismissReceiver: BroadcastReceiver? = null
    private var incomingSessionJob: Job? = null
    private var peerProfileJob: Job? = null

    private var hasDraggedPreview = false
    private var pendingResizeCenterX: Float? = null
    private var pendingResizeCenterY: Float? = null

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
    private var latestControlVisualKey: ControlVisualKey = ControlVisualKey(
        isMuted = false,
        isCameraEnabled = true,
        activeAudioRoute = AudioRoute.SPEAKER,
        isReconnecting = false
    )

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
        val cameraGranted = permissions[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micGranted = permissions[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        if (cameraGranted && micGranted) {
            attachRenderers()
            proceedWithCall()
        } else {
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
        ensureKeepScreenOn()
        acquireCallWakeLock(causeWakeUp = isIncoming)

        VideoCallManager.initialize(applicationContext)
        VideoCallManager.resumeActivityClassName = VideoCallActivity::class.java.name

        setupEdgeToEdge()
        setupViews()
        setupDraggablePreview()
        setupBackNavigation()
        registerDismissReceiver()
        bindVideoService()

        emitInitialState()
        observeVideoManagerState()
        observeReactiveUi()
        checkPermissionsAndStart()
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
        if (current.status !is VideoCallStatus.Idle &&
            (targetCallId.isBlank() || current.callId == targetCallId || current.callId.isBlank())
        ) {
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
            binding.localVideoView.keepScreenOn = true
        }
    }

    private fun setupEdgeToEdge() {
        val topBase = binding.layoutTopBar.paddingTop
        val bottomLp = binding.layoutBottomControls.layoutParams as? ViewGroup.MarginLayoutParams
        val baseBottomMargin = bottomLp?.bottomMargin ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootVideoCall) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.layoutTopBar.updatePadding(top = systemBars.top + (topBase / 3))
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
                        if (enterPipMode()) {
                            return
                        }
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

    private fun acquireCallWakeLock(causeWakeUp: Boolean = false) {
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

    private fun attachRenderers() {
        if (!hasCameraAndMicPermissions()) return
        val inPip = isInPictureInPictureMode
        if (!inPip && !localRendererAttached && binding.cardLocalPreview.visibility == View.VISIBLE) {
            binding.localVideoView.setZOrderMediaOverlay(true)
            videoService?.attachLocalRenderer(binding.localVideoView)
                ?: VideoCallManager.attachLocalRenderer(binding.localVideoView)
            localRendererAttached = true
        }
        if (!remoteRendererAttached) {
            videoService?.attachRemoteRenderer(binding.remoteVideoView)
                ?: VideoCallManager.attachRemoteRenderer(binding.remoteVideoView)
            remoteRendererAttached = true
        }
    }

    private fun releaseLocalRenderer() {
        try {
            videoService?.detachLocalRenderer() ?: VideoCallManager.detachLocalRenderer()
        } catch (_: Throwable) {}
        if (localRendererAttached) {
            localRendererAttached = false
            try { binding.localVideoView.clearImage() } catch (_: Throwable) {}
            try { binding.localVideoView.release() } catch (_: Throwable) {}
        }
    }

    private fun releaseRenderers() {
        try {
            videoService?.detachRenderers() ?: VideoCallManager.detachRenderers()
        } catch (_: Throwable) {}
        if (localRendererAttached) {
            localRendererAttached = false
            try { binding.localVideoView.clearImage() } catch (_: Throwable) {}
            try { binding.localVideoView.release() } catch (_: Throwable) {}
        }
        if (remoteRendererAttached) {
            remoteRendererAttached = false
            try { binding.remoteVideoView.clearImage() } catch (_: Throwable) {}
            try { binding.remoteVideoView.release() } catch (_: Throwable) {}
        }
    }

    private fun setupViews() {
        binding.localVideoView.setZOrderMediaOverlay(true)
        applyLocalPreviewRoundedCorners()
        if (hasCameraAndMicPermissions()) {
            attachRenderers()
        }

        binding.btnBack.setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        binding.btnMute.setOnClickListener {
            videoService?.toggleMute() ?: VideoCallManager.toggleMute()
        }
        binding.btnCameraToggle.setOnClickListener {
            videoService?.toggleCamera() ?: VideoCallManager.toggleCamera()
        }
        binding.btnSwitchCamera.setOnClickListener {
            videoService?.switchCamera() ?: VideoCallManager.switchCamera()
        }
        binding.btnSpeaker.setOnClickListener {
            videoService?.cycleAudioRoute() ?: VideoCallManager.cycleAudioRoute()
        }
        binding.btnEndCall.setOnClickListener {
            val reason = if (_uiState.value is CallUiState.OutgoingRinging) {
                getString(R.string.call_cancelled_by_caller)
            } else {
                getString(R.string.call_ended_by_user)
            }
            endOrCancelCall(reason)
        }
        binding.btnAcceptIncoming.setOnClickListener {
            acceptIncomingCall()
        }
        binding.btnDeclineIncoming.setOnClickListener {
            declineIncomingCall()
        }
    }

    private fun applyLocalPreviewRoundedCorners() {
        val cornerRadiusPx = LocalVideoPreviewLayoutHelper.CORNER_RADIUS_DP * resources.displayMetrics.density
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(binding.cardLocalPreview, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(binding.localVideoView, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(binding.layoutLocalCameraOff, cornerRadiusPx)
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

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDraggablePreview() {
        val density = resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val snapInterpolator = DecelerateInterpolator()

        var isPinching = false
        var justFinishedPinch = false
        var needReanchorDrag = false
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f

        var pinchBaseWidthPx = 0
        var pinchScaleFactor = 1f
        var pinchMinScale = 0.5f
        var pinchMaxScale = 2.2f
        var pinchCenterX = 0f
        var pinchCenterY = 0f

        binding.cardLocalPreview.addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val sizeChanged = (right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)
            val boundsChanged = sizeChanged || left != oldLeft || top != oldTop
            if (sizeChanged) {
                applyLocalPreviewRoundedCorners()
            }
            val cx = pendingResizeCenterX
            val cy = pendingResizeCenterY
            if (boundsChanged && cx != null && cy != null) {
                pendingResizeCenterX = null
                pendingResizeCenterY = null
                val pos = LocalVideoPreviewLayoutHelper.calculateCenteredPosition(
                    centerX = cx,
                    centerY = cy,
                    widthPx = view.width,
                    heightPx = view.height,
                    parentWidthPx = binding.rootVideoCall.width,
                    parentHeightPx = binding.rootVideoCall.height
                )
                view.x = pos.x
                view.y = pos.y
            }
        }

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    val view = binding.cardLocalPreview
                    view.animate().cancel()
                    isPinching = true
                    justFinishedPinch = false
                    hasDraggedPreview = false
                    pinchBaseWidthPx = (view.width.takeIf { it > 0 } ?: view.layoutParams.width).coerceAtLeast(1)
                    val parentW = binding.rootVideoCall.width
                    val parentH = binding.rootVideoCall.height
                    val minSize = LocalVideoPreviewLayoutHelper.calculateScaledSize(
                        currentWidthPx = pinchBaseWidthPx,
                        scaleFactor = 0.01f,
                        density = density,
                        parentWidthPx = parentW,
                        parentHeightPx = parentH
                    )
                    val maxSize = LocalVideoPreviewLayoutHelper.calculateScaledSize(
                        currentWidthPx = pinchBaseWidthPx,
                        scaleFactor = 100f,
                        density = density,
                        parentWidthPx = parentW,
                        parentHeightPx = parentH
                    )
                    pinchMinScale = (minSize.widthPx.toFloat() / pinchBaseWidthPx).coerceAtMost(1f)
                    pinchMaxScale = (maxSize.widthPx.toFloat() / pinchBaseWidthPx).coerceAtLeast(1f)
                    pinchCenterX = view.x + (view.width / 2f)
                    pinchCenterY = view.y + (view.height / 2f)
                    pinchScaleFactor = 1f
                    view.pivotX = view.width / 2f
                    view.pivotY = view.height / 2f
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val view = binding.cardLocalPreview
                    val step = detector.scaleFactor
                    if (!step.isFinite() || step <= 0f) return false

                    val nextScale = (pinchScaleFactor * step).coerceIn(pinchMinScale, pinchMaxScale)
                    if (abs(nextScale - pinchScaleFactor) >= 0.001f) {
                        pinchScaleFactor = nextScale
                        view.scaleX = nextScale
                        view.scaleY = nextScale
                    }
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    val view = binding.cardLocalPreview
                    val parentW = binding.rootVideoCall.width
                    val parentH = binding.rootVideoCall.height
                    val targetSize = LocalVideoPreviewLayoutHelper.calculateScaledSize(
                        currentWidthPx = pinchBaseWidthPx.coerceAtLeast(1),
                        scaleFactor = pinchScaleFactor,
                        density = density,
                        parentWidthPx = parentW,
                        parentHeightPx = parentH
                    )

                    view.scaleX = 1f
                    view.scaleY = 1f

                    val lp = view.layoutParams
                    if (lp.width != targetSize.widthPx || lp.height != targetSize.heightPx) {
                        pendingResizeCenterX = pinchCenterX
                        pendingResizeCenterY = pinchCenterY
                        lp.width = targetSize.widthPx
                        lp.height = targetSize.heightPx
                        view.layoutParams = lp
                    } else if (parentW > 0 && parentH > 0) {
                        val pos = LocalVideoPreviewLayoutHelper.calculateCenteredPosition(
                            centerX = pinchCenterX,
                            centerY = pinchCenterY,
                            widthPx = view.width,
                            heightPx = view.height,
                            parentWidthPx = parentW,
                            parentHeightPx = parentH
                        )
                        view.x = pos.x
                        view.y = pos.y
                    }

                    isPinching = false
                    justFinishedPinch = true
                    hasDraggedPreview = false
                }
            }
        )

        binding.cardLocalPreview.setOnTouchListener { view, event ->
            scaleDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    view.animate().cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    hasDraggedPreview = false
                    justFinishedPinch = false
                    needReanchorDrag = false
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    view.animate().cancel()
                    hasDraggedPreview = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isPinching && !scaleDetector.isInProgress && !justFinishedPinch && event.pointerCount == 1) {
                        if (needReanchorDrag) {
                            lastRawX = event.rawX
                            lastRawY = event.rawY
                            needReanchorDrag = false
                        }
                        val dx = event.rawX - lastRawX
                        val dy = event.rawY - lastRawY
                        val totalDist = hypot(
                            (event.rawX - downRawX).toDouble(),
                            (event.rawY - downRawY).toDouble()
                        ).toFloat()

                        if (hasDraggedPreview || totalDist > touchSlop) {
                            hasDraggedPreview = true
                            val parentWidth = binding.rootVideoCall.width.toFloat()
                            val parentHeight = binding.rootVideoCall.height.toFloat()
                            val cardWidth = view.width.toFloat()
                            val cardHeight = view.height.toFloat()

                            view.x = (view.x + dx).coerceIn(0f, (parentWidth - cardWidth).coerceAtLeast(0f))
                            view.y = (view.y + dy).coerceIn(0f, (parentHeight - cardHeight).coerceAtLeast(0f))
                        }
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.pointerCount <= 2 && !isPinching && !justFinishedPinch) {
                        needReanchorDrag = true
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (hasDraggedPreview && !justFinishedPinch && !isPinching) {
                        val parentWidth = binding.rootVideoCall.width.toFloat()
                        val cardWidth = view.width.toFloat()
                        if (parentWidth > 0f && cardWidth > 0f) {
                            val margin = 16f * density
                            val centerX = view.x + (cardWidth / 2f)
                            val maxRightX = (parentWidth - cardWidth - margin).coerceAtLeast(0f)
                            val targetX = if (centerX < (parentWidth / 2f)) {
                                margin.coerceAtMost(maxRightX)
                            } else {
                                maxRightX
                            }
                            view.animate()
                                .x(targetX)
                                .setDuration(220L)
                                .setInterpolator(snapInterpolator)
                                .start()
                        }
                    }
                    hasDraggedPreview = false
                    justFinishedPinch = false
                    needReanchorDrag = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (isPinching) {
                        view.scaleX = 1f
                        view.scaleY = 1f
                        isPinching = false
                    }
                    hasDraggedPreview = false
                    justFinishedPinch = false
                    needReanchorDrag = false
                    true
                }
                else -> false
            }
        }
    }

    private fun checkPermissionsAndStart() {
        if (isIncoming && !autoAccept && !hasAcceptedIncoming) {
            // Show incoming ringing UI immediately over lock screen without blocking on permissions first
            proceedWithCall()
            return
        }
        if (hasCameraAndMicPermissions()) {
            proceedWithCall()
        } else {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    private fun proceedWithCall() {
        if (hasHandledCallStart) return
        hasHandledCallStart = true

        if (hasCameraAndMicPermissions()) {
            attachRenderers()
        }

        when {
            autoAccept && targetCallId.isNotBlank() -> {
                acceptIncomingCall()
            }
            isOutgoing && targetPeerId.isNotBlank() -> {
                acquireCallWakeLock()
                VideoCallService.startService(this, targetPeerName)
                videoService?.startOutgoingCall(targetPeerId, targetPeerName)
                    ?: VideoCallManager.startOutgoingCall(applicationContext, targetPeerId, targetPeerName)
            }
            isIncoming && targetCallId.isNotBlank() -> {
                acquireCallWakeLock(causeWakeUp = true)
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
            val signaling = VideoCallSignaling(com.msi.openchat.core.di.ServiceLocator.sessionManager)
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
        if (!hasCameraAndMicPermissions()) {
            hasAcceptedIncoming = true
            hasHandledCallStart = false
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
            return
        }

        hasAcceptedIncoming = true
        acquireCallWakeLock()
        incomingSessionJob?.cancel()
        AppServiceManager.stopCallRinging(this)
        OpenChatNotificationManager.cancelIncomingVideoCallNotification(this)

        _uiState.value = CallUiState.Connected(
            callId = targetCallId,
            peerId = targetPeerId,
            peerName = targetPeerName,
            callType = CallMediaType.VIDEO,
            statusText = getString(R.string.call_video_connecting),
            isConnecting = true,
            isSpeakerOn = true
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
        if (mgrState.status is VideoCallStatus.Idle && _uiState.value !is CallUiState.Ended) {
            // Preserve initial local state until VideoCallManager moves out of Idle
            if (isIncoming && !hasAcceptedIncoming) return
            if (isOutgoing && mgrState.callId.isBlank()) return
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

                // 1. Animate ONLY on CallPhase change via distinctUntilChanged
                launch {
                    uiState
                        .map { it.phase() }
                        .distinctUntilChanged()
                        .collect { newPhase ->
                            renderPhaseTransition(newPhase)
                        }
                }

                // 2. Peer identity & profile avatar
                launch {
                    uiState
                        .map { it.peerId to it.peerName }
                        .distinctUntilChanged()
                        .collect { (peerId, name) ->
                            val resolved = name.ifBlank { getString(R.string.home_openchat_contact) }
                            binding.textPeerName.text = resolved
                            binding.textStageName.text = resolved
                            binding.textRemoteAvatarInitial.text = resolved.take(1).uppercase()
                            binding.textTopPeerAvatar.text = resolved.take(1).uppercase()
                            loadAndObservePeerProfile(peerId, resolved)
                        }
                }

                // 3. Status / timer / placeholder status text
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
                            Triple(timerLabel, stageLabel, indicatorState)
                        }
                        .distinctUntilChanged()
                        .collect { (timerLabel, stageLabel, indicatorState) ->
                            binding.textCallTimer.text = timerLabel
                            binding.textPlaceholderStatus.text = stageLabel
                            val indicatorColor = when (indicatorState) {
                                1 -> latestResolvedTheme?.global?.online ?: ContextCompat.getColor(this@VideoCallActivity, R.color.color_status_online)
                                2 -> 0xFFF59E0B.toInt()
                                else -> latestResolvedTheme?.global?.primary ?: ContextCompat.getColor(this@VideoCallActivity, R.color.color_primary)
                            }
                            binding.viewNetworkIndicator.backgroundTintList = ColorStateList.valueOf(indicatorColor)
                        }
                }

                // 4. Remote video stage fade-in / fade-out + adaptive overlay polarity
                launch {
                    uiState
                        .map { state -> state is CallUiState.Connected && state.hasRemoteVideo }
                        .distinctUntilChanged()
                        .collect { hasRemoteVideo ->
                            isRemoteVideoShowing = hasRemoteVideo
                            binding.remoteVideoView.visibility =
                                if (hasRemoteVideo) View.VISIBLE else View.INVISIBLE
                            CallUiAnimator.fadeVisibility(
                                view = binding.layoutRemotePlaceholder,
                                visible = !hasRemoteVideo,
                                animate = lastRenderedPhase != null
                            )
                            applyDynamicVideoTheme()
                        }
                }

                // 5. Control icons, camera-off overlay, reconnecting banner & PiP actions
                launch {
                    uiState
                        .map { state ->
                            if (state is CallUiState.Connected) {
                                ControlVisualKey(
                                    isMuted = state.isMuted,
                                    isCameraEnabled = state.isCameraEnabled,
                                    activeAudioRoute = state.activeAudioRoute,
                                    isReconnecting = state.isReconnecting
                                )
                            } else {
                                ControlVisualKey(
                                    isMuted = false,
                                    isCameraEnabled = (state as? CallUiState.OutgoingRinging)?.isCameraEnabled ?: true,
                                    activeAudioRoute = AudioRoute.SPEAKER,
                                    isReconnecting = false
                                )
                            }
                        }
                        .distinctUntilChanged()
                        .collect { key ->
                            latestControlVisualKey = key
                            renderVideoControls(key)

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

                // 6. Live adaptive video/audio quality & ping badge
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
                                binding.textPeerSubtitle.text = subtitle
                            }
                        }
                }
            }
        }
    }

    private fun applyDynamicVideoTheme() {
        val resolved = latestResolvedTheme ?: return
        val stageBg = if (resolved.isAmoled || resolved.isDark) {
            resolved.global.background
        } else {
            ColorUtils.blendARGB(resolved.global.background, resolved.global.primary, 0.06f)
        }
        window.decorView.setBackgroundColor(stageBg)
        binding.rootVideoCall.setBackgroundColor(stageBg)

        val overlayDark = resolved.isDark || isRemoteVideoShowing
        val insetsController = WindowCompat.getInsetsController(window, binding.rootVideoCall)
        insetsController.isAppearanceLightStatusBars = !overlayDark
        insetsController.isAppearanceLightNavigationBars = !overlayDark

        // Stage placeholder (visible when remote video is not active)
        binding.textStageName.setTextColor(resolved.global.primaryText)
        binding.textPlaceholderStatus.setTextColor(resolved.global.primaryText)
        (binding.textPlaceholderStatus.background?.mutate() as? GradientDrawable)?.apply {
            val pillFill = ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, if (resolved.isDark) 0.14f else 0.09f)
            setColor(pillFill)
            setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), resolved.global.cardStroke)
        }
        (binding.ringPulse.background?.mutate() as? GradientDrawable)?.apply {
            setColor(ColorUtils.setAlphaComponent(resolved.global.primary, if (resolved.isDark) 52 else 36))
            setStroke((1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(resolved.global.primary, 96))
        }
        binding.textRemoteAvatarInitial.backgroundTintList = ColorStateList.valueOf(resolved.global.primary)
        binding.textRemoteAvatarInitial.setTextColor(resolved.global.onPrimary)
        binding.imgRemoteAvatar.strokeColor = ColorStateList.valueOf(resolved.global.surface)

        // Adaptive Top Bar & Dock surfaces (Daylight Material 3 when waiting; protective scrim during live video)
        val topBarBg = if (isRemoteVideoShowing) {
            ContextCompat.getColor(this, R.color.color_call_video_scrim_top)
        } else {
            Color.TRANSPARENT
        }
        val topFg = if (isRemoteVideoShowing) Color.WHITE else resolved.global.primaryText
        val topSubFg = if (isRemoteVideoShowing) 0xFFD9E2EC.toInt() else resolved.global.secondaryText
        val timerPillBg = if (isRemoteVideoShowing) {
            0x73000000
        } else {
            ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, if (resolved.isDark) 0.14f else 0.09f)
        }
        val timerPillStroke = if (isRemoteVideoShowing) 0x40FFFFFF else resolved.global.cardStroke

        binding.layoutTopBar.setBackgroundColor(topBarBg)
        binding.btnBack.imageTintList = ColorStateList.valueOf(topFg)
        binding.textPeerName.setTextColor(topFg)
        binding.textPeerSubtitle.setTextColor(topSubFg)
        binding.textCallTimer.setTextColor(topFg)
        (binding.layoutTimerPill.background?.mutate() as? GradientDrawable)?.apply {
            setColor(timerPillBg)
            setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), timerPillStroke)
        }

        val dockBg = when {
            isRemoteVideoShowing -> ContextCompat.getColor(this, R.color.color_call_video_dock_overlay)
            resolved.isAmoled -> resolved.global.surface
            else -> ColorUtils.setAlphaComponent(resolved.global.surface, 244)
        }
        val dockStroke = if (isRemoteVideoShowing) 0x33FFFFFF else resolved.global.cardStroke
        val density = resources.displayMetrics.density
        binding.cardVideoDock.setCardBackgroundColor(dockBg)
        binding.cardVideoDock.strokeColor = dockStroke
        binding.cardVideoDock.strokeWidth = (1f * density).toInt().coerceAtLeast(1)
        binding.cardVideoDock.radius = 28f * density
        binding.cardVideoDock.cardElevation = if (resolved.isAmoled && !isRemoteVideoShowing) 0f else 6f * density

        renderVideoControls(latestControlVisualKey)
    }

    private fun renderVideoControls(key: ControlVisualKey) {
        val resolved = latestResolvedTheme
        val darkDock = isRemoteVideoShowing || (resolved?.isDark == true)
        val normalBg = when {
            isRemoteVideoShowing -> 0x4DFFFFFF
            resolved != null -> ColorUtils.blendARGB(resolved.global.surfaceVariant, resolved.global.primary, if (resolved.isDark) 0.10f else 0.05f)
            else -> ContextCompat.getColor(this, R.color.color_call_control_btn_bg)
        }
        val normalFg = when {
            isRemoteVideoShowing -> Color.WHITE
            resolved != null -> resolved.global.primaryText
            else -> ContextCompat.getColor(this, R.color.color_call_control_btn_icon)
        }
        val activeBg = resolved?.global?.primary ?: ContextCompat.getColor(this, R.color.color_call_control_btn_active_bg)
        val activeFg = resolved?.global?.onPrimary ?: ContextCompat.getColor(this, R.color.color_call_control_btn_active_icon)
        val mutedBg = if (darkDock) 0xFF4A1D21.toInt() else ContextCompat.getColor(this, R.color.color_call_control_muted_bg)
        val mutedFg = if (darkDock) 0xFFFFB4AB.toInt() else ContextCompat.getColor(this, R.color.color_call_control_muted_icon)

        if (key.isMuted) {
            binding.btnMute.setImageResource(R.drawable.ic_mic_off_24)
            binding.btnMute.backgroundTintList = ColorStateList.valueOf(mutedBg)
            binding.btnMute.imageTintList = ColorStateList.valueOf(mutedFg)
            binding.btnMute.contentDescription = getString(R.string.call_unmute_mic_cd)
        } else {
            binding.btnMute.setImageResource(R.drawable.ic_mic_24)
            binding.btnMute.backgroundTintList = ColorStateList.valueOf(normalBg)
            binding.btnMute.imageTintList = ColorStateList.valueOf(normalFg)
            binding.btnMute.contentDescription = getString(R.string.call_mute_mic_cd)
        }

        if (key.isCameraEnabled) {
            binding.btnCameraToggle.setImageResource(R.drawable.baseline_videocam_24)
            binding.btnCameraToggle.backgroundTintList = ColorStateList.valueOf(normalBg)
            binding.btnCameraToggle.imageTintList = ColorStateList.valueOf(normalFg)
            binding.btnCameraToggle.contentDescription = getString(R.string.call_disable_camera_cd)
            binding.layoutLocalCameraOff.visibility = View.GONE
        } else {
            binding.btnCameraToggle.setImageResource(R.drawable.baseline_videocam_off_24)
            binding.btnCameraToggle.backgroundTintList = ColorStateList.valueOf(mutedBg)
            binding.btnCameraToggle.imageTintList = ColorStateList.valueOf(mutedFg)
            binding.btnCameraToggle.contentDescription = getString(R.string.call_enable_camera_cd)
            binding.layoutLocalCameraOff.visibility = View.VISIBLE
        }

        binding.btnSwitchCamera.backgroundTintList = ColorStateList.valueOf(normalBg)
        binding.btnSwitchCamera.imageTintList = ColorStateList.valueOf(normalFg)
        if (lastRenderedPhase == CallPhase.CONNECTED) {
            CallUiAnimator.setControlEnabledInPlace(
                clickableView = binding.btnSwitchCamera,
                enabled = key.isCameraEnabled,
                animate = false
            )
        }

        val isRouteActive = key.activeAudioRoute != AudioRoute.EARPIECE
        val routeIcon = when (key.activeAudioRoute) {
            AudioRoute.BLUETOOTH -> R.drawable.ic_bluetooth_audio_24
            AudioRoute.WIRED_HEADSET -> R.drawable.ic_headset_24
            AudioRoute.SPEAKER -> R.drawable.ic_volume_up_24
            AudioRoute.EARPIECE -> R.drawable.ic_earpiece_24
        }
        binding.btnSpeaker.setImageResource(routeIcon)
        binding.btnSpeaker.backgroundTintList = ColorStateList.valueOf(if (isRouteActive) activeBg else normalBg)
        binding.btnSpeaker.imageTintList = ColorStateList.valueOf(if (isRouteActive) activeFg else normalFg)
        binding.btnSpeaker.contentDescription = getString(R.string.call_switch_audio_route_cd)
    }

    private data class ControlVisualKey(
        val isMuted: Boolean,
        val isCameraEnabled: Boolean,
        val activeAudioRoute: AudioRoute,
        val isReconnecting: Boolean
    )

    private fun renderPhaseTransition(newPhase: CallPhase) {
        val prevPhase = lastRenderedPhase
        val animate = prevPhase != null && prevPhase != newPhase
        lastRenderedPhase = newPhase
        val inPip = isInPictureInPictureMode

        when (newPhase) {
            CallPhase.OUTGOING_RINGING -> {
                binding.layoutIncomingControls.visibility = View.GONE
                if (!inPip) {
                    binding.layoutActiveControls.visibility = View.VISIBLE
                    binding.cardLocalPreview.visibility =
                        if (hasCameraAndMicPermissions()) View.VISIBLE else View.GONE
                }
                CallUiAnimator.setControlEnabledInPlace(binding.btnEndCall, enabled = true, animate = false)
                CallUiAnimator.setControlEnabledInPlace(binding.btnMute, enabled = false, animate = false)
                CallUiAnimator.setControlEnabledInPlace(binding.btnCameraToggle, enabled = false, animate = false)
                CallUiAnimator.setControlEnabledInPlace(binding.btnSwitchCamera, enabled = false, animate = false)
                CallUiAnimator.setControlEnabledInPlace(binding.btnSpeaker, enabled = false, animate = false)

                if (pulseAnimator?.isRunning != true) {
                    pulseAnimator = CallUiAnimator.startPulseRing(binding.ringPulse)
                }
            }

            CallPhase.INCOMING_RINGING -> {
                binding.layoutActiveControls.visibility = View.GONE
                if (!inPip) {
                    binding.layoutIncomingControls.visibility = View.VISIBLE
                    binding.cardLocalPreview.visibility = View.GONE
                }

                if (pulseAnimator?.isRunning != true) {
                    pulseAnimator = CallUiAnimator.startPulseRing(binding.ringPulse)
                }
            }

            CallPhase.CONNECTED -> {
                AppServiceManager.stopCallRinging(this)
                CallUiAnimator.stopPulseRing(pulseAnimator, binding.ringPulse)
                pulseAnimator = null

                if (!inPip) {
                    binding.cardLocalPreview.visibility = View.VISIBLE
                    if (hasCameraAndMicPermissions()) {
                        attachRenderers()
                    }
                }

                if (animate && prevPhase == CallPhase.INCOMING_RINGING) {
                    CallUiAnimator.crossFadeIncomingToActive(
                        incomingRow = binding.layoutIncomingControls,
                        activeRow = binding.layoutActiveControls,
                        activeButtonsToEnable = listOf(
                            binding.btnMute,
                            binding.btnCameraToggle,
                            binding.btnSwitchCamera,
                            binding.btnSpeaker,
                            binding.btnEndCall
                        )
                    )
                } else {
                    binding.layoutIncomingControls.visibility = View.GONE
                    if (!inPip) {
                        binding.layoutActiveControls.visibility = View.VISIBLE
                    }
                    CallUiAnimator.setControlEnabledInPlace(binding.btnEndCall, enabled = true, animate = false)
                    CallUiAnimator.setControlEnabledInPlace(binding.btnMute, enabled = true, animate = animate)
                    CallUiAnimator.setControlEnabledInPlace(binding.btnCameraToggle, enabled = true, animate = animate)
                    CallUiAnimator.setControlEnabledInPlace(
                        binding.btnSwitchCamera,
                        enabled = latestControlVisualKey.isCameraEnabled,
                        animate = animate
                    )
                    CallUiAnimator.setControlEnabledInPlace(binding.btnSpeaker, enabled = true, animate = animate)
                }
            }

            CallPhase.ENDED -> {
                incomingSessionJob?.cancel()
                AppServiceManager.stopCallRinging(this)
                CallUiAnimator.stopPulseRing(pulseAnimator, binding.ringPulse)
                pulseAnimator = null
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
            releaseLocalRenderer()
            binding.layoutTopBar.visibility = View.GONE
            binding.layoutBottomControls.visibility = View.GONE
            binding.cardLocalPreview.visibility = View.GONE
            binding.textReconnectingBanner.visibility = View.GONE
        } else {
            binding.layoutTopBar.visibility = View.VISIBLE
            binding.layoutBottomControls.visibility = View.VISIBLE
            binding.cardLocalPreview.visibility = View.VISIBLE
            if (!isFinishing && VideoCallManager.isCallActive() && hasCameraAndMicPermissions()) {
                attachRenderers()
            }
        }
    }

    override fun onStart() {
        super.onStart()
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
        releaseRenderers()
        if (isTerminating || isFinishing) {
            releaseCallWakeLock()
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
        binding.textPeerName.text = resolvedName
        binding.textStageName.text = resolvedName
        binding.textRemoteAvatarInitial.text = resolvedName.take(1).uppercase()

        AvatarHelper.loadAvatar(
            imageView = binding.imgTopPeerAvatar,
            letterTextView = binding.textTopPeerAvatar,
            avatarUrl = avatarUrl,
            displayName = resolvedName,
            fallbackDrawable = R.drawable.ic_call_avatar_placeholder
        )

        if (!avatarUrl.isNullOrBlank()) {
            AvatarHelper.loadAvatar(
                imageView = binding.imgRemoteAvatar,
                letterTextView = binding.textRemoteAvatarInitial,
                avatarUrl = avatarUrl,
                displayName = resolvedName,
                fallbackDrawable = R.drawable.ic_call_avatar_placeholder
            )
        } else {
            binding.imgRemoteAvatar.visibility = View.GONE
            binding.textRemoteAvatarInitial.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        AppServiceManager.stopCallRinging(this)
        pulseAnimator?.cancel()
        pulseAnimator = null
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
