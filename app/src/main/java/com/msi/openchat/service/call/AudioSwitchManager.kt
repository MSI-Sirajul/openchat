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
import com.msi.openchat.core.audio.AudioDeviceModel
import com.msi.openchat.core.audio.AudioRouteListener
import com.msi.openchat.core.audio.AudioRouteState
import com.msi.openchat.core.audio.AudioRouteType
import com.msi.openchat.core.audio.AudioRoutingManager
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
    val hasWiredMic: Boolean = false,
    val activeRouteType: AudioRouteType = AudioRouteType.fromLegacyAudioRoute(activeRoute),
    val availableDevices: List<AudioDeviceModel> = emptyList(),
    val isSwitching: Boolean = false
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
    private val routingManager = AudioRoutingManager.getInstance(appContext)
    private val sessionId = "audio_switch_${System.identityHashCode(this)}"
    private var isCallAudioActive = false
    private var listenerRegistered = false

    private val _routeSnapshot = MutableStateFlow(
        AudioDeviceSnapshot(
            availableRoutes = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            activeRoute = if (defaultToSpeaker) AudioRoute.SPEAKER else AudioRoute.EARPIECE,
            activeRouteType = if (defaultToSpeaker) AudioRouteType.SPEAKER else AudioRouteType.EARPIECE
        )
    )
    val routeSnapshot: StateFlow<AudioDeviceSnapshot> = _routeSnapshot.asStateFlow()

    val activeRoute: AudioRoute
        get() = _routeSnapshot.value.activeRoute

    private val routeListener = AudioRouteListener { state ->
        val snapshot = state.toSnapshot()
        _routeSnapshot.value = snapshot
        onRouteChanged?.invoke(snapshot)
    }

    fun startCallAudio(preferSpeakerDefault: Boolean = defaultToSpeaker) {
        try {
            isCallAudioActive = true
            if (!listenerRegistered) {
                listenerRegistered = true
                routingManager.addListener(routeListener)
            }
            routingManager.startCallSession(sessionId, preferSpeakerDefault)
        } catch (t: Throwable) {
            Log.w(tag, "Failed to configure call audio focus/routing: ${t.message}")
        }
    }

    fun refreshRoutes() {
        routingManager.refreshAvailableDevices()
    }

    fun cycleAudioRoute(): AudioRoute {
        val next = routingManager.cycleAudioRoute()
        return next.toLegacyAudioRoute()
    }

    fun selectAudioRoute(route: AudioRoute): AudioRoute {
        val type = AudioRouteType.fromLegacyAudioRoute(route)
        val ok = routingManager.selectAudioRouteType(type)
        return if (ok) type.toLegacyAudioRoute() else _routeSnapshot.value.activeRoute
    }

    fun selectAudioDevice(device: AudioDeviceModel): Boolean {
        return routingManager.selectAudioDevice(device)
    }

    fun setSpeakerphoneOn(on: Boolean) {
        if (on) {
            routingManager.selectAudioRouteType(AudioRouteType.SPEAKER)
        } else {
            val devices = routingManager.state.availableDevices
            val target = when {
                AudioRoutingManager.findBestDeviceForRoute(devices, AudioRouteType.WIRED_HEADSET) != null -> AudioRouteType.WIRED_HEADSET
                AudioRoutingManager.findBestDeviceForRoute(devices, AudioRouteType.USB_HEADSET) != null -> AudioRouteType.USB_HEADSET
                AudioRoutingManager.findBestDeviceForRoute(devices, AudioRouteType.BLUETOOTH) != null -> AudioRouteType.BLUETOOTH
                else -> AudioRouteType.EARPIECE
            }
            routingManager.selectAudioRouteType(target)
        }
    }

    fun isSpeakerphoneOn(): Boolean = _routeSnapshot.value.activeRoute == AudioRoute.SPEAKER

    fun setMicrophoneMute(muted: Boolean) {
        routingManager.setMicrophoneMute(muted)
    }

    fun isMicrophoneMuted(): Boolean = routingManager.isMicrophoneMuted

    fun stopCallAudio() {
        try {
            isCallAudioActive = false
            if (listenerRegistered) {
                routingManager.removeListener(routeListener)
                listenerRegistered = false
            }
            routingManager.stopCallSession(sessionId)
            _routeSnapshot.value = AudioDeviceSnapshot(
                availableRoutes = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
                activeRoute = if (defaultToSpeaker) AudioRoute.SPEAKER else AudioRoute.EARPIECE,
                activeRouteType = if (defaultToSpeaker) AudioRouteType.SPEAKER else AudioRouteType.EARPIECE
            )
        } catch (t: Throwable) {
            Log.w(tag, "Failed to restore audio settings: ${t.message}")
        }
    }

    private fun AudioRouteState.toSnapshot(): AudioDeviceSnapshot {
        val legacyRoute = activeRoute.toLegacyAudioRoute()
        return AudioDeviceSnapshot(
            availableRoutes = availableLegacyRoutes,
            activeRoute = legacyRoute,
            activeDeviceName = activeDeviceName,
            hasBluetoothMic = hasBluetoothMic,
            hasWiredMic = hasWiredMic,
            activeRouteType = activeRoute,
            availableDevices = availableDevices,
            isSwitching = isSwitching
        )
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
