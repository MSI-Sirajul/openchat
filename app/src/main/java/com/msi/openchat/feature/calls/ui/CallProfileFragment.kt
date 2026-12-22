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
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.example.R
import com.example.databinding.FragmentCallProfileBinding
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AvatarHelper

/**
 * Reusable centered Peer Profile Stage Fragment (no pulse ring behind avatar).
 * Displays crisp avatar/initial, peer name, reactive status/duration pill, and HD audio/E2EE caption.
 */
class CallProfileFragment : Fragment() {

    private var _binding: FragmentCallProfileBinding? = null
    private val binding get() = _binding!!

    private var showVideoSecurityChip: Boolean = false
    private var latestTheme: ResolvedTheme? = null
    private var latestUseLightForegrounds: Boolean = false
    private var lastName: String = ""
    private var lastAvatarUrl: String? = null
    private var hasAnimatedEntrance = false

    fun configure(isVideoCall: Boolean) {
        showVideoSecurityChip = isVideoCall
        _binding?.let {
            it.layoutVideoSecurityChip.visibility = if (isVideoCall) View.VISIBLE else View.GONE
            if (isVideoCall) {
                it.textAudioQualityCaption.visibility = View.GONE
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        configure(showVideoSecurityChip)
        if (lastName.isNotBlank()) {
            setPeerProfile(lastName, lastAvatarUrl)
        }
        latestTheme?.let { applyTheme(it, latestUseLightForegrounds) }
        if (!hasAnimatedEntrance) {
            hasAnimatedEntrance = true
            binding.layoutAvatarContainer.alpha = 0f
            binding.layoutAvatarContainer.scaleX = 0.90f
            binding.layoutAvatarContainer.scaleY = 0.90f
            binding.layoutAvatarContainer.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(320L)
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        }
    }

    fun setPeerProfile(name: String, avatarUrl: String?) {
        lastName = name
        lastAvatarUrl = avatarUrl
        val b = _binding ?: return
        b.textContactName.text = name
        b.textContactInitial.text = name.take(1).uppercase()
        if (!avatarUrl.isNullOrBlank()) {
            AvatarHelper.loadAvatar(
                imageView = b.imgContactAvatar,
                letterTextView = b.textContactInitial,
                avatarUrl = avatarUrl,
                displayName = name,
                fallbackDrawable = R.drawable.ic_call_avatar_placeholder
            )
        } else {
            b.imgContactAvatar.visibility = View.GONE
            b.textContactInitial.visibility = View.VISIBLE
        }
    }

    fun setStatus(text: String, showActiveDot: Boolean) {
        val b = _binding ?: return
        b.textCallStatus.text = text
        b.viewStatusDot.visibility = if (showActiveDot) View.VISIBLE else View.GONE
    }

    fun setQualityCaption(caption: String) {
        val b = _binding ?: return
        if (caption.isNotBlank()) {
            b.textAudioQualityCaption.text = caption
            b.textAudioQualityCaption.visibility = View.VISIBLE
        }
    }

    fun applyTheme(resolved: ResolvedTheme, useLightForegrounds: Boolean) {
        latestTheme = resolved
        latestUseLightForegrounds = useLightForegrounds
        val b = _binding ?: return
        val density = resources.displayMetrics.density

        val primaryText = if (useLightForegrounds) Color.WHITE else resolved.global.primaryText
        val secondaryText = if (useLightForegrounds) 0xFFE2E8F0.toInt() else resolved.global.secondaryText
        val pillBg = if (useLightForegrounds) {
            0x660B121D
        } else {
            ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, if (resolved.isDark) 0.14f else 0.09f)
        }
        val pillStroke = if (useLightForegrounds) 0x42FFFFFF else resolved.global.cardStroke

        b.textContactName.setTextColor(primaryText)
        b.textCallStatus.setTextColor(primaryText)
        b.textAudioQualityCaption.setTextColor(secondaryText)

        (b.layoutStatusPill.background?.mutate() as? GradientDrawable)?.apply {
            setColor(pillBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), pillStroke)
        }

        b.textContactInitial.backgroundTintList = ColorStateList.valueOf(resolved.global.primary)
        b.textContactInitial.setTextColor(resolved.global.onPrimary)
        b.imgContactAvatar.strokeColor = ColorStateList.valueOf(
            if (useLightForegrounds) 0x80FFFFFF.toInt() else resolved.global.surface
        )

        val ctx = context ?: return
        val secFg = if (useLightForegrounds) 0xFFE6F4EA.toInt() else ContextCompat.getColor(ctx, R.color.color_call_security_fg)
        val secBg = if (useLightForegrounds) 0x550D1520 else ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, 0.08f)
        b.iconVideoSecurityBadge.imageTintList = ColorStateList.valueOf(secFg)
        b.textVideoSecurityLabel.setTextColor(secFg)
        (b.layoutVideoSecurityChip.background?.mutate() as? GradientDrawable)?.apply {
            setColor(secBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), if (useLightForegrounds) 0x33FFFFFF else resolved.global.cardStroke)
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
