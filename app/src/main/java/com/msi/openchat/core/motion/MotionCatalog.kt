package com.msi.openchat.core.motion

import androidx.annotation.RawRes
import com.example.R

/**
 * Metadata for bundled vector Lottie animations shipped in `res/raw/`.
 * Used by [com.msi.openchat.feature.settings.MotionStudioActivity] for interactive previews
 * and validated by unit tests to ensure every resource decodes cleanly.
 */
data class LottiePreviewItem(
    val id: String,
    @RawRes val rawRes: Int,
    val title: String,
    val subtitle: String,
    val usageTag: String,
    val tintable: Boolean = true,
    val loopByDefault: Boolean = true
)

object MotionCatalog {

    @JvmStatic
    val lottieItems: List<LottiePreviewItem> = listOf(
        LottiePreviewItem(
            id = "openchat_pulse",
            rawRes = R.raw.lottie_openchat_pulse,
            title = "OpenChat Pulse",
            subtitle = "Concentric brand signal waves for welcome & presence",
            usageTag = "Brand & Hero",
            tintable = true
        ),
        LottiePreviewItem(
            id = "empty_chats",
            rawRes = R.raw.lottie_empty_chats,
            title = "Empty Chats",
            subtitle = "Floating chat bubble with rhythmic typing dots",
            usageTag = "Chats Tab",
            tintable = true
        ),
        LottiePreviewItem(
            id = "sync_loading",
            rawRes = R.raw.lottie_sync_loading,
            title = "Sync Loader",
            subtitle = "Orbital triple-ring loader during cloud sync",
            usageTag = "Post-Login Sync",
            tintable = true
        ),
        LottiePreviewItem(
            id = "theme_switch",
            rawRes = R.raw.lottie_theme_switch,
            title = "Theme Morph",
            subtitle = "Celestial sun-and-moon orbital shift for Dark/Light",
            usageTag = "Theme Engine",
            tintable = false
        ),
        LottiePreviewItem(
            id = "security_shield",
            rawRes = R.raw.lottie_security_shield,
            title = "Security Shield",
            subtitle = "Verified vault shield with scanning radar ring",
            usageTag = "Privacy & Vault",
            tintable = true
        ),
        LottiePreviewItem(
            id = "call_wave",
            rawRes = R.raw.lottie_call_wave,
            title = "Call Wave",
            subtitle = "Rippling audio & video ring pulse for active calls",
            usageTag = "Audio & Video Calls",
            tintable = true
        ),
        LottiePreviewItem(
            id = "success_check",
            rawRes = R.raw.lottie_success_check,
            title = "Success Check",
            subtitle = "Spring-drawn verification tick inside glowing ring",
            usageTag = "Confirmations",
            tintable = false,
            loopByDefault = true
        ),
        LottiePreviewItem(
            id = "ai_sparkle",
            rawRes = R.raw.lottie_ai_sparkle,
            title = "AI Sparkle",
            subtitle = "Orbiting 4-point star bursts for smart assistance",
            usageTag = "OpenChat AI",
            tintable = true
        )
    )
}
