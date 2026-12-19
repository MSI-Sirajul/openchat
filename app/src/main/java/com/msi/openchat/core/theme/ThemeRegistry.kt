package com.msi.openchat.core.theme

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R

enum class ThemeCategory(
    val key: String,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int
) {
    HOME("home", R.string.theme_tab_home, R.drawable.ic_home_24),
    TITLE_BAR("title_bar", R.string.theme_tab_title_bar, R.drawable.ic_theme_token_toolbar_24),
    BOTTOM_NAV("bottom_nav", R.string.theme_tab_bottom_nav, R.drawable.ic_theme_token_bottom_nav_24),
    CHAT_BAR("chat_bar", R.string.theme_tab_chat_bar, R.drawable.ic_wallpaper_24),
    BUBBLES("bubbles", R.string.theme_tab_bubbles, R.drawable.ic_chat_24),
    COMPOSER("composer", R.string.theme_tab_composer, R.drawable.ic_edit_24),
    PROFILE("profile", R.string.theme_tab_profile, R.drawable.ic_person_24),
    AI_STUDIO("ai_studio", R.string.theme_tab_ai_studio, R.drawable.ic_sparkles_24),
    COMPONENTS("components", R.string.theme_tab_components, R.drawable.ic_widgets_24)
}

data class ThemeTokenDescriptor(
    val id: String,
    val category: ThemeCategory,
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int? = null,
    val supportsAlpha: Boolean = false,
    val contrastHint: String? = null,
    val readRaw: (ThemeConfig) -> Int?,
    val readResolved: (ResolvedTheme) -> Int,
    val readContrastPartner: ((ResolvedTheme) -> Int)? = null,
    val write: (ThemeConfig, Int?) -> ThemeConfig
)

data class ComponentSpec(
    val id: String,
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int
)

object ThemeRegistry {

    val componentSpecs: List<ComponentSpec> = listOf(
        ComponentSpec(
            id = ThemeConfig.COMPONENT_CARD,
            labelRes = R.string.theme_component_card,
            descriptionRes = R.string.theme_component_card_desc
        ),
        ComponentSpec(
            id = ThemeConfig.COMPONENT_BUTTON_PRIMARY,
            labelRes = R.string.theme_component_button_primary,
            descriptionRes = R.string.theme_component_button_primary_desc
        ),
        ComponentSpec(
            id = ThemeConfig.COMPONENT_BUTTON_TONAL,
            labelRes = R.string.theme_component_button_tonal,
            descriptionRes = R.string.theme_component_button_tonal_desc
        ),
        ComponentSpec(
            id = ThemeConfig.COMPONENT_LIST_ITEM,
            labelRes = R.string.theme_component_list_item,
            descriptionRes = R.string.theme_component_list_item_desc
        ),
        ComponentSpec(
            id = ThemeConfig.COMPONENT_BADGE,
            labelRes = R.string.theme_component_badge,
            descriptionRes = R.string.theme_component_badge_desc
        ),
        ComponentSpec(
            id = ThemeConfig.COMPONENT_DIALOG,
            labelRes = R.string.theme_component_dialog,
            descriptionRes = R.string.theme_component_dialog_desc
        )
    )

    val colorTokens: List<ThemeTokenDescriptor> = listOf(
        // ---------------- HOME (Global Palette + Home Base) ----------------
        ThemeTokenDescriptor(
            id = "global.backgroundColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_background,
            readRaw = { it.global.backgroundColor },
            readResolved = { it.global.background },
            readContrastPartner = { it.global.primaryText },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(backgroundColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.surfaceColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_surface,
            readRaw = { it.global.surfaceColor },
            readResolved = { it.global.surface },
            readContrastPartner = { it.global.primaryText },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(surfaceColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.surfaceVariantColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_surface_variant,
            readRaw = { it.global.surfaceVariantColor },
            readResolved = { it.global.surfaceVariant },
            readContrastPartner = { it.global.primaryText },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(surfaceVariantColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.primaryColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_primary,
            readRaw = { it.global.primaryColor },
            readResolved = { it.global.primary },
            readContrastPartner = { it.global.surface },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(primaryColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.secondaryColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_secondary,
            readRaw = { it.global.secondaryColor },
            readResolved = { it.global.secondary },
            readContrastPartner = { it.global.surface },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(secondaryColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.accentColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_accent,
            readRaw = { it.global.accentColor },
            readResolved = { it.global.accent },
            readContrastPartner = { it.global.surface },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(accentColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.primaryTextColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_primary_text,
            readRaw = { it.global.primaryTextColor },
            readResolved = { it.global.primaryText },
            readContrastPartner = { it.global.surface },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(primaryTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.secondaryTextColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_secondary_text,
            readRaw = { it.global.secondaryTextColor },
            readResolved = { it.global.secondaryText },
            readContrastPartner = { it.global.surface },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(secondaryTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "global.dividerColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_global_divider,
            supportsAlpha = true,
            readRaw = { it.global.dividerColor },
            readResolved = { it.global.divider },
            write = { cfg, v -> cfg.copy(global = cfg.global.copy(dividerColor = v)) }
        ),

        // ---------------- TITLE BAR (Home & Chat Toolbars) ----------------
        ThemeTokenDescriptor(
            id = "home.toolbarBackgroundColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_toolbar_bg,
            readRaw = { it.home.toolbarBackgroundColor },
            readResolved = { it.home.toolbarBackground },
            readContrastPartner = { it.home.toolbarTitle },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarBackgroundColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.toolbarTitleColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_toolbar_title,
            readRaw = { it.home.toolbarTitleColor },
            readResolved = { it.home.toolbarTitle },
            readContrastPartner = { it.home.toolbarBackground },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarTitleColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.toolbarSubtitleColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_toolbar_subtitle,
            readRaw = { it.home.toolbarSubtitleColor },
            readResolved = { it.home.toolbarSubtitle },
            readContrastPartner = { it.home.toolbarBackground },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarSubtitleColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.toolbarProfileRingColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_profile_ring,
            supportsAlpha = true,
            readRaw = { it.home.toolbarProfileRingColor },
            readResolved = { it.home.toolbarProfileRing },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarProfileRingColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.toolbarAiIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_ai_icon,
            readRaw = { it.home.toolbarAiIconColor },
            readResolved = { it.home.toolbarAiIcon },
            readContrastPartner = { it.home.toolbarBackground },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarAiIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.toolbarRequestsIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_requests_icon,
            readRaw = { it.home.toolbarRequestsIconColor },
            readResolved = { it.home.toolbarRequestsIcon },
            readContrastPartner = { it.home.toolbarBackground },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarRequestsIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.toolbarSettingsIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_home_settings_icon,
            readRaw = { it.home.toolbarSettingsIconColor },
            readResolved = { it.home.toolbarSettingsIcon },
            readContrastPartner = { it.home.toolbarBackground },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(toolbarSettingsIconColor = v)) }
        ),

        // ---------------- BOTTOM NAV ----------------
        ThemeTokenDescriptor(
            id = "home.bottomNavBgColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_nav_bg,
            readRaw = { it.home.bottomNavBgColor },
            readResolved = { it.home.bottomNavBg },
            readContrastPartner = { it.home.bottomNavSelectedIcon },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(bottomNavBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.bottomNavSelectedIconColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_nav_selected_icon,
            readRaw = { it.home.bottomNavSelectedIconColor },
            readResolved = { it.home.bottomNavSelectedIcon },
            readContrastPartner = { it.home.bottomNavBg },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(bottomNavSelectedIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.bottomNavUnselectedIconColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_nav_unselected_icon,
            readRaw = { it.home.bottomNavUnselectedIconColor },
            readResolved = { it.home.bottomNavUnselectedIcon },
            readContrastPartner = { it.home.bottomNavBg },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(bottomNavUnselectedIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.bottomNavSelectedTextColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_nav_selected_text,
            readRaw = { it.home.bottomNavSelectedTextColor },
            readResolved = { it.home.bottomNavSelectedText },
            readContrastPartner = { it.home.bottomNavBg },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(bottomNavSelectedTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.bottomNavUnselectedTextColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_nav_unselected_text,
            readRaw = { it.home.bottomNavUnselectedTextColor },
            readResolved = { it.home.bottomNavUnselectedText },
            readContrastPartner = { it.home.bottomNavBg },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(bottomNavUnselectedTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.bottomNavIndicatorColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_nav_indicator,
            supportsAlpha = true,
            readRaw = { it.home.bottomNavIndicatorColor },
            readResolved = { it.home.bottomNavIndicator },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(bottomNavIndicatorColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.searchBgColor",
            category = ThemeCategory.HOME,
            labelRes = R.string.theme_token_home_search_bg,
            readRaw = { it.home.searchBgColor },
            readResolved = { it.home.searchBg },
            readContrastPartner = { it.home.searchText },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(searchBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.fabBgColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_fab_bg,
            readRaw = { it.home.fabBgColor },
            readResolved = { it.home.fabBg },
            readContrastPartner = { it.home.fabIcon },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(fabBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "home.fabIconColor",
            category = ThemeCategory.BOTTOM_NAV,
            labelRes = R.string.theme_token_home_fab_icon,
            readRaw = { it.home.fabIconColor },
            readResolved = { it.home.fabIcon },
            readContrastPartner = { it.home.fabBg },
            write = { cfg, v -> cfg.copy(home = cfg.home.copy(fabIconColor = v)) }
        ),

        // ---------------- TITLE BAR (Chat Toolbar Tokens) ----------------
        ThemeTokenDescriptor(
            id = "chat.toolbarBackgroundColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_toolbar_bg,
            readRaw = { it.chat.toolbarBackgroundColor },
            readResolved = { it.chat.toolbarBackground },
            readContrastPartner = { it.chat.toolbarTitle },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarBackgroundColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.toolbarTitleColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_toolbar_title,
            readRaw = { it.chat.toolbarTitleColor },
            readResolved = { it.chat.toolbarTitle },
            readContrastPartner = { it.chat.toolbarBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarTitleColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.toolbarSubtitleColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_toolbar_subtitle,
            readRaw = { it.chat.toolbarSubtitleColor },
            readResolved = { it.chat.toolbarSubtitle },
            readContrastPartner = { it.chat.toolbarBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarSubtitleColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.toolbarBackIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_back_icon,
            readRaw = { it.chat.toolbarBackIconColor },
            readResolved = { it.chat.toolbarBackIcon },
            readContrastPartner = { it.chat.toolbarBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarBackIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.toolbarAudioCallIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_audio_call_icon,
            readRaw = { it.chat.toolbarAudioCallIconColor },
            readResolved = { it.chat.toolbarAudioCallIcon },
            readContrastPartner = { it.chat.toolbarBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarAudioCallIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.toolbarVideoCallIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_video_call_icon,
            readRaw = { it.chat.toolbarVideoCallIconColor },
            readResolved = { it.chat.toolbarVideoCallIcon },
            readContrastPartner = { it.chat.toolbarBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarVideoCallIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.toolbarOverflowIconColor",
            category = ThemeCategory.TITLE_BAR,
            labelRes = R.string.theme_token_chat_overflow_icon,
            readRaw = { it.chat.toolbarOverflowIconColor },
            readResolved = { it.chat.toolbarOverflowIcon },
            readContrastPartner = { it.chat.toolbarBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(toolbarOverflowIconColor = v)) }
        ),

        // ---------------- CHAT BAR (Background / Wallpaper) ----------------
        ThemeTokenDescriptor(
            id = "chat.chatBackgroundColor",
            category = ThemeCategory.CHAT_BAR,
            labelRes = R.string.theme_token_chat_bg_color,
            readRaw = { it.chat.chatBackgroundColor },
            readResolved = { it.chat.chatBackground },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(chatBackgroundColor = v)) }
        ),

        // ---------------- COMPOSER ----------------
        ThemeTokenDescriptor(
            id = "chat.composerBgColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_composer_bg,
            readRaw = { it.chat.composerBgColor },
            readResolved = { it.chat.composerBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerInputBgColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_input_bg,
            readRaw = { it.chat.composerInputBgColor },
            readResolved = { it.chat.composerInputBg },
            readContrastPartner = { it.chat.composerText },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerInputBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerInputBorderColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_input_border,
            readRaw = { it.chat.composerInputBorderColor },
            readResolved = { it.chat.composerInputBorder },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerInputBorderColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerTextColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_input_text,
            readRaw = { it.chat.composerTextColor },
            readResolved = { it.chat.composerText },
            readContrastPartner = { it.chat.composerInputBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerHintColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_input_hint,
            readRaw = { it.chat.composerHintColor },
            readResolved = { it.chat.composerHint },
            readContrastPartner = { it.chat.composerInputBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerHintColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerCursorColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_input_cursor,
            readRaw = { it.chat.composerCursorColor },
            readResolved = { it.chat.composerCursor },
            readContrastPartner = { it.chat.composerInputBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerCursorColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerAttachIconColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_attach_icon,
            readRaw = { it.chat.composerAttachIconColor },
            readResolved = { it.chat.composerAttachIcon },
            readContrastPartner = { it.chat.composerBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerAttachIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerAiIconColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_ai_icon,
            readRaw = { it.chat.composerAiIconColor },
            readResolved = { it.chat.composerAiIcon },
            readContrastPartner = { it.chat.composerBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerAiIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerSendBgColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_send_bg,
            readRaw = { it.chat.composerSendBgColor },
            readResolved = { it.chat.composerSendBg },
            readContrastPartner = { it.chat.composerSendIcon },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerSendBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "chat.composerSendIconColor",
            category = ThemeCategory.COMPOSER,
            labelRes = R.string.theme_token_chat_send_icon,
            readRaw = { it.chat.composerSendIconColor },
            readResolved = { it.chat.composerSendIcon },
            readContrastPartner = { it.chat.composerSendBg },
            write = { cfg, v -> cfg.copy(chat = cfg.chat.copy(composerSendIconColor = v)) }
        ),

        // ---------------- BUBBLES ----------------
        ThemeTokenDescriptor(
            id = "bubbles.incomingBgColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_incoming_bg,
            readRaw = { it.bubbles.incomingBgColor },
            readResolved = { it.bubbles.incomingBg },
            readContrastPartner = { it.bubbles.incomingText },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(incomingBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.incomingTextColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_incoming_text,
            readRaw = { it.bubbles.incomingTextColor },
            readResolved = { it.bubbles.incomingText },
            readContrastPartner = { it.bubbles.incomingBg },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(incomingTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.outgoingBgColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_outgoing_bg,
            readRaw = { it.bubbles.outgoingBgColor },
            readResolved = { it.bubbles.outgoingBg },
            readContrastPartner = { it.bubbles.outgoingText },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(outgoingBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.outgoingTextColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_outgoing_text,
            readRaw = { it.bubbles.outgoingTextColor },
            readResolved = { it.bubbles.outgoingText },
            readContrastPartner = { it.bubbles.outgoingBg },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(outgoingTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.timestampIncomingColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_ts_incoming,
            readRaw = { it.bubbles.timestampIncomingColor },
            readResolved = { it.bubbles.timestampIncoming },
            readContrastPartner = { it.chat.chatBackground },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(timestampIncomingColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.timestampOutgoingColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_ts_outgoing,
            readRaw = { it.bubbles.timestampOutgoingColor },
            readResolved = { it.bubbles.timestampOutgoing },
            readContrastPartner = { it.chat.chatBackground },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(timestampOutgoingColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.deliveredTickColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_delivered_tick,
            readRaw = { it.bubbles.deliveredTickColor },
            readResolved = { it.bubbles.deliveredTick },
            readContrastPartner = { it.chat.chatBackground },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(deliveredTickColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.readReceiptColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_read_receipt,
            readRaw = { it.bubbles.readReceiptColor },
            readResolved = { it.bubbles.readReceipt },
            readContrastPartner = { it.chat.chatBackground },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(readReceiptColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.voiceAccentColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_voice_accent,
            readRaw = { it.bubbles.voiceAccentColor },
            readResolved = { it.bubbles.voiceAccent },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(voiceAccentColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.dateCapsuleBgColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_date_bg,
            readRaw = { it.bubbles.dateCapsuleBgColor },
            readResolved = { it.bubbles.dateCapsuleBg },
            readContrastPartner = { it.bubbles.dateCapsuleText },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(dateCapsuleBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "bubbles.dateCapsuleTextColor",
            category = ThemeCategory.BUBBLES,
            labelRes = R.string.theme_token_bubble_date_text,
            readRaw = { it.bubbles.dateCapsuleTextColor },
            readResolved = { it.bubbles.dateCapsuleText },
            readContrastPartner = { it.bubbles.dateCapsuleBg },
            write = { cfg, v -> cfg.copy(bubbles = cfg.bubbles.copy(dateCapsuleTextColor = v)) }
        ),

        // ---------------- PROFILE ----------------
        ThemeTokenDescriptor(
            id = "profile.screenBgColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_bg,
            readRaw = { it.profile.screenBgColor },
            readResolved = { it.profile.screenBg },
            readContrastPartner = { it.profile.nameText },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(screenBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.headerWaveColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_wave,
            readRaw = { it.profile.headerWaveColor },
            readResolved = { it.profile.headerWaveAccent },
            readContrastPartner = { it.profile.topBarIcon },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(headerWaveColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.topBarIconColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_top_icons,
            readRaw = { it.profile.topBarIconColor },
            readResolved = { it.profile.topBarIcon },
            readContrastPartner = { it.profile.statusBarColor },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(topBarIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.avatarRingColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_avatar_ring,
            readRaw = { it.profile.avatarRingColor },
            readResolved = { it.profile.avatarRing },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(avatarRingColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.cameraBadgeBgColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_camera_bg,
            readRaw = { it.profile.cameraBadgeBgColor },
            readResolved = { it.profile.cameraBadgeBg },
            readContrastPartner = { it.profile.cameraBadgeIcon },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(cameraBadgeBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.cameraBadgeIconColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_camera_icon,
            readRaw = { it.profile.cameraBadgeIconColor },
            readResolved = { it.profile.cameraBadgeIcon },
            readContrastPartner = { it.profile.cameraBadgeBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(cameraBadgeIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.nameTextColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_name_text,
            readRaw = { it.profile.nameTextColor },
            readResolved = { it.profile.nameText },
            readContrastPartner = { it.profile.screenBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(nameTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.usernameTextColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_username_text,
            readRaw = { it.profile.usernameTextColor },
            readResolved = { it.profile.usernameText },
            readContrastPartner = { it.profile.screenBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(usernameTextColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.cardBgColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_card_bg,
            readRaw = { it.profile.cardBgColor },
            readResolved = { it.profile.cardBg },
            readContrastPartner = { it.profile.detailValue },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(cardBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.cardStrokeColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_card_stroke,
            supportsAlpha = true,
            readRaw = { it.profile.cardStrokeColor },
            readResolved = { it.profile.cardStroke },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(cardStrokeColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.detailIconColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_detail_icon,
            readRaw = { it.profile.detailIconColor },
            readResolved = { it.profile.detailIcon },
            readContrastPartner = { it.profile.cardBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(detailIconColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.detailLabelColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_detail_label,
            readRaw = { it.profile.detailLabelColor },
            readResolved = { it.profile.detailLabel },
            readContrastPartner = { it.profile.cardBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(detailLabelColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.detailValueColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_detail_value,
            readRaw = { it.profile.detailValueColor },
            readResolved = { it.profile.detailValue },
            readContrastPartner = { it.profile.cardBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(detailValueColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.actionButtonBgColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_action_bg,
            readRaw = { it.profile.actionButtonBgColor },
            readResolved = { it.profile.actionButtonBg },
            readContrastPartner = { it.profile.actionButtonText },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(actionButtonBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "profile.actionButtonTextColor",
            category = ThemeCategory.PROFILE,
            labelRes = R.string.theme_token_profile_action_text,
            readRaw = { it.profile.actionButtonTextColor },
            readResolved = { it.profile.actionButtonText },
            readContrastPartner = { it.profile.actionButtonBg },
            write = { cfg, v -> cfg.copy(profile = cfg.profile.copy(actionButtonTextColor = v)) }
        ),

        // ---------------- AI STUDIO & AI CHAT ----------------
        ThemeTokenDescriptor(
            id = "aiStudio.accentColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_accent,
            readRaw = { it.aiStudio.accentColor },
            readResolved = { it.aiStudio.accent },
            readContrastPartner = { it.aiStudio.surface },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(accentColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.activeGreenColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_active_green,
            readRaw = { it.aiStudio.activeGreenColor },
            readResolved = { it.aiStudio.activeGreen },
            readContrastPartner = { it.aiStudio.surface },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(activeGreenColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.surfaceColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_surface,
            readRaw = { it.aiStudio.surfaceColor },
            readResolved = { it.aiStudio.surface },
            readContrastPartner = { it.global.primaryText },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(surfaceColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.cardStrokeColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_card_stroke,
            supportsAlpha = true,
            readRaw = { it.aiStudio.cardStrokeColor },
            readResolved = { it.aiStudio.cardStroke },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(cardStrokeColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.sidebarBgColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_sidebar_bg,
            readRaw = { it.aiStudio.sidebarBgColor },
            readResolved = { it.aiStudio.sidebarBg },
            readContrastPartner = { it.global.primaryText },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(sidebarBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.mediaCardBgColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_media_card_bg,
            readRaw = { it.aiStudio.mediaCardBgColor },
            readResolved = { it.aiStudio.mediaCardBg },
            readContrastPartner = { it.global.primaryText },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(mediaCardBgColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.mediaCardStrokeColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_media_card_stroke,
            supportsAlpha = true,
            readRaw = { it.aiStudio.mediaCardStrokeColor },
            readResolved = { it.aiStudio.mediaCardStroke },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(mediaCardStrokeColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.actionButtonColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_action_button,
            readRaw = { it.aiStudio.actionButtonColor },
            readResolved = { it.aiStudio.actionButton },
            readContrastPartner = { it.bubbles.incomingBg },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(actionButtonColor = v)) }
        ),
        ThemeTokenDescriptor(
            id = "aiStudio.codeBlockBgColor",
            category = ThemeCategory.AI_STUDIO,
            labelRes = R.string.theme_token_ai_code_block_bg,
            readRaw = { it.aiStudio.codeBlockBgColor },
            readResolved = { it.aiStudio.codeBlockBg },
            readContrastPartner = { it.bubbles.incomingText },
            write = { cfg, v -> cfg.copy(aiStudio = cfg.aiStudio.copy(codeBlockBgColor = v)) }
        )
    )

    fun tokensForCategory(category: ThemeCategory): List<ThemeTokenDescriptor> {
        return colorTokens.filter { it.category == category }
    }

    fun findToken(id: String): ThemeTokenDescriptor? {
        return colorTokens.firstOrNull { it.id == id }
    }
}
