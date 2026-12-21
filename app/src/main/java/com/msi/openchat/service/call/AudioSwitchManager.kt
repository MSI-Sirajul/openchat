package com.msi.openchat.service.call

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Represents the active voice/media route for calls, voice recording, and playback.
 */
enum class AudioRoute {
    BLUETOOTH,
    WIRED_HEADSET,
    EARPIECE,
    SPEAKER
}

data class AudioDeviceSnapshot(
    val availableRoutes: List<AudioRoute> = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
    val activeRoute: AudioRoute = AudioRoute.EARPIECE,
    val activeDeviceName: String? = null,
    val hasBluetoothMic: Boolean = false,
    val hasWiredMic: Boolean = false
)

/**
 * Unified, hot-plug-aware audio routing manager shared across Audio Calls, Video Calls,
 * Voice Recorder, and Audio Playback.
 *
 * Capabilities:
 * - Detects connected Bluetooth earbuds/headsets (SCO/HFP, BLE Audio, A2DP) and wired/USB headsets.
 * - Automatically routes call audio AND microphone capture to Bluetooth or wired headset at call start
 *   and whenever a headset/earbuds connects mid-call.
 * - Falls back cleanly on disconnect (prefers remaining external device, else user speaker preference
 *   or default route).
 * - Uses API 31+ `setCommunicationDevice()` when available and falls back to legacy SCO / speaker APIs
 *   on API 25-30.
 * - Guards API 31+ `BLUETOOTH_CONNECT` runtime permission safely.
 */
class AudioSwitchManager(
    context: Context,
    private val defaultToSpeaker: Boolean = false,
    private val onRouteChanged: ((AudioDeviceSnapshot) -> Unit)? = null
) {
    private val tag = "AudioSwitchManager"
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var savedAudioMode = AudioManager.MODE_NORMAL
    private var savedIsSpeakerOn = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isCallAudioActive = false
    private var userPreferredRoute: AudioRoute? = null
    private var scoActive = false
    private var knownExternalRoutes: Set<AudioRoute> = emptySet()

    private val _routeSnapshot = MutableStateFlow(
        AudioDeviceSnapshot(
            availableRoutes = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            activeRoute = if (defaultToSpeaker) AudioRoute.SPEAKER else AudioRoute.EARPIECE
        )
    )
    val routeSnapshot: StateFlow<AudioDeviceSnapshot> = _routeSnapshot.asStateFlow()

    val activeRoute: AudioRoute
        get() = _routeSnapshot.value.activeRoute

    private var deviceCallbackRegistered = false
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (!isCallAudioActive) return
            handleDevicesChanged(reason = "added")
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (!isCallAudioActive) return
            handleDevicesChanged(reason = "removed")
        }
    }

    private var legacyReceiverRegistered = false
    private val legacyRouteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!isCallAudioActive) return
            when (intent?.action) {
                Intent.ACTION_HEADSET_PLUG -> handleDevicesChanged(reason = "headset_plug")
                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                    val state = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_ERROR
                    )
                    scoActive = (state == AudioManager.SCO_AUDIO_STATE_CONNECTED)
                    handleDevicesChanged(reason = "sco_state_$state")
                }
            }
        }
    }

    fun startCallAudio(preferSpeakerDefault: Boolean = defaultToSpeaker) {
        try {
            val am = audioManager ?: return
            if (!isCallAudioActive) {
                savedAudioMode = am.mode
                @Suppress("DEPRECATION")
                savedIsSpeakerOn = am.isSpeakerphoneOn
                isCallAudioActive = true
            }
            userPreferredRoute = null

            am.mode = AudioManager.MODE_IN_COMMUNICATION

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val playbackAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(playbackAttributes)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener { /* Keep call audio active; UI handles transient focus loss gracefully */ }
                    .build()

                audioFocusRequest = focusRequest
                am.requestAudioFocus(focusRequest)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }

            registerRouteObservers(am)

            val available = queryAvailableRoutes(am)
            knownExternalRoutes = available.filter { it == AudioRoute.BLUETOOTH || it == AudioRoute.WIRED_HEADSET }.toSet()
            val initialRoute = resolveInitialRoute(available, preferSpeakerDefault)
            applyRouteInternal(am, initialRoute, available)
        } catch (t: Throwable) {
            Log.w(tag, "Failed to configure call audio focus/routing: ${t.message}")
        }
    }

    fun refreshRoutes() {
        val am = audioManager ?: return
        val available = queryAvailableRoutes(am)
        val current = _routeSnapshot.value.activeRoute
        val target = resolveRouteAfterChange(
            previousExternalRoutes = knownExternalRoutes,
            availableRoutes = available,
            currentRoute = current,
            userPreferredRoute = userPreferredRoute,
            defaultToSpeaker = defaultToSpeaker
        )
        knownExternalRoutes = available.filter { it == AudioRoute.BLUETOOTH || it == AudioRoute.WIRED_HEADSET }.toSet()
        if (isCallAudioActive) {
            applyRouteInternal(am, target, available)
        } else {
            publishSnapshot(am, target, available)
        }
    }

    fun cycleAudioRoute(): AudioRoute {
        val am = audioManager
        val available = if (am != null) queryAvailableRoutes(am) else _routeSnapshot.value.availableRoutes
        val next = computeNextRoute(available, _routeSnapshot.value.activeRoute)
        selectAudioRoute(next)
        return next
    }

    fun selectAudioRoute(route: AudioRoute): AudioRoute {
        val am = audioManager ?: return _routeSnapshot.value.activeRoute
        val available = queryAvailableRoutes(am)
        val effective = if (route in available) route else resolveInitialRoute(available, defaultToSpeaker)
        userPreferredRoute = effective
        applyRouteInternal(am, effective, available)
        return effective
    }

    fun setSpeakerphoneOn(on: Boolean) {
        selectAudioRoute(if (on) AudioRoute.SPEAKER else {
            val am = audioManager
            val available = if (am != null) queryAvailableRoutes(am) else emptyList()
            when {
                AudioRoute.BLUETOOTH in available -> AudioRoute.BLUETOOTH
                AudioRoute.WIRED_HEADSET in available -> AudioRoute.WIRED_HEADSET
                else -> AudioRoute.EARPIECE
            }
        })
    }

    fun isSpeakerphoneOn(): Boolean = _routeSnapshot.value.activeRoute == AudioRoute.SPEAKER

    fun setMicrophoneMute(muted: Boolean) {
        try {
            audioManager?.isMicrophoneMute = muted
        } catch (t: Throwable) {
            Log.w(tag, "Failed to set mic mute: ${t.message}")
        }
    }

    fun isMicrophoneMuted(): Boolean = try {
        audioManager?.isMicrophoneMute ?: false
    } catch (_: Throwable) {
        false
    }

    fun stopCallAudio() {
        try {
            isCallAudioActive = false
            userPreferredRoute = null
            val am = audioManager ?: return
            unregisterRouteObservers(am)
            stopLegacyBluetoothSco(am)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    am.clearCommunicationDevice()
                } catch (t: Throwable) {
                    Log.w(tag, "clearCommunicationDevice warning: ${t.message}")
                }
            }
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = savedIsSpeakerOn
            am.isMicrophoneMute = false
            am.mode = savedAudioMode

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
            knownExternalRoutes = emptySet()
            _routeSnapshot.value = AudioDeviceSnapshot(
                availableRoutes = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
                activeRoute = if (defaultToSpeaker) AudioRoute.SPEAKER else AudioRoute.EARPIECE
            )
        } catch (t: Throwable) {
            Log.w(tag, "Failed to restore audio settings: ${t.message}")
        }
    }

    private fun handleDevicesChanged(reason: String) {
        mainHandler.post {
            if (!isCallAudioActive) return@post
            val am = audioManager ?: return@post
            val available = queryAvailableRoutes(am)
            val newExternals = available.filter { it == AudioRoute.BLUETOOTH || it == AudioRoute.WIRED_HEADSET }.toSet()
            val target = resolveRouteAfterChange(
                previousExternalRoutes = knownExternalRoutes,
                availableRoutes = available,
                currentRoute = _routeSnapshot.value.activeRoute,
                userPreferredRoute = userPreferredRoute,
                defaultToSpeaker = defaultToSpeaker
            )
            // If an external headset just connected mid-call, clear old manual speaker override so audio transfers automatically!
            if ((newExternals - knownExternalRoutes).isNotEmpty()) {
                userPreferredRoute = null
            }
            knownExternalRoutes = newExternals
            Log.i(tag, "Audio devices changed ($reason): available=$available -> target=$target")
            applyRouteInternal(am, target, available)
        }
    }

    private fun registerRouteObservers(am: AudioManager) {
        if (!deviceCallbackRegistered) {
            try {
                am.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
                deviceCallbackRegistered = true
            } catch (t: Throwable) {
                Log.w(tag, "registerAudioDeviceCallback warning: ${t.message}")
            }
        }
        if (!legacyReceiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_HEADSET_PLUG)
                    addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                }
                ContextCompat.registerReceiver(
                    appContext,
                    legacyRouteReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                legacyReceiverRegistered = true
            } catch (t: Throwable) {
                Log.w(tag, "register legacy route receiver warning: ${t.message}")
            }
        }
    }

    private fun unregisterRouteObservers(am: AudioManager) {
        if (deviceCallbackRegistered) {
            try {
                am.unregisterAudioDeviceCallback(audioDeviceCallback)
            } catch (_: Throwable) {}
            deviceCallbackRegistered = false
        }
        if (legacyReceiverRegistered) {
            try {
                appContext.unregisterReceiver(legacyRouteReceiver)
            } catch (_: Throwable) {}
            legacyReceiverRegistered = false
        }
    }

    private fun applyRouteInternal(am: AudioManager, route: AudioRoute, available: List<AudioRoute>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            applyCommunicationDeviceApi31(am, route)
        } else {
            applyLegacyRoute(am, route)
        }
        publishSnapshot(am, route, available)
    }

    @SuppressLint("NewApi")
    private fun applyCommunicationDeviceApi31(am: AudioManager, route: AudioRoute) {
        try {
            if (route == AudioRoute.BLUETOOTH && !hasBluetoothConnectPermission(appContext)) {
                Log.w(tag, "Missing BLUETOOTH_CONNECT permission; falling back to legacy route handling")
                applyLegacyRoute(am, route)
                return
            }
            val devices = am.availableCommunicationDevices
            val targetDevice = when (route) {
                AudioRoute.BLUETOOTH -> devices.firstOrNull { isBluetoothCommType(it.type) }
                AudioRoute.WIRED_HEADSET -> devices.firstOrNull { isWiredHeadsetType(it.type) }
                AudioRoute.SPEAKER -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                AudioRoute.EARPIECE -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            }
            if (targetDevice != null) {
                val ok = am.setCommunicationDevice(targetDevice)
                if (!ok) {
                    Log.w(tag, "setCommunicationDevice returned false for route=$route (${targetDevice.productName})")
                    applyLegacyRoute(am, route)
                }
            } else {
                am.clearCommunicationDevice()
                applyLegacyRoute(am, route)
            }
        } catch (se: SecurityException) {
            Log.w(tag, "SecurityException setting communication device: ${se.message}")
            applyLegacyRoute(am, route)
        } catch (t: Throwable) {
            Log.w(tag, "Error setting communication device: ${t.message}")
            applyLegacyRoute(am, route)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLegacyRoute(am: AudioManager, route: AudioRoute) {
        try {
            when (route) {
                AudioRoute.BLUETOOTH -> {
                    am.isSpeakerphoneOn = false
                    startLegacyBluetoothSco(am)
                }
                AudioRoute.WIRED_HEADSET -> {
                    stopLegacyBluetoothSco(am)
                    am.isSpeakerphoneOn = false
                }
                AudioRoute.SPEAKER -> {
                    stopLegacyBluetoothSco(am)
                    am.isSpeakerphoneOn = true
                }
                AudioRoute.EARPIECE -> {
                    stopLegacyBluetoothSco(am)
                    am.isSpeakerphoneOn = false
                }
            }
        } catch (t: Throwable) {
            Log.w(tag, "Legacy audio routing failed for $route: ${t.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun startLegacyBluetoothSco(am: AudioManager) {
        if (!hasBluetoothConnectPermission(appContext)) return
        try {
            if (!am.isBluetoothScoOn) {
                am.isBluetoothScoOn = true
                am.startBluetoothSco()
                scoActive = true
            }
        } catch (t: Throwable) {
            Log.w(tag, "startBluetoothSco warning: ${t.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun stopLegacyBluetoothSco(am: AudioManager) {
        try {
            if (scoActive || am.isBluetoothScoOn) {
                am.stopBluetoothSco()
                am.isBluetoothScoOn = false
                scoActive = false
            }
        } catch (_: Throwable) {}
    }

    private fun queryAvailableRoutes(am: AudioManager): List<AudioRoute> {
        val routes = LinkedHashSet<AudioRoute>()
        val hasBt = hasConnectedBluetoothOutput(appContext, am)
        val hasWired = hasConnectedWiredOutput(am)
        if (hasBt) routes.add(AudioRoute.BLUETOOTH)
        if (hasWired) routes.add(AudioRoute.WIRED_HEADSET)

        val hasEarpiece = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
        } catch (_: Throwable) {
            true
        }
        if (hasEarpiece) {
            routes.add(AudioRoute.EARPIECE)
        }
        routes.add(AudioRoute.SPEAKER)
        return routes.toList()
    }

    private fun publishSnapshot(am: AudioManager, active: AudioRoute, available: List<AudioRoute>) {
        val deviceName = when (active) {
            AudioRoute.BLUETOOTH -> findBluetoothDeviceName(appContext, am)
            AudioRoute.WIRED_HEADSET -> findWiredDeviceName(am)
            else -> null
        }
        val snapshot = AudioDeviceSnapshot(
            availableRoutes = available,
            activeRoute = active,
            activeDeviceName = deviceName,
            hasBluetoothMic = resolvePreferredInputDevice(appContext)?.let { isBluetoothInputType(it.type) } == true,
            hasWiredMic = resolvePreferredInputDevice(appContext)?.let { isWiredInputType(it.type) } == true
        )
        _routeSnapshot.value = snapshot
        onRouteChanged?.invoke(snapshot)
    }

    companion object {
        fun hasBluetoothConnectPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        /**
         * Auto-select priority at call start:
         * Bluetooth > Wired/USB Headset > Default (Speaker for video calls, Earpiece for audio calls).
         */
        fun resolveInitialRoute(
            availableRoutes: List<AudioRoute>,
            defaultToSpeaker: Boolean
        ): AudioRoute {
            return when {
                AudioRoute.BLUETOOTH in availableRoutes -> AudioRoute.BLUETOOTH
                AudioRoute.WIRED_HEADSET in availableRoutes -> AudioRoute.WIRED_HEADSET
                defaultToSpeaker && AudioRoute.SPEAKER in availableRoutes -> AudioRoute.SPEAKER
                AudioRoute.EARPIECE in availableRoutes -> AudioRoute.EARPIECE
                else -> availableRoutes.firstOrNull() ?: AudioRoute.SPEAKER
            }
        }

        /**
         * Resolves route after a device plug/unplug event:
         * 1. If a NEW external device (Bluetooth or wired headset) just connected, auto-transfer to it.
         * 2. If the current/user-chosen route is still available, keep it.
         * 3. Otherwise fall back cleanly by priority (Bluetooth > Wired Headset > default).
         */
        fun resolveRouteAfterChange(
            previousExternalRoutes: Set<AudioRoute>,
            availableRoutes: List<AudioRoute>,
            currentRoute: AudioRoute,
            userPreferredRoute: AudioRoute?,
            defaultToSpeaker: Boolean
        ): AudioRoute {
            val currentExternals = availableRoutes.filter { it == AudioRoute.BLUETOOTH || it == AudioRoute.WIRED_HEADSET }.toSet()
            val newlyConnected = currentExternals - previousExternalRoutes
            if (AudioRoute.BLUETOOTH in newlyConnected) return AudioRoute.BLUETOOTH
            if (AudioRoute.WIRED_HEADSET in newlyConnected) return AudioRoute.WIRED_HEADSET

            if (userPreferredRoute != null && userPreferredRoute in availableRoutes) {
                return userPreferredRoute
            }
            if (currentRoute in availableRoutes) {
                return currentRoute
            }
            return resolveInitialRoute(availableRoutes, defaultToSpeaker)
        }

        /**
         * Deterministic tap-to-cycle order across all currently available audio routes:
         * BLUETOOTH -> WIRED_HEADSET -> SPEAKER -> EARPIECE -> (loop)
         */
        fun computeNextRoute(availableRoutes: List<AudioRoute>, currentRoute: AudioRoute): AudioRoute {
            val ordered = listOf(
                AudioRoute.BLUETOOTH,
                AudioRoute.WIRED_HEADSET,
                AudioRoute.SPEAKER,
                AudioRoute.EARPIECE
            ).filter { it in availableRoutes }
            if (ordered.isEmpty()) return AudioRoute.SPEAKER
            val idx = ordered.indexOf(currentRoute)
            return if (idx == -1) ordered.first() else ordered[(idx + 1) % ordered.size]
        }

        private fun isBluetoothCommType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        private fun isBluetoothOutputType(type: Int): Boolean {
            return isBluetoothCommType(type) ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }

        private fun isBluetoothInputType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        private fun isWiredHeadsetType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET)
        }

        private fun isWiredInputType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET)
        }

        @Suppress("DEPRECATION")
        fun hasConnectedBluetoothOutput(context: Context, audioManager: AudioManager): Boolean {
            if (!hasBluetoothConnectPermission(context)) return false
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val commHasBt = audioManager.availableCommunicationDevices.any { isBluetoothCommType(it.type) }
                    if (commHasBt) return true
                }
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isBluetoothOutputType(it.type) } ||
                    audioManager.isBluetoothScoOn ||
                    audioManager.isBluetoothA2dpOn
            } catch (_: Throwable) {
                false
            }
        }

        @Suppress("DEPRECATION")
        fun hasConnectedWiredOutput(audioManager: AudioManager): Boolean {
            return try {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isWiredHeadsetType(it.type) } ||
                    audioManager.isWiredHeadsetOn
            } catch (_: Throwable) {
                false
            }
        }

        private fun findBluetoothDeviceName(context: Context, audioManager: AudioManager): String? {
            if (!hasBluetoothConnectPermission(context)) return null
            return try {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { isBluetoothOutputType(it.type) }
                    ?.productName?.toString()?.takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                null
            }
        }

        private fun findWiredDeviceName(audioManager: AudioManager): String? {
            return try {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { isWiredHeadsetType(it.type) }
                    ?.productName?.toString()?.takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * Resolves the best microphone input device for voice recording (prefers Bluetooth headset mic,
         * then wired/USB headset mic, else null so Android uses built-in mic).
         */
        fun resolvePreferredInputDevice(context: Context): AudioDeviceInfo? {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
            return try {
                val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
                if (hasBluetoothConnectPermission(context)) {
                    inputs.firstOrNull { isBluetoothInputType(it.type) }
                        ?: inputs.firstOrNull { isWiredInputType(it.type) }
                } else {
                    inputs.firstOrNull { isWiredInputType(it.type) }
                }
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * Resolves the best audio output device for voice/media playback (prefers Bluetooth,
         * then wired/USB headphones/headset, else null for system default).
         */
        fun resolvePreferredOutputDevice(context: Context): AudioDeviceInfo? {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
            return try {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                if (hasBluetoothConnectPermission(context)) {
                    outputs.firstOrNull { isBluetoothOutputType(it.type) }
                        ?: outputs.firstOrNull { isWiredHeadsetType(it.type) }
                } else {
                    outputs.firstOrNull { isWiredHeadsetType(it.type) }
                }
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * Registers a receiver for `ACTION_AUDIO_BECOMING_NOISY` so playback pauses cleanly when
         * Bluetooth earbuds or wired headphones disconnect mid-playback.
         */
        fun registerBecomingNoisyReceiver(
            context: Context,
            onBecomingNoisy: () -> Unit
        ): BroadcastReceiver? {
            return try {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                            onBecomingNoisy()
                        }
                    }
                }
                val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                ContextCompat.registerReceiver(
                    context.applicationContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                receiver
            } catch (_: Throwable) {
                null
            }
        }

        fun unregisterReceiverSafely(context: Context, receiver: BroadcastReceiver?) {
            if (receiver == null) return
            try {
                context.applicationContext.unregisterReceiver(receiver)
            } catch (_: Throwable) {}
        }

        /**
         * Starts/stops Bluetooth SCO capture around MediaRecorder sessions when a Bluetooth mic is present.
         */
        @Suppress("DEPRECATION")
        fun setBluetoothMicCaptureEnabled(context: Context, enabled: Boolean) {
            if (!hasBluetoothConnectPermission(context)) return
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            try {
                if (enabled) {
                    val hasBtInput = am.getDevices(AudioManager.GET_DEVICES_INPUTS).any { isBluetoothInputType(it.type) }
                    if (!hasBtInput) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val btDev = am.availableCommunicationDevices.firstOrNull { isBluetoothCommType(it.type) }
                        if (btDev != null) {
                            am.setCommunicationDevice(btDev)
                        }
                    } else if (!am.isBluetoothScoOn) {
                        am.isBluetoothScoOn = true
                        am.startBluetoothSco()
                    }
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        am.clearCommunicationDevice()
                    } else if (am.isBluetoothScoOn) {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                    }
                }
            } catch (t: Throwable) {
                Log.w("AudioSwitchManager", "setBluetoothMicCaptureEnabled($enabled) warning: ${t.message}")
            }
        }
    }
}
