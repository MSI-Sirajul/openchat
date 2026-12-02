package com.msi.openchat.feature.videocall

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.R
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.CallSignalingMessage
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.RendererCommon
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Singleton VideoCallManager
 * Owns the full lifecycle of real-time video calls:
 * - WebRTC PeerConnection with Audio + Video tracks
 * - Local camera capture (Camera2Enumerator) and rendering
 * - Remote video stream rendering
 * - Firebase Realtime Database signaling exchange
 * - Call state machine (Idle -> OutgoingCalling/IncomingRinging -> Connecting -> Connected -> Ended)
 * - Safe ICE candidate queuing & synchronized execution on rtcExecutor to prevent JNI crashes
 */
object VideoCallManager {
    private const val TAG = "OpenChat_VideoCallMgr"

    private val eglConfigAttributes: IntArray = EglBase.CONFIG_PLAIN

    val rootEglBase: EglBase by lazy {
        try {
            EglBase.create(null, eglConfigAttributes)
        } catch (_: Throwable) {
            try {
                EglBase.create()
            } catch (_: Throwable) {
                EglBase.createEgl10(eglConfigAttributes)
            }
        }
    }

    private fun isEmulator(): Boolean {
        return (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic"))
            || Build.FINGERPRINT.startsWith("generic")
            || Build.FINGERPRINT.startsWith("unknown")
            || Build.HARDWARE.contains("goldfish")
            || Build.HARDWARE.contains("ranchu")
            || Build.HARDWARE.contains("vsoc")
            || Build.HARDWARE.contains("cutf")
            || Build.DEVICE.contains("vsoc")
            || Build.DEVICE.contains("emu64")
            || Build.MODEL.contains("google_sdk")
            || Build.MODEL.contains("Emulator")
            || Build.MODEL.contains("Cuttlefish")
            || Build.MODEL.contains("Android SDK built for")
            || Build.MANUFACTURER.contains("Genymotion")
            || Build.PRODUCT.contains("sdk_gphone")
            || Build.PRODUCT.contains("google_sdk")
            || Build.PRODUCT.contains("sdk")
            || Build.PRODUCT.contains("sdk_x86")
            || Build.PRODUCT.contains("vbox86p")
            || Build.PRODUCT.contains("cf_")
            || Build.PRODUCT.contains("emu64")
            || Build.PRODUCT.contains("emulator")
            || Build.PRODUCT.contains("simulator")
    }

    private val managerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var timerJob: Job? = null
    private var timeoutJob: Job? = null
    private var signalingJob: Job? = null
    private var sessionWatchJob: Job? = null
    private var resetStateJob: Job? = null

    // Dedicated single-thread worker for all WebRTC JNI operations to guarantee thread safety
    private val rtcExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OpenChat-VideoRtc-Worker").apply {
            priority = Thread.NORM_PRIORITY + 1
        }
    }

    private var appContext: Context? = null
    private var signaling: VideoCallSignaling? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null

    // WebRTC components
    private var peerConnection: PeerConnection? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private var remoteVideoTrack: VideoTrack? = null
    private var remoteAudioTrack: AudioTrack? = null

    @Volatile
    private var localRenderer: SurfaceViewRenderer? = null
    @Volatile
    private var remoteRenderer: SurfaceViewRenderer? = null

    // Queued ICE candidates to prevent crashes if candidates arrive before remote SDP is set
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private val processedSignalingIds = mutableSetOf<String>()
    @Volatile
    private var isRemoteDescriptionSet = false
    @Volatile
    private var hasProcessedOffer = false
    @Volatile
    private var hasProcessedAnswer = false

    // Hardware & Audio management
    private var audioManager: AudioManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var savedAudioMode: Int? = null
    private var savedIsSpeakerOn: Boolean? = null
    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        Log.d(TAG, "AudioFocus changed: $focusChange")
    }

    // State flow
    private val _uiState = MutableStateFlow(VideoCallUiState())
    val uiState: StateFlow<VideoCallUiState> = _uiState.asStateFlow()

    @Volatile
    var resumeActivityClassName: String = VideoCallActivity::class.java.name

    fun isCallActive(): Boolean {
        val s = _uiState.value.status
        return s !is VideoCallStatus.Idle && s !is VideoCallStatus.Ended
    }

    private val isDisposing = AtomicBoolean(false)
    @Volatile
    private var sessionGeneration = 0L
    private val mediaLock = Any()

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        signaling = VideoCallSignaling(ServiceLocator.sessionManager)

        initPeerConnectionFactory(context.applicationContext)
    }

    private fun initPeerConnectionFactory(context: Context) {
        if (peerConnectionFactory != null) return
        try {
            com.msi.openchat.service.call.WebRtcManager.initializeWebRtc(context)

            val isAecSupported = JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported()
            val isNsSupported = JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported()

            val adm = try {
                JavaAudioDeviceModule.builder(context)
                    .setUseHardwareAcousticEchoCanceler(isAecSupported)
                    .setUseHardwareNoiseSuppressor(isNsSupported)
                    .setAudioSource(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .createAudioDeviceModule()
            } catch (t: Throwable) {
                Log.w(TAG, "Custom ADM init failed, using default: ${t.message}")
                JavaAudioDeviceModule.builder(context).createAudioDeviceModule()
            }

            val useSoftwareCodecs = isEmulator()
            val encoderFactory = if (useSoftwareCodecs) {
                Log.i(TAG, "Emulator detected: using SoftwareVideoEncoderFactory")
                SoftwareVideoEncoderFactory()
            } else {
                try {
                    DefaultVideoEncoderFactory(rootEglBase.eglBaseContext, false, true)
                } catch (t: Throwable) {
                    Log.w(TAG, "DefaultVideoEncoderFactory fallback to Software: ${t.message}")
                    SoftwareVideoEncoderFactory()
                }
            }
            val decoderFactory = if (useSoftwareCodecs) {
                Log.i(TAG, "Emulator detected: using SoftwareVideoDecoderFactory")
                SoftwareVideoDecoderFactory()
            } else {
                try {
                    DefaultVideoDecoderFactory(rootEglBase.eglBaseContext)
                } catch (t: Throwable) {
                    Log.w(TAG, "DefaultVideoDecoderFactory fallback to Software: ${t.message}")
                    SoftwareVideoDecoderFactory()
                }
            }

            peerConnectionFactory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()

            Log.i(TAG, "PeerConnectionFactory initialized for video calling")
        } catch (t: Throwable) {
            Log.e(TAG, "Error initializing PeerConnectionFactory: ${t.message}", t)
        }
    }

    private fun runOnRtc(action: () -> Unit) {
        if (!rtcExecutor.isShutdown && !rtcExecutor.isTerminated) {
            rtcExecutor.execute {
                try {
                    action()
                } catch (t: Throwable) {
                    Log.e(TAG, "RTC execution error: ${t.message}", t)
                }
            }
        }
    }

    /**
     * Prepares and attaches local camera preview to the provided SurfaceViewRenderer
     */
    fun attachLocalRenderer(renderer: SurfaceViewRenderer) {
        val previous = localRenderer
        if (previous === renderer) return
        if (previous != null) {
            try { localVideoTrack?.removeSink(previous) } catch (_: Exception) {}
        }
        localRenderer = renderer
        try {
            renderer.init(rootEglBase.eglBaseContext, null)
            renderer.setEnableHardwareScaler(!isEmulator())
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            renderer.setMirror(_uiState.value.isFrontCamera)
        } catch (t: Throwable) {
            Log.w(TAG, "Local renderer already initialized or failed: ${t.message}")
        }

        runOnRtc {
            if (isDisposing.get()) return@runOnRtc
            setupLocalMediaTracks()
            if (localRenderer === renderer && !isDisposing.get()) {
                localVideoTrack?.addSink(renderer)
                _uiState.value = _uiState.value.copy(isLocalPreviewReady = true)
            }
        }
    }

    /**
     * Attaches remote stream to the provided fullscreen SurfaceViewRenderer
     */
    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        val previous = remoteRenderer
        if (previous === renderer) return
        if (previous != null) {
            try { remoteVideoTrack?.removeSink(previous) } catch (_: Exception) {}
        }
        remoteRenderer = renderer
        try {
            renderer.init(rootEglBase.eglBaseContext, null)
            renderer.setEnableHardwareScaler(!isEmulator())
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            renderer.setMirror(false)
        } catch (t: Throwable) {
            Log.w(TAG, "Remote renderer already initialized or failed: ${t.message}")
        }

        runOnRtc {
            if (remoteRenderer === renderer && !isDisposing.get()) {
                remoteVideoTrack?.addSink(renderer)
            }
        }
    }

    /**
     * Safely detaches local SurfaceViewRenderer from local video track before release (e.g., PiP)
     */
    fun detachLocalRenderer() {
        val local = localRenderer
        localRenderer = null
        try {
            local?.let { localVideoTrack?.removeSink(it) }
        } catch (_: Exception) {}
    }

    /**
     * Safely detaches and unbinds SurfaceViewRenderers from media tracks before release
     */
    fun detachRenderers() {
        val local = localRenderer
        val remote = remoteRenderer
        localRenderer = null
        remoteRenderer = null

        try {
            local?.let { localVideoTrack?.removeSink(it) }
        } catch (_: Exception) {}
        try {
            remote?.let { remoteVideoTrack?.removeSink(it) }
        } catch (_: Exception) {}
    }

    private fun setupLocalMediaTracks() {
        val context = appContext ?: return
        val factory = peerConnectionFactory ?: return

        synchronized(mediaLock) {
            val hasCameraPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            val hasAudioPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (localVideoTrack == null && hasCameraPerm) {
                try {
                    val useCamera2 = Camera2Enumerator.isSupported(context)
                    val enumerator = if (useCamera2) {
                        Camera2Enumerator(context)
                    } else {
                        Camera1Enumerator(true)
                    }
                    val deviceNames = enumerator.deviceNames
                    var frontCameraName: String? = null
                    var backCameraName: String? = null

                    for (name in deviceNames) {
                        if (enumerator.isFrontFacing(name) && frontCameraName == null) {
                            frontCameraName = name
                        } else if (enumerator.isBackFacing(name) && backCameraName == null) {
                            backCameraName = name
                        }
                    }

                    val selectedCamera = frontCameraName ?: backCameraName ?: deviceNames.firstOrNull()
                    if (selectedCamera != null) {
                        val capturer = enumerator.createCapturer(selectedCamera, null)
                        if (capturer != null) {
                            videoCapturer = capturer
                            surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", rootEglBase.eglBaseContext)
                            videoSource = factory.createVideoSource(capturer.isScreencast)
                            capturer.initialize(surfaceTextureHelper, context, videoSource!!.capturerObserver)
                            if (isEmulator()) {
                                capturer.startCapture(640, 480, 24)
                            } else {
                                capturer.startCapture(1280, 720, 30)
                            }

                            localVideoTrack = factory.createVideoTrack("VIDEO_TRACK_LOCAL", videoSource)
                            localVideoTrack?.setEnabled(true)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initialize camera capturer: ${e.message}", e)
                }
            }

            if (localAudioTrack == null && hasAudioPerm) {
                try {
                    val audioConstraints = MediaConstraints().apply {
                        mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
                    }
                    audioSource = factory.createAudioSource(audioConstraints)
                    localAudioTrack = factory.createAudioTrack("AUDIO_TRACK_LOCAL", audioSource)
                    localAudioTrack?.setEnabled(true)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initialize audio source: ${e.message}", e)
                }
            }
        }
    }

    /**
     * Start an outgoing video call to receiver
     */
    fun startOutgoingCall(context: Context, receiverId: String, receiverName: String) {
        if (CallSessionGuard.isAudioCallActive() || CallSessionCoordinator.isActive()) {
            Log.w(TAG, "Blocked startOutgoingCall: an audio call is active")
            return
        }
        if (isCallActive()) {
            Log.w(TAG, "Blocked startOutgoingCall: a video call is already active")
            return
        }
        resetStateJob?.cancel()
        val callGen = ++sessionGeneration
        isDisposing.set(false)
        resetPerCallSignalingState()
        initialize(context)
        CallSessionGuard.registerVideoCall("video_pending_$receiverId")
        acquireWakeLock(context)
        setCommunicationAudioMode(speakerOn = true)
        VideoCallService.startService(context, receiverName)

        _uiState.value = VideoCallUiState(
            status = VideoCallStatus.OutgoingCalling("", receiverId, receiverName),
            peerId = receiverId,
            peerName = receiverName,
            isSpeakerOn = true
        )

        managerScope.launch {
            val res = signaling?.createVideoCall(receiverId, receiverName)
            if (callGen != sessionGeneration || isDisposing.get()) return@launch
            if (res is Resource.Success && res.data != null) {
                val session = res.data
                val callId = session.id
                CallSessionGuard.registerVideoCall(callId)
                _uiState.value = _uiState.value.copy(
                    callId = callId,
                    status = VideoCallStatus.OutgoingCalling(callId, receiverId, receiverName)
                )

                // Timeout after 35 seconds if not answered
                startTimeoutTimer(callId, receiverId)

                // Watch call status in RTDB
                observeCallSession(callId, receiverName)

                // Create WebRTC PeerConnection & Offer (ensuring local media tracks are added first)
                setupPeerConnection(isCaller = true, callId = callId, peerId = receiverId)
            } else {
                endCall(ServiceLocator.getString(R.string.call_video_initiate_failed))
            }
        }
    }

    /**
     * Receive and answer an incoming video call
     */
    fun acceptIncomingCall(context: Context, callId: String, callerId: String, callerName: String) {
        if (callId.isBlank() || CallSessionGuard.isAudioCallId(callId)) {
            Log.w(TAG, "Blocked acceptIncomingCall for invalid/audio callId=$callId")
            return
        }
        if (CallSessionGuard.isAudioCallActive() || CallSessionCoordinator.isActive()) {
            Log.w(TAG, "Blocked acceptIncomingCall: an audio call is active")
            return
        }
        if (isCallActive() && _uiState.value.callId == callId) {
            Log.d(TAG, "Video call $callId already active; skipping duplicate accept")
            return
        }
        resetStateJob?.cancel()
        val callGen = ++sessionGeneration
        isDisposing.set(false)
        resetPerCallSignalingState()
        initialize(context)
        CallSessionGuard.registerVideoCall(callId)
        acquireWakeLock(context)
        setCommunicationAudioMode(speakerOn = true)
        VideoCallService.startService(context, callerName)

        timeoutJob?.cancel()

        _uiState.value = VideoCallUiState(
            callId = callId,
            peerId = callerId,
            peerName = callerName,
            status = VideoCallStatus.Connecting(callId, callerName),
            isSpeakerOn = true,
            isLocalPreviewReady = _uiState.value.isLocalPreviewReady
        )

        managerScope.launch {
            if (callGen != sessionGeneration || isDisposing.get()) return@launch
            val uid = resolveCurrentUserId()
            if (uid.isNotBlank()) {
                signaling?.clearIncomingVideoCall(uid)
            }
            if (callGen != sessionGeneration || isDisposing.get()) return@launch
            signaling?.updateCallStatus(callId, "accepted")
            observeCallSession(callId, callerName)
            setupPeerConnection(isCaller = false, callId = callId, peerId = callerId)
        }
    }

    /**
     * Decline incoming video call
     */
    fun declineIncomingCall(context: Context, callId: String, callerId: String) {
        if (callId.isBlank() || CallSessionGuard.isAudioCallId(callId)) return
        initialize(context)
        managerScope.launch {
            signaling?.notifyDecline(callId, callerId)
            signaling?.clearIncomingVideoCall(resolveCurrentUserId())
            endCall(ServiceLocator.getString(R.string.call_declined_lowercase))
        }
    }

    private fun resolveCurrentUserId(): String {
        return FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: ServiceLocator.sessionManager.getUserId().orEmpty()
    }

    private fun resetPerCallSignalingState() {
        isRemoteDescriptionSet = false
        hasProcessedOffer = false
        hasProcessedAnswer = false
        synchronized(pendingRemoteCandidates) {
            pendingRemoteCandidates.clear()
        }
        synchronized(processedSignalingIds) {
            processedSignalingIds.clear()
        }
    }

    private fun onPeerConnectionConnected(callId: String) {
        if (isDisposing.get()) return
        timeoutJob?.cancel()
        managerScope.launch {
            signaling?.updateCallStatus(callId, "connected")
        }
        if (_uiState.value.status !is VideoCallStatus.Connected) {
            _uiState.value = _uiState.value.copy(
                status = VideoCallStatus.Connected(callId, _uiState.value.peerName),
                isReconnecting = false
            )
            startDurationTimer()
        } else if (_uiState.value.isReconnecting) {
            _uiState.value = _uiState.value.copy(isReconnecting = false)
        }
    }

    private fun setupPeerConnection(isCaller: Boolean, callId: String, peerId: String) {
        runOnRtc {
            if (isDisposing.get()) return@runOnRtc
            val factory = peerConnectionFactory ?: return@runOnRtc

            peerConnection?.let { stalePc ->
                peerConnection = null
                try { stalePc.close() } catch (_: Exception) {}
                try { stalePc.dispose() } catch (_: Exception) {}
            }

            val defaultStunServers = listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun3.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun4.l.google.com:19302").createIceServer()
            )

            val rtcConfig = PeerConnection.RTCConfiguration(defaultStunServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
            }

            peerConnection = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) {
                    try {
                        Log.d(TAG, "SignalingState: $state")
                    } catch (_: Throwable) {}
                }

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    try {
                        Log.d(TAG, "IceConnectionState: $state")
                        if (isDisposing.get()) return
                        when (state) {
                            PeerConnection.IceConnectionState.CONNECTED,
                            PeerConnection.IceConnectionState.COMPLETED -> onPeerConnectionConnected(callId)
                            PeerConnection.IceConnectionState.DISCONNECTED -> {
                                _uiState.value = _uiState.value.copy(
                                    isReconnecting = true,
                                    status = VideoCallStatus.Reconnecting(callId, _uiState.value.peerName)
                                )
                            }
                            PeerConnection.IceConnectionState.FAILED -> {
                                managerScope.launch { endCall(ServiceLocator.getString(R.string.call_connection_failed_sentence)) }
                            }
                            PeerConnection.IceConnectionState.CLOSED -> {
                                managerScope.launch { endCall(ServiceLocator.getString(R.string.call_closed)) }
                            }
                            else -> {}
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "onIceConnectionChange error: ${t.message}", t)
                    }
                }

                override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                    try {
                        Log.d(TAG, "PeerConnectionState: $newState")
                        if (isDisposing.get()) return
                        when (newState) {
                            PeerConnection.PeerConnectionState.CONNECTED -> onPeerConnectionConnected(callId)
                            PeerConnection.PeerConnectionState.DISCONNECTED -> {
                                _uiState.value = _uiState.value.copy(
                                    isReconnecting = true,
                                    status = VideoCallStatus.Reconnecting(callId, _uiState.value.peerName)
                                )
                            }
                            PeerConnection.PeerConnectionState.FAILED -> {
                                managerScope.launch { endCall(ServiceLocator.getString(R.string.call_connection_failed_sentence)) }
                            }
                            PeerConnection.PeerConnectionState.CLOSED -> {
                                managerScope.launch { endCall(ServiceLocator.getString(R.string.call_closed)) }
                            }
                            else -> {}
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "onConnectionChange error: ${t.message}", t)
                    }
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) {}

                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                    try {
                        Log.d(TAG, "IceGatheringState: $state")
                    } catch (_: Throwable) {}
                }

                override fun onIceCandidate(candidate: IceCandidate?) {
                    try {
                        if (isDisposing.get() || candidate == null || candidate.sdp.isNullOrBlank()) return
                        managerScope.launch {
                            val payload = JSONObject().apply {
                                put("sdpMid", candidate.sdpMid ?: "0")
                                put("sdpMLineIndex", candidate.sdpMLineIndex)
                                put("sdp", candidate.sdp)
                            }.toString()
                            signaling?.sendSignaling(callId, peerId, "ice_candidate", payload)
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "onIceCandidate error: ${t.message}", t)
                    }
                }

                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}

                override fun onAddStream(stream: MediaStream?) {
                    try {
                        if (isDisposing.get() || stream == null) return
                        Log.d(TAG, "onAddStream with ${stream.videoTracks.size} video tracks, ${stream.audioTracks.size} audio tracks")
                        if (stream.audioTracks.isNotEmpty()) {
                            val audioTrack = stream.audioTracks[0]
                            audioTrack.setEnabled(true)
                            remoteAudioTrack = audioTrack
                        }
                        if (stream.videoTracks.isNotEmpty()) {
                            val videoTrack = stream.videoTracks[0]
                            videoTrack.setEnabled(true)
                            remoteVideoTrack = videoTrack
                            val r = remoteRenderer
                            if (r != null) {
                                try { videoTrack.addSink(r) } catch (_: Throwable) {}
                            }
                            _uiState.value = _uiState.value.copy(hasRemoteVideo = true)
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "onAddStream error: ${t.message}", t)
                    }
                }

                override fun onRemoveStream(stream: MediaStream?) {
                    try {
                        _uiState.value = _uiState.value.copy(hasRemoteVideo = false)
                    } catch (_: Throwable) {}
                }

                override fun onDataChannel(channel: DataChannel?) {}

                override fun onRenegotiationNeeded() {}

                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                    try {
                        if (isDisposing.get()) return
                        val track = receiver?.track()
                        Log.d(TAG, "onAddTrack: kind=${track?.kind()}")
                        if (track is VideoTrack) {
                            track.setEnabled(true)
                            remoteVideoTrack = track
                            val r = remoteRenderer
                            if (r != null) {
                                try { track.addSink(r) } catch (_: Throwable) {}
                            }
                            _uiState.value = _uiState.value.copy(hasRemoteVideo = true)
                        } else if (track is AudioTrack) {
                            track.setEnabled(true)
                            remoteAudioTrack = track
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "onAddTrack error: ${t.message}", t)
                    }
                }

                override fun onTrack(transceiver: RtpTransceiver?) {
                    try {
                        if (isDisposing.get()) return
                        val track = transceiver?.receiver?.track()
                        if (track is VideoTrack) {
                            track.setEnabled(true)
                            remoteVideoTrack = track
                            val r = remoteRenderer
                            if (r != null) {
                                try { track.addSink(r) } catch (_: Throwable) {}
                            }
                            _uiState.value = _uiState.value.copy(hasRemoteVideo = true)
                        } else if (track is AudioTrack) {
                            track.setEnabled(true)
                            remoteAudioTrack = track
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "onTrack error: ${t.message}", t)
                    }
                }
            })

            // Ensure local audio + video tracks are initialized before adding to PeerConnection & creating SDP
            setupLocalMediaTracks()
            localAudioTrack?.let { peerConnection?.addTrack(it, listOf("ARDAMS")) }
            localVideoTrack?.let { peerConnection?.addTrack(it, listOf("ARDAMS")) }

            // Start listening to incoming signaling messages
            listenIncomingSignaling(callId)

            if (isCaller) {
                createOffer(callId, peerId)
            }
        }
    }

    private fun createOffer(callId: String, peerId: String) {
        val sdpConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }

        peerConnection?.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                try {
                    if (desc == null || isDisposing.get()) return
                    runOnRtc {
                        if (isDisposing.get()) return@runOnRtc
                        peerConnection?.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                try {
                                    managerScope.launch {
                                        val payload = JSONObject().apply {
                                            put("type", desc.type.canonicalForm())
                                            put("sdp", desc.description)
                                        }.toString()
                                        signaling?.sendSignaling(callId, peerId, "offer", payload)
                                    }
                                } catch (t: Throwable) {
                                    Log.e(TAG, "onSetSuccess offer error: ${t.message}", t)
                                }
                            }
                            override fun onCreateFailure(err: String?) { Log.e(TAG, "setLocalDescription failed: $err") }
                            override fun onSetFailure(err: String?) { Log.e(TAG, "setLocalDescription failed: $err") }
                        }, desc)
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "createOffer onCreateSuccess error: ${t.message}", t)
                }
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(err: String?) { Log.e(TAG, "createOffer failed: $err") }
            override fun onSetFailure(err: String?) {}
        }, sdpConstraints)
    }

    private fun createAnswer(callId: String, peerId: String) {
        val sdpConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }

        peerConnection?.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                try {
                    if (desc == null || isDisposing.get()) return
                    runOnRtc {
                        if (isDisposing.get()) return@runOnRtc
                        peerConnection?.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                try {
                                    managerScope.launch {
                                        val payload = JSONObject().apply {
                                            put("type", desc.type.canonicalForm())
                                            put("sdp", desc.description)
                                        }.toString()
                                        signaling?.sendSignaling(callId, peerId, "answer", payload)
                                    }
                                } catch (t: Throwable) {
                                    Log.e(TAG, "onSetSuccess answer error: ${t.message}", t)
                                }
                            }
                            override fun onCreateFailure(err: String?) { Log.e(TAG, "setLocalDescription answer failed: $err") }
                            override fun onSetFailure(err: String?) { Log.e(TAG, "setLocalDescription answer failed: $err") }
                        }, desc)
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "createAnswer onCreateSuccess error: ${t.message}", t)
                }
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(err: String?) { Log.e(TAG, "createAnswer failed: $err") }
            override fun onSetFailure(err: String?) {}
        }, sdpConstraints)
    }

    private fun listenIncomingSignaling(callId: String) {
        val uid = resolveCurrentUserId()
        signalingJob?.cancel()
        signalingJob = managerScope.launch {
            signaling?.listenSignaling(callId, uid)
                ?.catch { e -> Log.w(TAG, "Video signaling stream closed for $callId: ${e.message}") }
                ?.collect { msg ->
                    val id = msg.id
                    val isFresh = if (id == null) {
                        true
                    } else {
                        synchronized(processedSignalingIds) { processedSignalingIds.add(id) }
                    }
                    if (isFresh) {
                        handleSignalingMessage(msg)
                    }
                }
        }
    }

    private fun handleSignalingMessage(msg: CallSignalingMessage) {
        runOnRtc {
            if (isDisposing.get()) return@runOnRtc
            val activeCallId = _uiState.value.callId
            if (activeCallId.isNotBlank() && msg.callId != activeCallId) return@runOnRtc
            try {
                when (msg.type) {
                    "offer" -> {
                        val pc = peerConnection
                        if (pc == null || pc.signalingState() == PeerConnection.SignalingState.CLOSED) {
                            Log.w(TAG, "Ignoring offer: PeerConnection is null or closed")
                            return@runOnRtc
                        }
                        if (hasProcessedOffer || isRemoteDescriptionSet || pc.signalingState() != PeerConnection.SignalingState.STABLE) {
                            Log.w(TAG, "Ignoring duplicate/out-of-state offer: state=${pc.signalingState()}")
                            return@runOnRtc
                        }
                        val json = JSONObject(msg.payload)
                        val sdpString = json.optString("sdp")
                        if (sdpString.isBlank()) return@runOnRtc
                        hasProcessedOffer = true
                        timeoutJob?.cancel()
                        val desc = SessionDescription(SessionDescription.Type.OFFER, sdpString)

                        pc.setRemoteDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                runOnRtc {
                                    try {
                                        if (isDisposing.get()) return@runOnRtc
                                        isRemoteDescriptionSet = true
                                        drainPendingCandidates()
                                        createAnswer(msg.callId, msg.senderId)
                                    } catch (t: Throwable) {
                                        Log.e(TAG, "offer post-set error: ${t.message}", t)
                                    }
                                }
                            }
                            override fun onCreateFailure(err: String?) {}
                            override fun onSetFailure(err: String?) {
                                hasProcessedOffer = false
                                Log.e(TAG, "setRemoteDescription(offer) error: $err")
                            }
                        }, desc)
                    }
                    "answer" -> {
                        val pc = peerConnection
                        if (pc == null || pc.signalingState() == PeerConnection.SignalingState.CLOSED) {
                            Log.w(TAG, "Ignoring answer: PeerConnection is null or closed")
                            return@runOnRtc
                        }
                        if (hasProcessedAnswer || isRemoteDescriptionSet || pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                            Log.w(TAG, "Ignoring duplicate/out-of-state answer: state=${pc.signalingState()}")
                            return@runOnRtc
                        }
                        val json = JSONObject(msg.payload)
                        val sdpString = json.optString("sdp")
                        if (sdpString.isBlank()) return@runOnRtc
                        hasProcessedAnswer = true
                        timeoutJob?.cancel()
                        val desc = SessionDescription(SessionDescription.Type.ANSWER, sdpString)

                        pc.setRemoteDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                runOnRtc {
                                    try {
                                        if (isDisposing.get()) return@runOnRtc
                                        isRemoteDescriptionSet = true
                                        drainPendingCandidates()
                                    } catch (t: Throwable) {
                                        Log.e(TAG, "answer post-set error: ${t.message}", t)
                                    }
                                }
                            }
                            override fun onCreateFailure(err: String?) {}
                            override fun onSetFailure(err: String?) {
                                hasProcessedAnswer = false
                                Log.e(TAG, "setRemoteDescription(answer) error: $err")
                            }
                        }, desc)
                    }
                    "ice_candidate" -> {
                        val json = JSONObject(msg.payload)
                        val sdpStr = json.optString("sdp")
                        if (sdpStr.isNotBlank()) {
                            val candidate = IceCandidate(
                                json.optString("sdpMid").ifBlank { "0" },
                                json.optInt("sdpMLineIndex", 0).coerceAtLeast(0),
                                sdpStr
                            )
                            val pc = peerConnection
                            if (pc != null && pc.signalingState() == PeerConnection.SignalingState.CLOSED) {
                                return@runOnRtc
                            }
                            if (isRemoteDescriptionSet && pc != null) {
                                pc.addIceCandidate(candidate)
                            } else {
                                synchronized(pendingRemoteCandidates) {
                                    if (pendingRemoteCandidates.size < 100) {
                                        pendingRemoteCandidates.add(candidate)
                                    }
                                }
                            }
                        }
                    }
                    "bye" -> {
                        val fallbackEndedByPeer = ServiceLocator.getString(R.string.call_ended_by_peer)
                        val reason = try {
                            JSONObject(msg.payload).optString("reason", fallbackEndedByPeer)
                        } catch (_: Exception) { fallbackEndedByPeer }
                        endCall(reason)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "handleSignalingMessage error: ${e.message}", e)
            }
        }
    }

    private fun drainPendingCandidates() {
        val pc = peerConnection
        if (!isRemoteDescriptionSet || pc == null || pc.signalingState() == PeerConnection.SignalingState.CLOSED) return
        val toApply: List<IceCandidate>
        synchronized(pendingRemoteCandidates) {
            if (pendingRemoteCandidates.isEmpty()) return
            toApply = ArrayList(pendingRemoteCandidates)
            pendingRemoteCandidates.clear()
        }
        for (candidate in toApply) {
            try {
                pc.addIceCandidate(candidate)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to apply queued video ICE candidate: ${t.message}")
            }
        }
    }

    private fun observeCallSession(callId: String, peerName: String) {
        sessionWatchJob?.cancel()
        sessionWatchJob = managerScope.launch {
            signaling?.listenCallSession(callId)
                ?.catch { e -> Log.w(TAG, "Video call session listener closed for $callId: ${e.message}") }
                ?.collect { session ->
                    if (session == null) return@collect

                    when (session.status) {
                        "ringing" -> {
                            Log.d(TAG, "Video call $callId ringing on peer device")
                        }
                        "accepted", "connecting" -> {
                            timeoutJob?.cancel()
                            if (_uiState.value.status is VideoCallStatus.OutgoingCalling) {
                                _uiState.value = _uiState.value.copy(
                                    status = VideoCallStatus.Connecting(callId, peerName)
                                )
                            }
                        }
                        "declined" -> endCall(ServiceLocator.getString(R.string.call_declined_by_peer, peerName))
                        "busy" -> endCall(ServiceLocator.getString(R.string.call_peer_busy, peerName))
                        "missed" -> endCall(ServiceLocator.getString(R.string.call_no_answer_sentence))
                        "failed" -> endCall(session.endReason ?: ServiceLocator.getString(R.string.call_connection_failed_sentence))
                        "ended" -> endCall(session.endReason ?: ServiceLocator.getString(R.string.call_ended_sentence))
                        "connected" -> {
                            timeoutJob?.cancel()
                            if (_uiState.value.status !is VideoCallStatus.Connected) {
                                _uiState.value = _uiState.value.copy(
                                    status = VideoCallStatus.Connected(callId, peerName),
                                    isReconnecting = false
                                )
                                startDurationTimer()
                            }
                        }
                    }
                }
        }
    }

    private fun startTimeoutTimer(callId: String, receiverId: String) {
        timeoutJob?.cancel()
        timeoutJob = managerScope.launch {
            delay(35000)
            if (_uiState.value.status is VideoCallStatus.OutgoingCalling) {
                val noAnswer = ServiceLocator.getString(R.string.call_no_answer_sentence)
                signaling?.updateCallStatus(callId, "ended", noAnswer)
                signaling?.sendSignaling(callId, receiverId, "bye", "{\"reason\":\"timeout\"}")
                endCall(noAnswer)
            }
        }
    }

    private fun startDurationTimer() {
        timerJob?.cancel()
        timerJob = managerScope.launch {
            var seconds = 0
            while (isActive) {
                delay(1000)
                seconds++
                val mins = seconds / 60
                val secs = seconds % 60
                val formatted = ServiceLocator.getString(R.string.common_duration_mm_ss, mins, secs)
                _uiState.value = _uiState.value.copy(
                    durationSeconds = seconds,
                    formattedDuration = formatted
                )
            }
        }
    }

    /**
     * Mute / Unmute local microphone
     */
    fun toggleMute() {
        val currentMuted = _uiState.value.isMicMuted
        val newMuted = !currentMuted
        _uiState.value = _uiState.value.copy(isMicMuted = newMuted)
        runOnRtc {
            if (isDisposing.get()) return@runOnRtc
            try {
                localAudioTrack?.setEnabled(!newMuted)
            } catch (t: Throwable) {
                Log.w(TAG, "toggleMute failed safely: ${t.message}")
            }
        }
    }

    /**
     * Enable / Disable local camera capture
     */
    fun toggleCamera() {
        val currentEnabled = _uiState.value.isCameraEnabled
        val newEnabled = !currentEnabled
        _uiState.value = _uiState.value.copy(isCameraEnabled = newEnabled)
        runOnRtc {
            if (isDisposing.get()) return@runOnRtc
            try {
                localVideoTrack?.setEnabled(newEnabled)
            } catch (t: Throwable) {
                Log.w(TAG, "toggleCamera failed safely: ${t.message}")
            }
        }
    }

    /**
     * Flip camera front <-> back
     */
    fun switchCamera() {
        runOnRtc {
            if (isDisposing.get()) return@runOnRtc
            try {
                videoCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                    override fun onCameraSwitchDone(isFront: Boolean) {
                        _uiState.value = _uiState.value.copy(isFrontCamera = isFront)
                        try {
                            localRenderer?.setMirror(isFront)
                        } catch (_: Throwable) {}
                    }

                    override fun onCameraSwitchError(errorDescription: String?) {
                        Log.w(TAG, "Failed to switch camera: $errorDescription")
                    }
                })
            } catch (t: Throwable) {
                Log.w(TAG, "switchCamera failed safely: ${t.message}")
            }
        }
    }

    /**
     * Toggle Speakerphone / Earpiece
     */
    fun toggleSpeaker() {
        val current = _uiState.value.isSpeakerOn
        val newSpeaker = !current
        setCommunicationAudioMode(speakerOn = newSpeaker)
        _uiState.value = _uiState.value.copy(isSpeakerOn = newSpeaker)
    }

    private fun setCommunicationAudioMode(speakerOn: Boolean) {
        val am = audioManager ?: return
        try {
            if (savedAudioMode == null) {
                savedAudioMode = am.mode
                savedIsSpeakerOn = am.isSpeakerphoneOn
            }
            if (audioFocusRequest == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build()
                audioFocusRequest?.let { am.requestAudioFocus(it) }
            }
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = speakerOn
        } catch (e: Exception) {
            Log.w(TAG, "Error configuring audioManager: ${e.message}")
        }
    }

    private fun restoreAudioState() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            }
            audioFocusRequest = null
            am.mode = savedAudioMode ?: AudioManager.MODE_NORMAL
            am.isSpeakerphoneOn = savedIsSpeakerOn ?: false
            savedAudioMode = null
            savedIsSpeakerOn = null
        } catch (_: Exception) {}
    }

    private fun acquireWakeLock(context: Context) {
        try {
            if (wakeLock == null) {
                val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "OpenChat:VideoCallWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                    acquire(60 * 60 * 1000L) // 1 hour safety limit
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock acquire error: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
            wakeLock = null
        } catch (_: Exception) {}
    }

    /**
     * Terminates the current call session, cleans up WebRTC tracks, releases camera and mic
     */
    fun endCall(reason: String = "") {
        if (!isDisposing.compareAndSet(false, true)) return
        val endGen = ++sessionGeneration
        val effectiveReason = reason.ifBlank { ServiceLocator.getString(R.string.call_ended_sentence) }

        val state = _uiState.value
        val callId = state.callId
        val peerId = state.peerId
        val duration = state.durationSeconds

        timerJob?.cancel()
        timeoutJob?.cancel()
        signalingJob?.cancel()
        sessionWatchJob?.cancel()

        managerScope.launch {
            if (callId.isNotBlank()) {
                signaling?.updateCallStatus(callId, "ended", effectiveReason, duration)
                if (peerId.isNotBlank()) {
                    val byePayload = JSONObject().put("reason", effectiveReason).toString()
                    signaling?.sendSignaling(callId, peerId, "bye", byePayload)
                }
                signaling?.clearIncomingCall(resolveCurrentUserId())
            }
        }

        appContext?.let { ctx ->
            VideoCallService.stopService(ctx)
        }

        detachRenderers()

        runOnRtc {
            try {
                val unattachedVideoTrack = localVideoTrack
                val unattachedAudioTrack = localAudioTrack
                try { localVideoTrack?.setEnabled(false) } catch (_: Exception) {}
                try { remoteVideoTrack?.setEnabled(false) } catch (_: Exception) {}
                try { localAudioTrack?.setEnabled(false) } catch (_: Exception) {}
                localVideoTrack = null
                remoteVideoTrack = null
                localAudioTrack = null
                remoteAudioTrack = null

                val pcToDispose = peerConnection
                peerConnection = null
                if (pcToDispose != null) {
                    try { pcToDispose.close() } catch (_: Exception) {}
                    try { Thread.sleep(50) } catch (_: InterruptedException) {}
                    try { pcToDispose.dispose() } catch (_: Exception) {}
                } else {
                    try { unattachedVideoTrack?.dispose() } catch (_: Exception) {}
                    try { unattachedAudioTrack?.dispose() } catch (_: Exception) {}
                }

                try {
                    surfaceTextureHelper?.stopListening()
                } catch (_: Exception) {}

                try {
                    videoCapturer?.stopCapture()
                    videoCapturer?.dispose()
                } catch (_: Exception) {}
                videoCapturer = null

                try {
                    surfaceTextureHelper?.dispose()
                } catch (_: Exception) {}
                surfaceTextureHelper = null

                try {
                    videoSource?.dispose()
                } catch (_: Exception) {}
                videoSource = null

                try {
                    audioSource?.dispose()
                } catch (_: Exception) {}
                audioSource = null

                if (endGen == sessionGeneration) {
                    resetPerCallSignalingState()
                }
            } finally {
                isDisposing.set(false)
            }
        }

        restoreAudioState()
        releaseWakeLock()

        if (CallSessionGuard.isVideoCallActive()) {
            CallSessionGuard.unregisterCall(null)
        }

        _uiState.value = _uiState.value.copy(
            status = VideoCallStatus.Ended(effectiveReason),
            hasRemoteVideo = false
        )

        resetStateJob?.cancel()
        resetStateJob = managerScope.launch {
            delay(1500)
            if (endGen == sessionGeneration && _uiState.value.status is VideoCallStatus.Ended) {
                _uiState.value = VideoCallUiState()
            }
        }
    }
}
