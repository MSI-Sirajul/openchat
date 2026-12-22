package com.msi.openchat.feature.calls.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.example.R
import com.example.databinding.FragmentCallIncomingActionsBinding
import com.msi.openchat.core.theme.ResolvedTheme
import kotlin.math.abs

/**
 * Full-screen Incoming Call pull-up action controls shared by Audio and Video calls.
 *
 * - Dragging Accept upward past the threshold answers the call.
 * - Dragging Decline upward past the threshold declines the call.
 * - Triple stacked upward chevron arrows continuously animate upward as a visual cue.
 * - Also accepts a clean single tap for accessibility (TalkBack) & automated tests.
 */
class CallIncomingActionsFragment : Fragment() {

    private var _binding: FragmentCallIncomingActionsBinding? = null
    private val binding get() = _binding!!

    private var isVideoMode: Boolean = false
    private var onAccept: (() -> Unit)? = null
    private var onDecline: (() -> Unit)? = null
    private var latestTheme: ResolvedTheme? = null
    private var latestUseLightForegrounds: Boolean = true

    private var chevronAnimatorSet: AnimatorSet? = null
    private var idlePulseAccept: ObjectAnimator? = null
    private var idlePulseDecline: ObjectAnimator? = null
    private var actionTriggered = false

    fun configure(
        isVideo: Boolean,
        onAcceptAction: () -> Unit,
        onDeclineAction: () -> Unit
    ) {
        isVideoMode = isVideo
        onAccept = onAcceptAction
        onDecline = onDeclineAction
        _binding?.let { applyMode(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallIncomingActionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyMode(binding)
        setupPullGesture(
            button = binding.btnDecline,
            track = binding.trackDecline,
            arrows = binding.arrowsDecline,
            onTriggered = { triggerDecline() }
        )
        setupPullGesture(
            button = binding.btnAccept,
            track = binding.trackAccept,
            arrows = binding.arrowsAccept,
            onTriggered = { triggerAccept() }
        )
        // Ensure standard click/accessibility action works too
        binding.btnDecline.setOnClickListener { triggerDecline() }
        binding.btnAccept.setOnClickListener { triggerAccept() }

        latestTheme?.let { applyTheme(it, latestUseLightForegrounds) }
        startHintAnimations()
    }

    private fun applyMode(b: FragmentCallIncomingActionsBinding) {
        if (isVideoMode) {
            b.btnAccept.setImageResource(R.drawable.baseline_videocam_24)
            b.btnAccept.contentDescription = getString(R.string.call_video_accept_cd)
            b.btnDecline.contentDescription = getString(R.string.call_video_decline_cd)
        } else {
            b.btnAccept.setImageResource(R.drawable.outline_call_24)
            b.btnAccept.contentDescription = getString(R.string.call_accept_voice_cd)
            b.btnDecline.contentDescription = getString(R.string.call_decline_voice_cd)
        }
    }

    fun resetState() {
        actionTriggered = false
        _binding?.let { b ->
            b.btnAccept.translationY = 0f
            b.btnAccept.scaleX = 1f
            b.btnAccept.scaleY = 1f
            b.btnAccept.alpha = 1f
            b.btnDecline.translationY = 0f
            b.btnDecline.scaleX = 1f
            b.btnDecline.scaleY = 1f
            b.btnDecline.alpha = 1f
            b.arrowsAccept.alpha = 1f
            b.arrowsAccept.translationY = 0f
            b.arrowsDecline.alpha = 1f
            b.arrowsDecline.translationY = 0f
        }
    }

    fun setRowVisible(visible: Boolean) {
        _binding?.layoutIncomingControls?.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            actionTriggered = false
            resetState()
            if (isResumed && chevronAnimatorSet == null) {
                startHintAnimations()
            }
        } else {
            stopHintAnimations()
        }
    }

    private fun triggerAccept() {
        if (actionTriggered) return
        actionTriggered = true
        stopHintAnimations()
        onAccept?.invoke()
    }

    private fun triggerDecline() {
        if (actionTriggered) return
        actionTriggered = true
        stopHintAnimations()
        onDecline?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPullGesture(
        button: View,
        track: View,
        arrows: View,
        onTriggered: () -> Unit
    ) {
        val touchSlop = ViewConfiguration.get(button.context).scaledTouchSlop.toFloat()
        val springBackInterpolator = OvershootInterpolator(1.35f)
        val finishInterpolator = DecelerateInterpolator()

        var downRawY = 0f
        var isDragging = false
        var crossedThresholdHaptic = false

        button.setOnTouchListener { v, event ->
            if (actionTriggered) return@setOnTouchListener true
            val maxPullPx = (track.height - track.paddingTop - track.paddingBottom - v.height)
                .toFloat()
                .coerceAtLeast(64f * resources.displayMetrics.density)
            val triggerThreshold = maxPullPx * 0.52f

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    isDragging = false
                    crossedThresholdHaptic = false
                    v.animate().cancel()
                    idlePulseAccept?.pause()
                    idlePulseDecline?.pause()
                    v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110L).start()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val deltaY = event.rawY - downRawY // negative when dragging UP
                    if (!isDragging && abs(deltaY) > touchSlop) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val clampedUp = deltaY.coerceIn(-maxPullPx, 0f)
                        val progress = (-clampedUp / maxPullPx).coerceIn(0f, 1f)
                        v.translationY = clampedUp
                        val dragScale = 1.06f + (progress * 0.08f)
                        v.scaleX = dragScale
                        v.scaleY = dragScale
                        arrows.alpha = (1f - progress * 0.85f).coerceIn(0.1f, 1f)
                        arrows.translationY = -progress * 10f * resources.displayMetrics.density

                        if (-clampedUp >= triggerThreshold && !crossedThresholdHaptic) {
                            crossedThresholdHaptic = true
                            val haptic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                HapticFeedbackConstants.CONFIRM
                            } else {
                                HapticFeedbackConstants.VIRTUAL_KEY
                            }
                            v.performHapticFeedback(haptic)
                        } else if (-clampedUp < triggerThreshold) {
                            crossedThresholdHaptic = false
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    val pulledDistance = (-v.translationY).coerceAtLeast(0f)
                    if (!isDragging) {
                        // Clean single tap (also supports accessibility / fast click)
                        v.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
                        v.performClick()
                    } else if (pulledDistance >= triggerThreshold) {
                        // Snap smoothly upward and trigger action
                        v.animate()
                            .translationY(-maxPullPx)
                            .scaleX(1.16f)
                            .scaleY(1.16f)
                            .alpha(0.92f)
                            .setDuration(160L)
                            .setInterpolator(finishInterpolator)
                            .withEndAction { onTriggered() }
                            .start()
                    } else {
                        // Spring gracefully back to starting position
                        v.animate()
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(300L)
                            .setInterpolator(springBackInterpolator)
                            .withEndAction {
                                idlePulseAccept?.resume()
                                idlePulseDecline?.resume()
                            }
                            .start()
                        arrows.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setDuration(220L)
                            .start()
                    }
                    isDragging = false
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(springBackInterpolator)
                        .start()
                    arrows.animate().alpha(1f).translationY(0f).setDuration(200L).start()
                    idlePulseAccept?.resume()
                    idlePulseDecline?.resume()
                    isDragging = false
                    true
                }

                else -> false
            }
        }
    }

    private fun startHintAnimations() {
        stopHintAnimations()
        val b = _binding ?: return
        val density = resources.displayMetrics.density
        val riseDistance = -10f * density

        val animators = ArrayList<android.animation.Animator>()
        val declineChevrons = listOf(b.arrowDecline1, b.arrowDecline2, b.arrowDecline3)
        val acceptChevrons = listOf(b.arrowAccept1, b.arrowAccept2, b.arrowAccept3)

        fun addWave(views: List<ImageView>) {
            views.forEachIndexed { idx, img ->
                val delay = idx * 180L
                val alphaAnim = ObjectAnimator.ofFloat(img, View.ALPHA, 0.18f, 0.95f, 0.18f).apply {
                    duration = 1250L
                    startDelay = delay
                    repeatCount = ValueAnimator.INFINITE
                }
                val shiftAnim = ObjectAnimator.ofFloat(img, View.TRANSLATION_Y, 4f * density, riseDistance).apply {
                    duration = 1250L
                    startDelay = delay
                    repeatCount = ValueAnimator.INFINITE
                }
                animators.add(alphaAnim)
                animators.add(shiftAnim)
            }
        }

        addWave(declineChevrons)
        addWave(acceptChevrons)

        chevronAnimatorSet = AnimatorSet().apply {
            playTogether(animators)
            start()
        }

        // Gentle breathing lift on buttons so user notices they are pullable
        val liftPx = -4.5f * density
        idlePulseAccept = ObjectAnimator.ofFloat(b.btnAccept, View.TRANSLATION_Y, 0f, liftPx, 0f).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
        }
        idlePulseDecline = ObjectAnimator.ofFloat(b.btnDecline, View.TRANSLATION_Y, 0f, liftPx, 0f).apply {
            duration = 1600L
            startDelay = 250L
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    private fun stopHintAnimations() {
        chevronAnimatorSet?.cancel()
        chevronAnimatorSet = null
        idlePulseAccept?.cancel()
        idlePulseAccept = null
        idlePulseDecline?.cancel()
        idlePulseDecline = null
    }

    fun applyTheme(resolved: ResolvedTheme, useLightForegrounds: Boolean) {
        latestTheme = resolved
        latestUseLightForegrounds = useLightForegrounds
        val b = _binding ?: return
        val density = resources.displayMetrics.density

        val trackFillBottom = if (useLightForegrounds) 0x38FFFFFF else ColorUtils.setAlphaComponent(resolved.global.surface, 175)
        val trackFillMid = if (useLightForegrounds) 0x1AFFFFFF else ColorUtils.setAlphaComponent(resolved.global.primary, 22)
        val trackStroke = if (useLightForegrounds) 0x33FFFFFF else resolved.global.cardStroke

        val trackColors = intArrayOf(0x05FFFFFF, trackFillMid, trackFillBottom)
        listOf(b.trackDecline, b.trackAccept).forEach { track ->
            track.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, trackColors).apply {
                cornerRadius = 44f * density
                setStroke((1f * density).toInt().coerceAtLeast(1), trackStroke)
            }
        }

        val declineLabelColor = if (useLightForegrounds) 0xFFFFB4AB.toInt() else ContextCompat.getColor(requireContext(), R.color.color_call_decline_label)
        val acceptLabelColor = if (useLightForegrounds) 0xFF9EEAB8.toInt() else ContextCompat.getColor(requireContext(), R.color.color_call_accept_label)
        val hintColor = if (useLightForegrounds) 0xCCF1F5F9.toInt() else resolved.global.secondaryText

        b.textDeclineLabel.setTextColor(declineLabelColor)
        b.textAcceptLabel.setTextColor(acceptLabelColor)
        b.textDeclineHint.setTextColor(hintColor)
        b.textAcceptHint.setTextColor(hintColor)
    }

    override fun onResume() {
        super.onResume()
        if (!actionTriggered && chevronAnimatorSet == null) {
            startHintAnimations()
        }
    }

    override fun onPause() {
        stopHintAnimations()
        super.onPause()
    }

    override fun onDestroyView() {
        stopHintAnimations()
        _binding?.let { b ->
            b.btnAccept.animate().cancel()
            b.btnDecline.animate().cancel()
            b.arrowsAccept.animate().cancel()
            b.arrowsDecline.animate().cancel()
        }
        _binding = null
        super.onDestroyView()
    }
}
