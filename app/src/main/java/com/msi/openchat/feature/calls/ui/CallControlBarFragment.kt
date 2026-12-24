package com.msi.openchat.feature.calls.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.example.R
import com.example.databinding.FragmentCallControlBarBinding
import com.msi.openchat.core.audio.AudioRouteType
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.service.call.AudioRoute
import com.msi.openchat.service.call.CallUiAnimator

/**
 * Reusable minimal bottom call control bar Fragment shared by Audio and Video calls.
 * - Audio mode: Mute, Audio Route (Bluetooth / Headset / Speaker / Earpiece), End Call with labels.
 * - Video mode: Mute, Camera Toggle, Switch Camera, Audio Route, End Call (320dp-safe minimal pill).
 */
class CallControlBarFragment : Fragment() {

    interface Listener {
        fun onMuteClicked()
        fun onAudioRouteClicked()
        fun onEndCallClicked()
        fun onCameraToggleClicked() {}
        fun onSwitchCameraClicked() {}
    }

    private var _binding: FragmentCallControlBarBinding? = null
    private val binding get() = _binding!!

    private var isVideoMode: Boolean = false
    private var listener: Listener? = null
    private var latestTheme: ResolvedTheme? = null
    private var latestDarkSurface: Boolean = false
    private var latestMuted: Boolean = false
    private var latestCameraEnabled: Boolean = true
    private var latestRoute: AudioRoute = AudioRoute.EARPIECE
    private var latestRouteType: AudioRouteType? = null
    private var latestSwitching: Boolean = false
    private var latestDeviceName: String? = null
    private var latestControlsEnabled: Boolean = false

    fun configure(isVideo: Boolean, callback: Listener) {
        isVideoMode = isVideo
        listener = callback
        _binding?.let { applyMode(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallControlBarBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyMode(binding)

        binding.btnMute.setOnClickListener {
            animateTap(it)
            listener?.onMuteClicked()
        }
        binding.btnSpeaker.setOnClickListener {
            animateTap(it)
            listener?.onAudioRouteClicked()
        }
        binding.btnEndCall.setOnClickListener {
            animateTap(it)
            listener?.onEndCallClicked()
        }
        binding.btnCameraToggle.setOnClickListener {
            animateTap(it)
            listener?.onCameraToggleClicked()
        }
        binding.btnSwitchCamera.setOnClickListener {
            animateTap(it)
            listener?.onSwitchCameraClicked()
        }

        latestTheme?.let { applyTheme(it, latestDarkSurface) }
        renderStates(latestMuted, latestCameraEnabled, latestRoute, latestDeviceName, latestRouteType, latestSwitching)
        setControlsEnabled(latestControlsEnabled, animate = false)
    }

    private fun applyMode(b: FragmentCallControlBarBinding) {
        val density = resources.displayMetrics.density
        if (isVideoMode) {
            val btnSize = resources.getDimensionPixelSize(R.dimen.oc_video_call_btn_size)
            val endSize = resources.getDimensionPixelSize(R.dimen.oc_video_call_end_btn_size)
            val gap = resources.getDimensionPixelSize(R.dimen.oc_video_call_btn_gap)
            val pad = (11f * density).toInt()
            val endPad = (13f * density).toInt()

            b.layoutActiveControls.removeAllViews()
            b.layoutActiveControls.addView(b.groupMute)
            b.layoutActiveControls.addView(b.groupCameraToggle)
            b.layoutActiveControls.addView(b.groupSwitchCamera)
            b.layoutActiveControls.addView(b.groupSpeaker)
            b.layoutActiveControls.addView(b.groupEndCall)

            b.layoutActiveControls.setPadding((10f * density).toInt(), (10f * density).toInt(), (10f * density).toInt(), (10f * density).toInt())
            b.cardControlDock.radius = 28f * density
            b.cardControlDock.clipChildren = true
            b.cardControlDock.clipToPadding = true
            b.layoutActiveControls.clipChildren = true
            b.layoutActiveControls.clipToPadding = true
            b.groupCameraToggle.visibility = View.VISIBLE
            b.groupSwitchCamera.visibility = View.VISIBLE
            b.textMuteLabel.visibility = View.GONE
            b.textSpeakerLabel.visibility = View.GONE
            b.textEndLabel.visibility = View.GONE

            listOf(b.btnMute, b.btnCameraToggle, b.btnSwitchCamera, b.btnSpeaker).forEach { btn ->
                btn.layoutParams = btn.layoutParams.apply { width = btnSize; height = btnSize }
                btn.setPadding(pad, pad, pad, pad)
                btn.elevation = 1f * density
            }
            b.btnEndCall.layoutParams = b.btnEndCall.layoutParams.apply { width = endSize; height = endSize }
            b.btnEndCall.setPadding(endPad, endPad, endPad, endPad)
            b.btnEndCall.elevation = 4f * density
            b.btnEndCall.contentDescription = getString(R.string.call_video_end_cd)

            listOf(b.groupMute, b.groupCameraToggle, b.groupSwitchCamera, b.groupSpeaker).forEach { grp ->
                (grp.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = gap
            }
            (b.groupEndCall.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = 0
        } else {
            val btnSize = resources.getDimensionPixelSize(R.dimen.oc_audio_call_btn_size)
            val endSize = resources.getDimensionPixelSize(R.dimen.oc_audio_call_end_btn_size)
            val gap = resources.getDimensionPixelSize(R.dimen.oc_audio_call_btn_gap)
            val pad = (11f * density).toInt()
            val endPad = (13f * density).toInt()

            b.layoutActiveControls.removeAllViews()
            b.layoutActiveControls.addView(b.groupMute)
            b.layoutActiveControls.addView(b.groupEndCall)
            b.layoutActiveControls.addView(b.groupSpeaker)

            // Cardless floating action buttons in Audio Call mode: zero container background, stroke, or card elevation.
            b.cardControlDock.setCardBackgroundColor(Color.TRANSPARENT)
            b.cardControlDock.strokeWidth = 0
            b.cardControlDock.cardElevation = 0f
            b.cardControlDock.clipChildren = false
            b.cardControlDock.clipToPadding = false
            b.layoutActiveControls.clipChildren = false
            b.layoutActiveControls.clipToPadding = false
            b.layoutActiveControls.setPadding((12f * density).toInt(), (10f * density).toInt(), (12f * density).toInt(), (8f * density).toInt())

            b.groupCameraToggle.visibility = View.GONE
            b.groupSwitchCamera.visibility = View.GONE
            b.textMuteLabel.visibility = View.VISIBLE
            b.textSpeakerLabel.visibility = View.VISIBLE
            b.textEndLabel.visibility = View.VISIBLE

            val fabElevation = 6f * density
            val endFabElevation = 9f * density
            listOf(b.btnMute, b.btnSpeaker).forEach { btn ->
                btn.layoutParams = btn.layoutParams.apply { width = btnSize; height = btnSize }
                btn.setPadding(pad, pad, pad, pad)
                btn.elevation = fabElevation
            }
            b.btnEndCall.layoutParams = b.btnEndCall.layoutParams.apply { width = endSize; height = endSize }
            b.btnEndCall.setPadding(endPad, endPad, endPad, endPad)
            b.btnEndCall.elevation = endFabElevation
            b.btnEndCall.contentDescription = getString(R.string.call_end_voice_cd)

            (b.groupMute.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = gap
            (b.groupEndCall.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = gap
            (b.groupSpeaker.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = 0
        }
    }

    private fun animateTap(view: View) {
        view.animate().cancel()
        view.scaleX = 0.88f
        view.scaleY = 0.88f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(OvershootInterpolator(1.5f))
            .start()
    }

    fun setControlsEnabled(enabled: Boolean, animate: Boolean) {
        latestControlsEnabled = enabled
        val b = _binding ?: return
        CallUiAnimator.setControlEnabledInPlace(b.btnEndCall, b.groupEndCall, enabled = true, animate = false)
        CallUiAnimator.setControlEnabledInPlace(b.btnMute, b.groupMute, enabled = enabled, animate = animate)
        CallUiAnimator.setControlEnabledInPlace(b.btnSpeaker, b.groupSpeaker, enabled = enabled, animate = animate)
        if (isVideoMode) {
            CallUiAnimator.setControlEnabledInPlace(b.btnCameraToggle, b.groupCameraToggle, enabled = enabled, animate = animate)
            CallUiAnimator.setControlEnabledInPlace(
                b.btnSwitchCamera,
                b.groupSwitchCamera,
                enabled = enabled && latestCameraEnabled,
                animate = animate
            )
        }
    }

    fun setEndLabel(text: String) {
        _binding?.textEndLabel?.text = text
    }

    fun resetGroupAlphas() {
        _binding?.let { b ->
            b.groupMute.alpha = 1f
            b.groupSpeaker.alpha = 1f
            b.groupEndCall.alpha = 1f
            b.groupCameraToggle.alpha = 1f
            b.groupSwitchCamera.alpha = 1f
        }
    }

    fun getActiveButtons(): List<View> {
        val b = _binding ?: return emptyList()
        return if (isVideoMode) {
            listOf(b.btnMute, b.btnCameraToggle, b.btnSwitchCamera, b.btnSpeaker, b.btnEndCall)
        } else {
            listOf(b.btnMute, b.btnEndCall, b.btnSpeaker)
        }
    }

    fun setRowVisible(visible: Boolean) {
        _binding?.layoutActiveControls?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun renderStates(
        muted: Boolean,
        cameraEnabled: Boolean,
        activeRoute: AudioRoute,
        deviceName: String?,
        activeRouteType: AudioRouteType? = null,
        isSwitching: Boolean = false
    ) {
        latestMuted = muted
        latestCameraEnabled = cameraEnabled
        latestRoute = activeRoute
        latestRouteType = activeRouteType
        latestSwitching = isSwitching
        latestDeviceName = deviceName
        val b = _binding ?: return
        val ctx = context ?: return
        val resolved = latestTheme
        val darkUi = latestDarkSurface || (resolved?.isDark == true)

        val normalBg = when {
            latestDarkSurface && !isVideoMode -> 0xB8182234.toInt()
            latestDarkSurface -> 0x3DFFFFFF
            resolved != null && !isVideoMode -> ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, if (resolved.isDark) 0.14f else 0.05f)
            resolved != null -> ColorUtils.blendARGB(resolved.global.surfaceVariant, resolved.global.primary, if (resolved.isDark) 0.12f else 0.06f)
            else -> ContextCompat.getColor(ctx, R.color.color_call_control_btn_bg)
        }
        val normalFg = when {
            latestDarkSurface -> Color.WHITE
            resolved != null -> resolved.global.primaryText
            else -> ContextCompat.getColor(ctx, R.color.color_call_control_btn_icon)
        }
        val activeBg = resolved?.global?.primary ?: ContextCompat.getColor(ctx, R.color.color_call_control_btn_active_bg)
        val activeFg = resolved?.global?.onPrimary ?: ContextCompat.getColor(ctx, R.color.color_call_control_btn_active_icon)
        val mutedBg = if (darkUi) 0xFF531E22.toInt() else ContextCompat.getColor(ctx, R.color.color_call_control_muted_bg)
        val mutedFg = if (darkUi) 0xFFFFB4AB.toInt() else ContextCompat.getColor(ctx, R.color.color_call_control_muted_icon)

        if (muted) {
            b.btnMute.setImageResource(R.drawable.ic_mic_off_24)
            b.btnMute.backgroundTintList = ColorStateList.valueOf(mutedBg)
            b.btnMute.imageTintList = ColorStateList.valueOf(mutedFg)
            b.btnMute.contentDescription = getString(R.string.call_unmute_mic_cd)
            b.textMuteLabel.text = getString(R.string.call_unmute)
        } else {
            b.btnMute.setImageResource(R.drawable.ic_mic_24)
            b.btnMute.backgroundTintList = ColorStateList.valueOf(normalBg)
            b.btnMute.imageTintList = ColorStateList.valueOf(normalFg)
            b.btnMute.contentDescription = getString(R.string.call_mute_mic_cd)
            b.textMuteLabel.text = getString(R.string.call_mute)
        }

        if (isVideoMode) {
            if (cameraEnabled) {
                b.btnCameraToggle.setImageResource(R.drawable.baseline_videocam_24)
                b.btnCameraToggle.backgroundTintList = ColorStateList.valueOf(normalBg)
                b.btnCameraToggle.imageTintList = ColorStateList.valueOf(normalFg)
                b.btnCameraToggle.contentDescription = getString(R.string.call_disable_camera_cd)
            } else {
                b.btnCameraToggle.setImageResource(R.drawable.baseline_videocam_off_24)
                b.btnCameraToggle.backgroundTintList = ColorStateList.valueOf(mutedBg)
                b.btnCameraToggle.imageTintList = ColorStateList.valueOf(mutedFg)
                b.btnCameraToggle.contentDescription = getString(R.string.call_enable_camera_cd)
            }
            b.btnSwitchCamera.backgroundTintList = ColorStateList.valueOf(normalBg)
            b.btnSwitchCamera.imageTintList = ColorStateList.valueOf(normalFg)
            if (latestControlsEnabled) {
                CallUiAnimator.setControlEnabledInPlace(b.btnSwitchCamera, b.groupSwitchCamera, enabled = cameraEnabled, animate = false)
            }
        }

        val effectiveType = activeRouteType ?: AudioRouteType.fromLegacyAudioRoute(activeRoute)
        val isRouteHighlighted = effectiveType != AudioRouteType.EARPIECE
        val iconRes = when (effectiveType) {
            AudioRouteType.BLUETOOTH -> R.drawable.ic_bluetooth_audio_24
            AudioRouteType.WIRED_HEADSET -> R.drawable.ic_headset_24
            AudioRouteType.USB_HEADSET -> R.drawable.ic_usb_24
            AudioRouteType.SPEAKER -> R.drawable.ic_volume_up_24
            AudioRouteType.EARPIECE,
            AudioRouteType.OTHER -> R.drawable.ic_earpiece_24
        }
        val labelText = when {
            isSwitching -> getString(R.string.call_audio_switching)
            effectiveType == AudioRouteType.BLUETOOTH ->
                deviceName?.take(12)?.takeIf { it.isNotBlank() } ?: getString(R.string.call_bluetooth)
            effectiveType == AudioRouteType.WIRED_HEADSET -> getString(R.string.call_headset)
            effectiveType == AudioRouteType.USB_HEADSET -> getString(R.string.call_usb_headset)
            effectiveType == AudioRouteType.SPEAKER -> getString(R.string.call_speaker)
            else -> getString(R.string.call_earpiece)
        }
        b.btnSpeaker.setImageResource(iconRes)
        b.btnSpeaker.backgroundTintList = ColorStateList.valueOf(if (isRouteHighlighted) activeBg else normalBg)
        b.btnSpeaker.imageTintList = ColorStateList.valueOf(if (isRouteHighlighted) activeFg else normalFg)
        b.btnSpeaker.alpha = if (isSwitching) 0.72f else 1f
        b.btnSpeaker.contentDescription = getString(R.string.call_switch_audio_route_cd)
        b.textSpeakerLabel.text = labelText
    }

    fun applyTheme(resolved: ResolvedTheme, darkSurface: Boolean) {
        latestTheme = resolved
        latestDarkSurface = darkSurface
        val b = _binding ?: return
        val density = resources.displayMetrics.density

        val labelColor = if (darkSurface) 0xFFF1F5F9.toInt() else resolved.global.secondaryText
        val ctx = context ?: return
        val endLabelColor = if (darkSurface) 0xFFFFB4AB.toInt() else ContextCompat.getColor(ctx, R.color.color_call_decline_label)

        if (isVideoMode) {
            val dockBg = when {
                darkSurface -> 0xB80E1624.toInt()
                resolved.isAmoled -> resolved.global.surface
                else -> ColorUtils.setAlphaComponent(resolved.global.surface, 238)
            }
            val dockStroke = if (darkSurface) 0x30FFFFFF else resolved.global.cardStroke
            b.cardControlDock.setCardBackgroundColor(dockBg)
            b.cardControlDock.strokeColor = dockStroke
            b.cardControlDock.strokeWidth = (1f * density).toInt().coerceAtLeast(1)
            b.cardControlDock.radius = 28f * density
            b.cardControlDock.cardElevation = if (resolved.isAmoled && !darkSurface) 0f else 8f * density
        } else {
            // Audio call uses direct elevated floating action buttons with no enclosing card box.
            b.cardControlDock.setCardBackgroundColor(Color.TRANSPARENT)
            b.cardControlDock.strokeWidth = 0
            b.cardControlDock.cardElevation = 0f
            b.cardControlDock.clipChildren = false
            b.cardControlDock.clipToPadding = false
            b.layoutActiveControls.clipChildren = false
            b.layoutActiveControls.clipToPadding = false
            val fabElevation = if (resolved.isAmoled && !darkSurface) 3f * density else 6f * density
            val endFabElevation = if (resolved.isAmoled && !darkSurface) 5f * density else 9f * density
            b.btnMute.elevation = fabElevation
            b.btnSpeaker.elevation = fabElevation
            b.btnEndCall.elevation = endFabElevation
        }

        val shadowRadius = if (!isVideoMode && darkSurface) 4f * density else 0f
        val shadowDy = if (!isVideoMode && darkSurface) 1.5f * density else 0f
        val shadowColor = if (!isVideoMode && darkSurface) 0x99000000.toInt() else Color.TRANSPARENT
        listOf(b.textMuteLabel, b.textSpeakerLabel, b.textEndLabel).forEach { tv ->
            tv.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
        }

        b.textMuteLabel.setTextColor(labelColor)
        b.textSpeakerLabel.setTextColor(labelColor)
        b.textEndLabel.setTextColor(endLabelColor)

        renderStates(latestMuted, latestCameraEnabled, latestRoute, latestDeviceName, latestRouteType, latestSwitching)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
