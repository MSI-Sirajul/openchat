package com.msi.openchat.feature.calls.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.example.R
import com.example.databinding.FragmentCallHeaderBinding
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AvatarHelper

/**
 * Reusable top header / title bar Fragment shared by AudioCallActivity and VideoCallActivity.
 * - Audio mode: Back button + centered E2EE security capsule.
 * - Video mode: Back button + compact peer avatar + peer name + quality subtitle + timer pill.
 */
class CallHeaderFragment : Fragment() {

    private var _binding: FragmentCallHeaderBinding? = null
    private val binding get() = _binding!!

    private var isVideoMode: Boolean = false
    private var onBackClicked: (() -> Unit)? = null
    private var latestTheme: ResolvedTheme? = null
    private var latestOverlayDark: Boolean = false

    fun configure(isVideo: Boolean, onBack: () -> Unit) {
        isVideoMode = isVideo
        onBackClicked = onBack
        _binding?.let { applyMode(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallHeaderBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnBack.setOnClickListener {
            onBackClicked?.invoke()
        }
        applyMode(binding)
        latestTheme?.let { applyTheme(it, latestOverlayDark) }
    }

    private fun applyMode(b: FragmentCallHeaderBinding) {
        if (isVideoMode) {
            b.layoutTopCapsule.visibility = View.GONE
            b.layoutPeerInfo.visibility = View.VISIBLE
            b.layoutTimerPill.visibility = View.VISIBLE
        } else {
            b.layoutTopCapsule.visibility = View.VISIBLE
            b.layoutPeerInfo.visibility = View.GONE
            b.layoutTimerPill.visibility = View.GONE
        }
    }

    fun setPeerIdentity(name: String, avatarUrl: String?) {
        val b = _binding ?: return
        b.textPeerName.text = name
        b.textTopPeerAvatar.text = name.take(1).uppercase()
        AvatarHelper.loadAvatar(
            imageView = b.imgTopPeerAvatar,
            letterTextView = b.textTopPeerAvatar,
            avatarUrl = avatarUrl,
            displayName = name,
            fallbackDrawable = R.drawable.ic_call_avatar_placeholder
        )
    }

    fun setSubtitle(text: String) {
        val b = _binding ?: return
        if (text.isNotBlank()) {
            b.textPeerSubtitle.text = text
        }
    }

    fun setSecurityBannerText(text: String) {
        _binding?.textSecurityBanner?.text = text
    }

    fun setTimerAndIndicator(timerLabel: String, indicatorState: Int) {
        val b = _binding ?: return
        val ctx = context ?: return
        b.textCallTimer.text = timerLabel
        val indicatorColor = when (indicatorState) {
            1 -> latestTheme?.global?.online ?: ContextCompat.getColor(ctx, R.color.color_status_online)
            2 -> 0xFFF59E0B.toInt()
            else -> latestTheme?.global?.primary ?: ContextCompat.getColor(ctx, R.color.color_primary)
        }
        b.viewNetworkIndicator.backgroundTintList = ColorStateList.valueOf(indicatorColor)
    }

    fun applyTheme(resolved: ResolvedTheme, overlayDark: Boolean, showTopScrim: Boolean = false) {
        latestTheme = resolved
        latestOverlayDark = overlayDark
        val b = _binding ?: return
        val density = resources.displayMetrics.density

        if (showTopScrim) {
            b.layoutTopBar.setBackgroundResource(R.drawable.bg_call_top_scrim)
        } else {
            b.layoutTopBar.setBackgroundColor(Color.TRANSPARENT)
        }

        val topFg = if (overlayDark) Color.WHITE else resolved.global.primaryText
        val topSubFg = if (overlayDark) 0xFFD9E2EC.toInt() else resolved.global.secondaryText
        val pillBg = if (overlayDark) {
            0x660B121D
        } else {
            ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, if (resolved.isDark) 0.14f else 0.09f)
        }
        val pillStroke = if (overlayDark) 0x38FFFFFF else resolved.global.cardStroke

        b.btnBack.imageTintList = ColorStateList.valueOf(topFg)
        b.textPeerName.setTextColor(topFg)
        b.textPeerSubtitle.setTextColor(topSubFg)
        b.textCallTimer.setTextColor(topFg)

        (b.layoutTimerPill.background?.mutate() as? GradientDrawable)?.apply {
            setColor(pillBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), pillStroke)
        }

        val ctx = context ?: return
        val secFg = if (overlayDark) 0xFFE6F4EA.toInt() else ContextCompat.getColor(ctx, R.color.color_call_security_fg)
        val secBg = if (overlayDark) 0x550D1520 else ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, 0.08f)
        b.iconSecurityBadge.imageTintList = ColorStateList.valueOf(secFg)
        b.textSecurityBanner.setTextColor(secFg)
        (b.layoutTopCapsule.background?.mutate() as? GradientDrawable)?.apply {
            setColor(secBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), if (overlayDark) 0x33FFFFFF else resolved.global.cardStroke)
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
