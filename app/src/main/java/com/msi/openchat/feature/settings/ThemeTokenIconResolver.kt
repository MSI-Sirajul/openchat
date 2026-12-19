package com.msi.openchat.feature.settings

import androidx.annotation.DrawableRes
import com.example.R
import com.msi.openchat.core.theme.ThemeConfig

data class TokenIconSpec(
    @DrawableRes val iconRes: Int,
    val isSurface: Boolean = false
)

/**
 * Maps every theme color token and reusable component spec to the exact icon representing
 * the UI element being customized so users can visually scan and identify each option instantly.
 */
object ThemeTokenIconResolver {

    fun forToken(tokenId: String): TokenIconSpec = when (tokenId) {
        // Global
        "global.backgroundColor" -> TokenIconSpec(R.drawable.ic_wallpaper_24, isSurface = true)
        "global.surfaceColor" -> TokenIconSpec(R.drawable.ic_theme_token_surface_24, isSurface = true)
        "global.surfaceVariantColor" -> TokenIconSpec(R.drawable.ic_theme_token_surface_24, isSurface = true)
        "global.primaryColor" -> TokenIconSpec(R.drawable.ic_palette_24, isSurface = false)
        "global.secondaryColor" -> TokenIconSpec(R.drawable.ic_theme_token_accent_24, isSurface = false)
        "global.accentColor" -> TokenIconSpec(R.drawable.ic_sparkles_24, isSurface = false)
        "global.primaryTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "global.secondaryTextColor" -> TokenIconSpec(R.drawable.ic_subtitles_24, isSurface = false)
        "global.dividerColor" -> TokenIconSpec(R.drawable.ic_theme_token_divider_24, isSurface = false)

        // Home
        "home.toolbarBackgroundColor" -> TokenIconSpec(R.drawable.ic_theme_token_toolbar_24, isSurface = true)
        "home.toolbarTitleColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "home.toolbarSubtitleColor" -> TokenIconSpec(R.drawable.ic_subtitles_24, isSurface = false)
        "home.toolbarProfileRingColor" -> TokenIconSpec(R.drawable.ic_theme_token_ring_24, isSurface = false)
        "home.toolbarAiIconColor" -> TokenIconSpec(R.drawable.ic_sparkles_24, isSurface = false)
        "home.toolbarRequestsIconColor" -> TokenIconSpec(R.drawable.ic_group_24, isSurface = false)
        "home.toolbarSettingsIconColor" -> TokenIconSpec(R.drawable.ic_settings_24, isSurface = false)
        "home.bottomNavBgColor" -> TokenIconSpec(R.drawable.ic_theme_token_bottom_nav_24, isSurface = true)
        "home.bottomNavSelectedIconColor" -> TokenIconSpec(R.drawable.ic_chat_24, isSurface = false)
        "home.bottomNavUnselectedIconColor" -> TokenIconSpec(R.drawable.outline_message_24, isSurface = false)
        "home.bottomNavSelectedTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "home.bottomNavUnselectedTextColor" -> TokenIconSpec(R.drawable.ic_subtitles_24, isSurface = false)
        "home.bottomNavIndicatorColor" -> TokenIconSpec(R.drawable.ic_theme_token_pill_24, isSurface = true)
        "home.searchBgColor" -> TokenIconSpec(R.drawable.ic_search_24, isSurface = true)
        "home.fabBgColor" -> TokenIconSpec(R.drawable.ic_add_comment_24, isSurface = true)
        "home.fabIconColor" -> TokenIconSpec(R.drawable.ic_add_comment_24, isSurface = false)

        // Chat
        "chat.toolbarBackgroundColor" -> TokenIconSpec(R.drawable.ic_theme_token_toolbar_24, isSurface = true)
        "chat.toolbarTitleColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "chat.toolbarSubtitleColor" -> TokenIconSpec(R.drawable.ic_subtitles_24, isSurface = false)
        "chat.toolbarBackIconColor" -> TokenIconSpec(R.drawable.ic_arrow_back_24, isSurface = false)
        "chat.toolbarAudioCallIconColor" -> TokenIconSpec(R.drawable.outline_call_24, isSurface = false)
        "chat.toolbarVideoCallIconColor" -> TokenIconSpec(R.drawable.baseline_videocam_24, isSurface = false)
        "chat.toolbarOverflowIconColor" -> TokenIconSpec(R.drawable.ic_more_vert_24, isSurface = false)
        "chat.chatBackgroundColor" -> TokenIconSpec(R.drawable.ic_wallpaper_24, isSurface = true)
        "chat.composerBgColor" -> TokenIconSpec(R.drawable.ic_theme_token_bottom_nav_24, isSurface = true)
        "chat.composerInputBgColor" -> TokenIconSpec(R.drawable.ic_edit_24, isSurface = true)
        "chat.composerInputBorderColor" -> TokenIconSpec(R.drawable.ic_theme_token_border_24, isSurface = false)
        "chat.composerTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "chat.composerHintColor" -> TokenIconSpec(R.drawable.ic_subtitles_24, isSurface = false)
        "chat.composerCursorColor" -> TokenIconSpec(R.drawable.ic_theme_token_cursor_24, isSurface = false)
        "chat.composerAttachIconColor" -> TokenIconSpec(R.drawable.ic_attach_file_24, isSurface = false)
        "chat.composerAiIconColor" -> TokenIconSpec(R.drawable.ic_sparkles_24, isSurface = false)
        "chat.composerSendBgColor" -> TokenIconSpec(R.drawable.ic_send_24, isSurface = true)
        "chat.composerSendIconColor" -> TokenIconSpec(R.drawable.ic_send_24, isSurface = false)

        // Message Bubbles
        "bubbles.incomingBgColor" -> TokenIconSpec(R.drawable.outline_message_24, isSurface = true)
        "bubbles.incomingTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "bubbles.outgoingBgColor" -> TokenIconSpec(R.drawable.ic_chat_24, isSurface = true)
        "bubbles.outgoingTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "bubbles.timestampIncomingColor" -> TokenIconSpec(R.drawable.ic_clock_16, isSurface = false)
        "bubbles.timestampOutgoingColor" -> TokenIconSpec(R.drawable.ic_clock_16, isSurface = false)
        "bubbles.deliveredTickColor" -> TokenIconSpec(R.drawable.ic_check_double_16, isSurface = false)
        "bubbles.readReceiptColor" -> TokenIconSpec(R.drawable.ic_check_double_16, isSurface = false)
        "bubbles.voiceAccentColor" -> TokenIconSpec(R.drawable.ic_mic_24, isSurface = false)
        "bubbles.dateCapsuleBgColor" -> TokenIconSpec(R.drawable.ic_theme_token_calendar_24, isSurface = true)
        "bubbles.dateCapsuleTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_calendar_24, isSurface = false)

        // Profile
        "profile.screenBgColor" -> TokenIconSpec(R.drawable.ic_wallpaper_24, isSurface = true)
        "profile.headerWaveColor" -> TokenIconSpec(R.drawable.ic_theme_token_wave_24, isSurface = true)
        "profile.topBarIconColor" -> TokenIconSpec(R.drawable.ic_arrow_back_24, isSurface = false)
        "profile.avatarRingColor" -> TokenIconSpec(R.drawable.ic_theme_token_ring_24, isSurface = false)
        "profile.cameraBadgeBgColor" -> TokenIconSpec(R.drawable.ic_camera_24, isSurface = true)
        "profile.cameraBadgeIconColor" -> TokenIconSpec(R.drawable.ic_camera_24, isSurface = false)
        "profile.nameTextColor" -> TokenIconSpec(R.drawable.ic_person_24, isSurface = false)
        "profile.usernameTextColor" -> TokenIconSpec(R.drawable.ic_username, isSurface = false)
        "profile.cardBgColor" -> TokenIconSpec(R.drawable.ic_theme_token_surface_24, isSurface = true)
        "profile.cardStrokeColor" -> TokenIconSpec(R.drawable.ic_theme_token_border_24, isSurface = false)
        "profile.detailIconColor" -> TokenIconSpec(R.drawable.ic_person_24, isSurface = false)
        "profile.detailLabelColor" -> TokenIconSpec(R.drawable.ic_subtitles_24, isSurface = false)
        "profile.detailValueColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)
        "profile.actionButtonBgColor" -> TokenIconSpec(R.drawable.ic_edit_24, isSurface = true)
        "profile.actionButtonTextColor" -> TokenIconSpec(R.drawable.ic_theme_token_text_24, isSurface = false)

        // AI Studio & AI Chat
        "aiStudio.accentColor" -> TokenIconSpec(R.drawable.ic_sparkles_24, isSurface = false)
        "aiStudio.activeGreenColor" -> TokenIconSpec(R.drawable.ic_check_double_16, isSurface = false)
        "aiStudio.surfaceColor" -> TokenIconSpec(R.drawable.ic_theme_token_surface_24, isSurface = true)
        "aiStudio.cardStrokeColor" -> TokenIconSpec(R.drawable.ic_theme_token_border_24, isSurface = false)
        "aiStudio.sidebarBgColor" -> TokenIconSpec(R.drawable.ic_theme_token_toolbar_24, isSurface = true)
        "aiStudio.mediaCardBgColor" -> TokenIconSpec(R.drawable.ic_image_24, isSurface = true)
        "aiStudio.mediaCardStrokeColor" -> TokenIconSpec(R.drawable.ic_theme_token_border_24, isSurface = false)
        "aiStudio.actionButtonColor" -> TokenIconSpec(R.drawable.ic_theme_token_pill_24, isSurface = false)
        "aiStudio.codeBlockBgColor" -> TokenIconSpec(R.drawable.ic_edit_24, isSurface = true)

        else -> TokenIconSpec(R.drawable.ic_palette_24, isSurface = false)
    }

    @DrawableRes
    fun forComponentChip(componentId: String): Int = when (componentId) {
        ThemeConfig.COMPONENT_CARD -> R.drawable.ic_theme_token_surface_24
        ThemeConfig.COMPONENT_BUTTON_PRIMARY -> R.drawable.ic_theme_token_pill_24
        ThemeConfig.COMPONENT_BUTTON_TONAL -> R.drawable.ic_theme_token_pill_24
        ThemeConfig.COMPONENT_LIST_ITEM -> R.drawable.ic_subtitles_24
        ThemeConfig.COMPONENT_BADGE -> R.drawable.ic_notifications_24
        ThemeConfig.COMPONENT_DIALOG -> R.drawable.ic_theme_token_toolbar_24
        else -> R.drawable.ic_palette_24
    }
}
