package com.msi.openchat.core.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.R
import com.msi.openchat.core.security.SessionManager

data class ResolvedGlobalTheme(
    @ColorInt val background: Int,
    @ColorInt val surface: Int,
    @ColorInt val surfaceVariant: Int,
    @ColorInt val primary: Int,
    @ColorInt val onPrimary: Int,
    @ColorInt val secondary: Int,
    @ColorInt val accent: Int,
    @ColorInt val primaryText: Int,
    @ColorInt val secondaryText: Int,
    @ColorInt val divider: Int,
    @ColorInt val cardStroke: Int,
    @ColorInt val error: Int,
    @ColorInt val online: Int,
    @ColorInt val avatarBg: Int,
    @ColorInt val avatarText: Int,
    val wallpaper: WallpaperConfig
)

data class ResolvedHomeTheme(
    val showNavLabels: Boolean,
    val toolbarSubtitleText: String?,
    @ColorInt val toolbarBackground: Int,
    @ColorInt val toolbarTitle: Int,
    @ColorInt val toolbarSubtitle: Int,
    @ColorInt val toolbarProfileRing: Int,
    @ColorInt val toolbarAiIcon: Int,
    @ColorInt val toolbarRequestsIcon: Int,
    @ColorInt val toolbarSettingsIcon: Int,
    @ColorInt val toolbarSelectionIcon: Int,
    @ColorInt val searchBg: Int,
    @ColorInt val searchStroke: Int,
    @ColorInt val searchText: Int,
    @ColorInt val searchHint: Int,
    @ColorInt val searchIcon: Int,
    @ColorInt val bottomNavBg: Int,
    @ColorInt val bottomNavSelectedIcon: Int,
    @ColorInt val bottomNavUnselectedIcon: Int,
    @ColorInt val bottomNavSelectedText: Int,
    @ColorInt val bottomNavUnselectedText: Int,
    @ColorInt val bottomNavIndicator: Int,
    @ColorInt val bottomNavDivider: Int,
    @ColorInt val bottomNavRipple: Int,
    @ColorInt val fabBg: Int,
    @ColorInt val fabIcon: Int,
    @ColorInt val badgeBg: Int,
    @ColorInt val badgeText: Int,
    @ColorInt val listSelectedBg: Int
)

data class ResolvedChatTheme(
    @ColorInt val toolbarBackground: Int,
    @ColorInt val toolbarTitle: Int,
    @ColorInt val toolbarSubtitle: Int,
    @ColorInt val toolbarBackIcon: Int,
    @ColorInt val toolbarAudioCallIcon: Int,
    @ColorInt val toolbarVideoCallIcon: Int,
    @ColorInt val toolbarOverflowIcon: Int,
    @ColorInt val chatBackground: Int,
    val effectiveWallpaper: WallpaperConfig,
    val hasExplicitChatBackgroundColor: Boolean,
    @ColorInt val composerBg: Int,
    @ColorInt val composerInputBg: Int,
    @ColorInt val composerInputBorder: Int,
    @ColorInt val composerText: Int,
    @ColorInt val composerHint: Int,
    @ColorInt val composerCursor: Int,
    @ColorInt val composerAttachIcon: Int,
    @ColorInt val composerAiIcon: Int,
    @ColorInt val composerCameraIcon: Int,
    @ColorInt val composerEmojiIcon: Int,
    @ColorInt val composerSendBg: Int,
    @ColorInt val composerSendIcon: Int,
    @ColorInt val divider: Int
)

data class ResolvedBubbleTheme(
    @ColorInt val incomingBg: Int,
    @ColorInt val incomingText: Int,
    @ColorInt val outgoingBg: Int,
    @ColorInt val outgoingText: Int,
    @ColorInt val timestampIncoming: Int,
    @ColorInt val timestampOutgoing: Int,
    @ColorInt val sentTick: Int,
    @ColorInt val deliveredTick: Int,
    @ColorInt val readReceipt: Int,
    @ColorInt val failedIndicator: Int,
    @ColorInt val voiceAccent: Int,
    @ColorInt val fileIcon: Int,
    @ColorInt val dateCapsuleBg: Int,
    @ColorInt val dateCapsuleText: Int,
    @ColorInt val senderName: Int,
    @ColorInt val mediaContainerBg: Int,
    val cornerRadiusDp: Float,
    val sizeScale: Float,
    val transparencyPercent: Float,
    val horizontalPaddingDp: Float,
    val verticalPaddingDp: Float,
    val itemSpacingDp: Float,
    val maxWidthPercent: Int,
    val cornerStyle: BubbleCornerStyle
) {
    val styleFingerprint: Int
        get() = hashCode()
}

data class ResolvedProfileTheme(
    @ColorInt val screenBg: Int,
    @ColorInt val statusBarColor: Int,
    @ColorInt val headerWaveAccent: Int,
    @ColorInt val headerWaveLight: Int,
    @ColorInt val headerWaveMid: Int,
    @ColorInt val topBarIcon: Int,
    @ColorInt val avatarRing: Int,
    @ColorInt val avatarBg: Int,
    @ColorInt val cameraBadgeBg: Int,
    @ColorInt val cameraBadgeIcon: Int,
    @ColorInt val nameText: Int,
    @ColorInt val usernameText: Int,
    @ColorInt val cardBg: Int,
    @ColorInt val cardStroke: Int,
    @ColorInt val divider: Int,
    @ColorInt val detailIcon: Int,
    @ColorInt val detailLabel: Int,
    @ColorInt val detailValue: Int,
    @ColorInt val actionButtonBg: Int,
    @ColorInt val actionButtonText: Int,
    val showHeaderWave: Boolean,
    val cardCornerRadiusDp: Float,
    val hasExplicitCardBg: Boolean = false
)

data class ResolvedAiStudioTheme(
    @ColorInt val accent: Int,
    @ColorInt val activeGreen: Int,
    @ColorInt val surface: Int,
    @ColorInt val cardStroke: Int,
    @ColorInt val sidebarBg: Int,
    @ColorInt val mediaCardBg: Int,
    @ColorInt val mediaCardStroke: Int,
    @ColorInt val actionButton: Int,
    @ColorInt val codeBlockBg: Int,
    val mediaCornerRadiusDp: Float,
    val showMediaBorders: Boolean
)

data class ResolvedComponentTheme(
    @ColorInt val backgroundColor: Int,
    @ColorInt val textColor: Int,
    @ColorInt val secondaryTextColor: Int,
    @ColorInt val iconColor: Int,
    @ColorInt val accentColor: Int,
    @ColorInt val borderColor: Int,
    val cornerRadiusDp: Float
)

data class ResolvedGlassTheme(
    val enabled: Boolean,
    val strengthPercent: Float,
    val strengthFraction: Float,
    val cardFillAlpha: Int,
    val panelFillAlpha: Int,
    val dialogFillAlpha: Int,
    val rimStrokeAlpha: Int,
    val wallpaperBlurDp: Float,
    val dialogBlurPx: Int
)

data class ResolvedTheme(
    val mode: AppThemeMode,
    val isDark: Boolean,
    val isAmoled: Boolean,
    val configHash: Int,
    val global: ResolvedGlobalTheme,
    val home: ResolvedHomeTheme,
    val chat: ResolvedChatTheme,
    val bubbles: ResolvedBubbleTheme,
    val profile: ResolvedProfileTheme,
    val components: Map<String, ResolvedComponentTheme>,
    val glass: ResolvedGlassTheme = ResolvedGlassTheme(
        enabled = true,
        strengthPercent = GlobalThemeTokens.DEFAULT_GLASS_EFFECT_PERCENT,
        strengthFraction = GlobalThemeTokens.DEFAULT_GLASS_EFFECT_PERCENT / 100f,
        cardFillAlpha = 230,
        panelFillAlpha = 224,
        dialogFillAlpha = 226,
        rimStrokeAlpha = 113,
        wallpaperBlurDp = 3.94f,
        dialogBlurPx = 16
    ),
    val aiStudio: ResolvedAiStudioTheme = ResolvedAiStudioTheme(
        accent = global.primary,
        activeGreen = if (isDark) Color.parseColor("#22C55E") else Color.parseColor("#16A34A"),
        surface = global.surface,
        cardStroke = global.cardStroke,
        sidebarBg = global.surface,
        mediaCardBg = if (isDark) ColorUtils.blendARGB(global.surface, Color.WHITE, 0.05f)
            else ColorUtils.blendARGB(global.surface, Color.BLACK, 0.02f),
        mediaCardStroke = ColorUtils.setAlphaComponent(global.divider, if (isDark) 150 else 170),
        actionButton = global.primary,
        codeBlockBg = if (isDark) ColorUtils.blendARGB(global.surfaceVariant, Color.BLACK, 0.42f)
            else ColorUtils.blendARGB(global.surfaceVariant, global.primary, 0.05f),
        mediaCornerRadiusDp = AiStudioThemeTokens.DEFAULT_MEDIA_CORNER_RADIUS_DP,
        showMediaBorders = true
    )
) {
    fun component(componentId: String): ResolvedComponentTheme {
        return components[componentId] ?: ResolvedComponentTheme(
            backgroundColor = global.surface,
            textColor = global.primaryText,
            secondaryTextColor = global.secondaryText,
            iconColor = global.primary,
            accentColor = global.accent,
            borderColor = global.cardStroke,
            cornerRadiusDp = 16f
        )
    }
}

class ThemeResolver {

    private data class CacheKey(val configHash: Int, val isDark: Boolean, val amoled: Boolean)

    @Volatile
    private var cachedKey: CacheKey? = null
    @Volatile
    private var cachedResolved: ResolvedTheme? = null

    fun resolve(context: Context, config: ThemeConfig, forceIsDark: Boolean? = null): ResolvedTheme {
        val isDark = forceIsDark ?: resolveEffectiveIsDark(context, config.mode)
        val isAmoled = (config.mode != AppThemeMode.LIGHT) && isDark && config.global.amoledPureBlack
        val key = CacheKey(config.hashCode(), isDark, isAmoled)
        val existing = cachedResolved
        if (existing != null && cachedKey == key) {
            return existing
        }

        val paletteCtx = createConfigurationContextForMode(context, isDark)
        val resolved = buildResolvedTheme(paletteCtx, config, isDark, isAmoled)
        cachedKey = key
        cachedResolved = resolved
        return resolved
    }

    fun invalidateCache() {
        cachedKey = null
        cachedResolved = null
    }

    private fun resolveEffectiveIsDark(context: Context, mode: AppThemeMode): Boolean {
        return when (mode) {
            AppThemeMode.DARK -> true
            AppThemeMode.LIGHT -> false
            AppThemeMode.SYSTEM -> {
                val flags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                flags == Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    private fun createConfigurationContextForMode(context: Context, isDark: Boolean): Context {
        val targetMask = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val currentMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (currentMask == targetMask) return context
        val conf = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or targetMask
        }
        return context.createConfigurationContext(conf)
    }

    private fun buildResolvedTheme(
        ctx: Context,
        config: ThemeConfig,
        isDark: Boolean,
        isAmoled: Boolean
    ): ResolvedTheme {
        fun c(@ColorRes resId: Int): Int = ContextCompat.getColor(ctx, resId)

        val g = config.global
        val h = config.home
        val ch = config.chat
        val b = config.bubbles
        val p = config.profile

        // 1. Base palette per mode (Light / Dark / Pure Black AMOLED)
        val baseBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.color_background)
        val baseSurface = if (isAmoled) c(R.color.amoled_surface_elevated) else c(R.color.color_surface)
        val baseSurfaceVar = if (isAmoled) c(R.color.amoled_surface_variant) else c(R.color.color_surface_variant)
        val basePrimary = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_primary)
        val baseOnPrimary = if (isAmoled) c(R.color.amoled_black) else c(R.color.color_on_primary)
        val baseSecondary = if (isAmoled) c(R.color.amoled_white_subtle) else c(R.color.color_primary_accent)
        val baseAccent = if (isAmoled) c(R.color.amoled_white) else c(R.color.oc_blue)
        val baseTextPrimary = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_primary_text)
        val baseTextSecondary = if (isAmoled) c(R.color.amoled_white_secondary) else c(R.color.color_secondary_text)
        val baseDivider = if (isAmoled) c(R.color.amoled_divider) else c(R.color.color_divider)
        val baseStroke = if (isAmoled) c(R.color.amoled_stroke) else c(R.color.color_divider)
        val baseError = if (isAmoled) c(R.color.amoled_error) else c(R.color.color_error)
        val baseOnline = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_status_online)
        val baseAvatarBg = if (isAmoled) c(R.color.amoled_surface_variant) else c(R.color.color_avatar_bg)
        val baseAvatarText = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_avatar_text)

        val resolvedPrimary = g.primaryColor ?: basePrimary
        val resolvedOnPrimary = if (g.primaryColor != null) suggestReadableOnColor(resolvedPrimary) else baseOnPrimary
        val resolvedSecondary = g.secondaryColor ?: baseSecondary
        val resolvedAccent = g.accentColor ?: g.primaryColor ?: baseAccent
        val resolvedBg = g.backgroundColor ?: baseBg
        val resolvedSurface = g.surfaceColor ?: baseSurface
        val resolvedSurfaceVariant = g.surfaceVariantColor ?: baseSurfaceVar
        val resolvedPrimaryText = g.primaryTextColor ?: baseTextPrimary
        val resolvedSecondaryText = g.secondaryTextColor ?: baseTextSecondary
        val resolvedDivider = g.dividerColor ?: baseDivider
        val resolvedCardStroke = g.cardStrokeColor ?: g.dividerColor ?: baseStroke
        val resolvedError = g.errorColor ?: baseError
        val resolvedOnline = g.onlineColor ?: baseOnline

        val resolvedGlobal = ResolvedGlobalTheme(
            background = resolvedBg,
            surface = resolvedSurface,
            surfaceVariant = resolvedSurfaceVariant,
            primary = resolvedPrimary,
            onPrimary = resolvedOnPrimary,
            secondary = resolvedSecondary,
            accent = resolvedAccent,
            primaryText = resolvedPrimaryText,
            secondaryText = resolvedSecondaryText,
            divider = resolvedDivider,
            cardStroke = resolvedCardStroke,
            error = resolvedError,
            online = resolvedOnline,
            avatarBg = baseAvatarBg,
            avatarText = g.primaryColor ?: baseAvatarText,
            wallpaper = g.wallpaper
        )

        // 2. Home screen cascading resolution
        val defaultHomeToolbarBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.oc_toolbar_start)
        val defaultHomeToolbarFg = if (isAmoled) c(R.color.amoled_white) else c(R.color.openchat_tittle_bar)
        val defaultHomeToolbarSub = if (isAmoled) c(R.color.amoled_white_secondary) else c(R.color.oc_text_secondary)
        val defaultHomeRing = if (isAmoled) c(R.color.amoled_avatar_ring) else c(R.color.oc_toolbar_avatar_ring)
        val defaultHomeBottomBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.oc_bottom_nav_bg)
        val defaultHomeNavSel = if (isAmoled) c(R.color.amoled_white) else c(R.color.oc_nav_selected)
        val defaultHomeNavUnsel = if (isAmoled) c(R.color.amoled_white_muted) else c(R.color.oc_bottom_nav_unselected)
        val defaultHomeNavInd = if (isAmoled) c(R.color.amoled_surface_card_hover) else c(R.color.oc_bottom_nav_indicator)
        val defaultHomeNavDiv = if (isAmoled) c(R.color.amoled_divider) else c(R.color.oc_bottom_nav_divider)
        val defaultHomeNavRipple = if (isAmoled) c(R.color.amoled_ripple) else c(R.color.oc_bottom_nav_ripple)
        val defaultSearchBg = if (isAmoled) c(R.color.amoled_surface_elevated) else c(R.color.oc_search_bg)
        val defaultSearchStroke = if (isAmoled) c(R.color.amoled_stroke) else c(R.color.oc_search_stroke)

        val homeToolbarBg = h.toolbarBackgroundColor ?: g.surfaceColor ?: defaultHomeToolbarBg
        val homeToolbarTitle = h.toolbarTitleColor ?: g.primaryTextColor ?: defaultHomeToolbarFg
        val homeToolbarSub = h.toolbarSubtitleColor ?: g.secondaryTextColor ?: defaultHomeToolbarSub
        val homeToolbarIconFallback = h.toolbarTitleColor ?: g.primaryTextColor ?: defaultHomeToolbarFg
        val homeNavSelectedColor = h.bottomNavSelectedIconColor ?: g.primaryColor ?: defaultHomeNavSel
        val homeNavUnselectedColor = h.bottomNavUnselectedIconColor ?: g.secondaryTextColor ?: defaultHomeNavUnsel
        val homeFabBg = h.fabBgColor ?: g.accentColor ?: g.primaryColor ?: defaultHomeNavSel
        val homeFabIcon = h.fabIconColor ?: suggestReadableOnColor(homeFabBg)

        val resolvedHome = ResolvedHomeTheme(
            showNavLabels = h.showNavLabels,
            toolbarSubtitleText = h.toolbarSubtitleText?.takeIf { it.isNotBlank() },
            toolbarBackground = homeToolbarBg,
            toolbarTitle = homeToolbarTitle,
            toolbarSubtitle = homeToolbarSub,
            toolbarProfileRing = h.toolbarProfileRingColor ?: g.primaryColor ?: defaultHomeRing,
            toolbarAiIcon = h.toolbarAiIconColor ?: homeToolbarIconFallback,
            toolbarRequestsIcon = h.toolbarRequestsIconColor ?: homeToolbarIconFallback,
            toolbarSettingsIcon = h.toolbarSettingsIconColor ?: homeToolbarIconFallback,
            toolbarSelectionIcon = h.toolbarSelectionIconColor ?: homeToolbarIconFallback,
            searchBg = h.searchBgColor ?: g.surfaceVariantColor ?: defaultSearchBg,
            searchStroke = h.searchStrokeColor ?: g.cardStrokeColor ?: defaultSearchStroke,
            searchText = h.searchTextColor ?: resolvedPrimaryText,
            searchHint = h.searchHintColor ?: resolvedSecondaryText,
            searchIcon = h.searchIconColor ?: resolvedSecondaryText,
            bottomNavBg = h.bottomNavBgColor ?: g.surfaceColor ?: defaultHomeBottomBg,
            bottomNavSelectedIcon = homeNavSelectedColor,
            bottomNavUnselectedIcon = homeNavUnselectedColor,
            bottomNavSelectedText = h.bottomNavSelectedTextColor ?: h.bottomNavSelectedIconColor ?: g.primaryColor ?: defaultHomeNavSel,
            bottomNavUnselectedText = h.bottomNavUnselectedTextColor ?: h.bottomNavUnselectedIconColor ?: g.secondaryTextColor ?: defaultHomeNavUnsel,
            bottomNavIndicator = h.bottomNavIndicatorColor
                ?: g.primaryColor?.let { ColorUtils.setAlphaComponent(it, 44) }
                ?: defaultHomeNavInd,
            bottomNavDivider = h.bottomNavDividerColor ?: resolvedDivider.takeIf { g.dividerColor != null } ?: defaultHomeNavDiv,
            bottomNavRipple = h.bottomNavRippleColor
                ?: g.primaryColor?.let { ColorUtils.setAlphaComponent(it, 48) }
                ?: defaultHomeNavRipple,
            fabBg = homeFabBg,
            fabIcon = homeFabIcon,
            badgeBg = h.badgeBgColor ?: resolvedError,
            badgeText = h.badgeTextColor ?: suggestReadableOnColor(h.badgeBgColor ?: resolvedError),
            listSelectedBg = g.primaryColor?.let { ColorUtils.setAlphaComponent(it, 36) }
                ?: if (isAmoled) c(R.color.amoled_surface_card_hover) else c(R.color.color_item_selected_bg)
        )

        // 3. Chat screen cascading resolution
        val defaultChatToolbarBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.color_toolbar_background)
        val defaultChatToolbarTitle = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_toolbar_title)
        val defaultChatToolbarSub = if (isAmoled) c(R.color.amoled_white_secondary) else c(R.color.color_toolbar_subtitle)
        val defaultChatToolbarIcon = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_toolbar_icon)
        val defaultChatBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.color_chat_background)
        val defaultComposerBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.color_composer_background)
        val defaultInputBg = if (isAmoled) c(R.color.amoled_surface_elevated) else c(R.color.color_composer_input_background)
        val defaultInputBorder = if (isAmoled) c(R.color.amoled_stroke) else c(R.color.color_composer_input_border)
        val defaultComposerText = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_composer_text)
        val defaultComposerHint = if (isAmoled) c(R.color.amoled_white_muted) else c(R.color.color_composer_hint)
        val defaultComposerIcon = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_composer_icon)
        val defaultSendBg = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_composer_action_bg)
        val defaultSendIcon = if (isAmoled) c(R.color.amoled_black) else c(R.color.color_composer_action_icon)

        val effectiveWallpaper = when {
            !ch.inheritGlobalBackground && ch.chatWallpaper != null -> ch.chatWallpaper
            else -> g.wallpaper
        }
        val effectiveSendBg = ch.composerSendBgColor ?: g.accentColor ?: g.primaryColor ?: defaultSendBg
        val effectiveSendIcon = ch.composerSendIconColor
            ?: if (ch.composerSendBgColor != null || g.accentColor != null || g.primaryColor != null) {
                suggestReadableOnColor(effectiveSendBg)
            } else {
                defaultSendIcon
            }
        val effectiveChatBgColor = ch.chatBackgroundColor ?: g.backgroundColor ?: defaultChatBg

        val resolvedChat = ResolvedChatTheme(
            toolbarBackground = ch.toolbarBackgroundColor ?: g.surfaceColor ?: defaultChatToolbarBg,
            toolbarTitle = ch.toolbarTitleColor ?: g.primaryTextColor ?: defaultChatToolbarTitle,
            toolbarSubtitle = ch.toolbarSubtitleColor ?: g.secondaryTextColor ?: defaultChatToolbarSub,
            toolbarBackIcon = ch.toolbarBackIconColor ?: g.primaryTextColor ?: defaultChatToolbarIcon,
            toolbarAudioCallIcon = ch.toolbarAudioCallIconColor ?: g.primaryTextColor ?: defaultChatToolbarIcon,
            toolbarVideoCallIcon = ch.toolbarVideoCallIconColor ?: g.primaryTextColor ?: defaultChatToolbarIcon,
            toolbarOverflowIcon = ch.toolbarOverflowIconColor ?: g.primaryTextColor ?: defaultChatToolbarIcon,
            chatBackground = effectiveChatBgColor,
            effectiveWallpaper = effectiveWallpaper,
            hasExplicitChatBackgroundColor = ch.chatBackgroundColor != null || g.backgroundColor != null,
            composerBg = ch.composerBgColor ?: g.surfaceColor ?: defaultComposerBg,
            composerInputBg = ch.composerInputBgColor ?: g.surfaceVariantColor ?: defaultInputBg,
            composerInputBorder = ch.composerInputBorderColor ?: g.cardStrokeColor ?: defaultInputBorder,
            composerText = ch.composerTextColor ?: g.primaryTextColor ?: defaultComposerText,
            composerHint = ch.composerHintColor ?: g.secondaryTextColor ?: defaultComposerHint,
            composerCursor = ch.composerCursorColor ?: resolvedPrimary,
            composerAttachIcon = ch.composerAttachIconColor ?: g.secondaryTextColor ?: defaultComposerIcon,
            composerAiIcon = ch.composerAiIconColor ?: resolvedPrimary,
            composerCameraIcon = ch.composerCameraIconColor ?: g.secondaryTextColor ?: defaultComposerIcon,
            composerEmojiIcon = ch.composerEmojiIconColor ?: g.secondaryTextColor ?: defaultComposerIcon,
            composerSendBg = effectiveSendBg,
            composerSendIcon = effectiveSendIcon,
            divider = ch.dividerColor ?: resolvedDivider
        )

        // 4. Message bubbles cascading resolution
        val defaultIncomingBg = if (isAmoled) c(R.color.amoled_bubble_incoming) else c(R.color.color_bubble_incoming)
        val defaultOutgoingBg = if (isAmoled) c(R.color.amoled_bubble_outgoing) else c(R.color.color_bubble_outgoing)
        val defaultIncomingText = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_bubble_incoming_text)
        val defaultOutgoingText = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_bubble_outgoing_text)
        val defaultTsIncoming = if (isAmoled) c(R.color.amoled_white_secondary) else c(R.color.color_timestamp_incoming)
        val defaultTsOutgoing = if (isAmoled) c(R.color.amoled_white_subtle) else c(R.color.color_timestamp_outgoing)
        val defaultDelivered = if (isAmoled) c(R.color.amoled_white_muted) else c(R.color.color_delivered_tick)
        val defaultRead = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_read_tick)
        val defaultVoiceSeek = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_voice_seek_active)
        val defaultDateCapsuleBg = if (isAmoled) c(R.color.amoled_surface_variant) else c(R.color.color_date_capsule_bg)
        val defaultDateCapsuleText = if (isAmoled) c(R.color.amoled_white_subtle) else c(R.color.color_date_capsule_text)
        val defaultSenderName = if (isAmoled) c(R.color.amoled_white) else c(R.color.color_sender_name)
        val defaultMediaContainerBg = if (isAmoled) c(R.color.amoled_surface_variant) else c(R.color.color_media_container_bg)

        val resolvedOutgoingBg = b.outgoingBgColor ?: g.primaryColor?.let {
            if (isDark) ColorUtils.blendARGB(it, Color.BLACK, 0.35f)
            else ColorUtils.blendARGB(it, Color.WHITE, 0.72f)
        } ?: defaultOutgoingBg
        val resolvedIncomingBg = b.incomingBgColor ?: g.surfaceColor ?: defaultIncomingBg

        val resolvedBubbles = ResolvedBubbleTheme(
            incomingBg = resolvedIncomingBg,
            incomingText = b.incomingTextColor ?: g.primaryTextColor ?: defaultIncomingText,
            outgoingBg = resolvedOutgoingBg,
            outgoingText = b.outgoingTextColor ?: g.primaryTextColor ?: defaultOutgoingText,
            timestampIncoming = b.timestampIncomingColor ?: g.secondaryTextColor ?: defaultTsIncoming,
            timestampOutgoing = b.timestampOutgoingColor ?: g.secondaryTextColor ?: defaultTsOutgoing,
            sentTick = b.sentTickColor ?: b.deliveredTickColor ?: g.secondaryTextColor ?: defaultDelivered,
            deliveredTick = b.deliveredTickColor ?: g.secondaryTextColor ?: defaultDelivered,
            readReceipt = b.readReceiptColor ?: g.accentColor ?: g.primaryColor ?: defaultRead,
            failedIndicator = b.failedIndicatorColor ?: resolvedError,
            voiceAccent = b.voiceAccentColor ?: g.accentColor ?: g.primaryColor ?: defaultVoiceSeek,
            fileIcon = b.fileIconColor ?: resolvedPrimary,
            dateCapsuleBg = b.dateCapsuleBgColor ?: g.surfaceVariantColor ?: defaultDateCapsuleBg,
            dateCapsuleText = b.dateCapsuleTextColor ?: g.secondaryTextColor ?: defaultDateCapsuleText,
            senderName = b.senderNameColor ?: resolvedSecondary,
            mediaContainerBg = defaultMediaContainerBg,
            cornerRadiusDp = b.cornerRadiusDp.coerceIn(
                SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
                SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP
            ),
            sizeScale = b.sizeScale.coerceIn(
                SessionManager.MIN_BUBBLE_SIZE_SCALE,
                SessionManager.MAX_BUBBLE_SIZE_SCALE
            ),
            transparencyPercent = b.transparencyPercent.coerceIn(
                SessionManager.MIN_BUBBLE_TRANSPARENCY_PERCENT,
                SessionManager.MAX_BUBBLE_TRANSPARENCY_PERCENT
            ),
            horizontalPaddingDp = b.horizontalPaddingDp.coerceIn(
                BubbleThemeTokens.MIN_HORIZONTAL_PADDING_DP,
                BubbleThemeTokens.MAX_HORIZONTAL_PADDING_DP
            ),
            verticalPaddingDp = b.verticalPaddingDp.coerceIn(
                BubbleThemeTokens.MIN_VERTICAL_PADDING_DP,
                BubbleThemeTokens.MAX_VERTICAL_PADDING_DP
            ),
            itemSpacingDp = b.itemSpacingDp.coerceIn(
                BubbleThemeTokens.MIN_ITEM_SPACING_DP,
                BubbleThemeTokens.MAX_ITEM_SPACING_DP
            ),
            maxWidthPercent = b.maxWidthPercent.coerceIn(
                BubbleThemeTokens.MIN_MAX_WIDTH_PERCENT,
                BubbleThemeTokens.MAX_MAX_WIDTH_PERCENT
            ),
            cornerStyle = b.cornerStyle
        )

        // 4b. Profile screen cascading resolution
        val defaultProfileScreenBg = if (isAmoled) c(R.color.amoled_black) else c(R.color.openchat_profile_bg_start)
        val defaultProfileWave = if (isAmoled) {
            c(R.color.amoled_surface_elevated)
        } else if (isDark) {
            ColorUtils.blendARGB(resolvedPrimary, resolvedBg, 0.72f)
        } else {
            c(R.color.openchat_profile_wave_mid)
        }
        val profileScreenBg = p.screenBgColor ?: defaultProfileScreenBg
        val profileWaveAccent = p.headerWaveColor ?: g.primaryColor?.let {
            if (isDark) ColorUtils.blendARGB(it, profileScreenBg, 0.70f)
            else ColorUtils.blendARGB(it, profileScreenBg, 0.74f)
        } ?: defaultProfileWave
        val profileWaveLight = ColorUtils.blendARGB(profileWaveAccent, profileScreenBg, 0.45f)
        val profileWaveMid = profileWaveAccent
        val profileStatusBar = if (p.showHeaderWave) profileWaveLight else profileScreenBg
        val profileCardBg = p.cardBgColor ?: g.surfaceColor ?: if (isAmoled) c(R.color.amoled_surface_elevated) else c(R.color.openchat_surface)
        val profileActionBg = p.actionButtonBgColor ?: g.primaryColor ?: if (isAmoled) c(R.color.amoled_white) else c(R.color.openchat_blue)
        val profileActionText = p.actionButtonTextColor ?: suggestReadableOnColor(profileActionBg)
        val profileCameraBg = p.cameraBadgeBgColor ?: p.actionButtonBgColor ?: g.primaryColor ?: if (isAmoled) c(R.color.amoled_white) else c(R.color.openchat_blue)
        val profileCameraIcon = p.cameraBadgeIconColor ?: suggestReadableOnColor(profileCameraBg)

        val resolvedProfile = ResolvedProfileTheme(
            screenBg = profileScreenBg,
            statusBarColor = profileStatusBar,
            headerWaveAccent = profileWaveAccent,
            headerWaveLight = profileWaveLight,
            headerWaveMid = profileWaveMid,
            topBarIcon = p.topBarIconColor ?: g.primaryTextColor ?: if (isAmoled) c(R.color.amoled_white) else c(R.color.openchat_profile_navy),
            avatarRing = p.avatarRingColor ?: g.primaryColor ?: if (isAmoled) c(R.color.amoled_avatar_ring) else c(R.color.openchat_profile_avatar_ring),
            avatarBg = profileActionBg,
            cameraBadgeBg = profileCameraBg,
            cameraBadgeIcon = profileCameraIcon,
            nameText = p.nameTextColor ?: resolvedPrimaryText,
            usernameText = p.usernameTextColor ?: resolvedSecondaryText,
            cardBg = profileCardBg,
            cardStroke = p.cardStrokeColor ?: resolvedCardStroke,
            divider = resolvedDivider,
            detailIcon = p.detailIconColor ?: g.primaryColor ?: if (isAmoled) c(R.color.amoled_white) else c(R.color.openchat_profile_icon),
            detailLabel = p.detailLabelColor ?: resolvedSecondaryText,
            detailValue = p.detailValueColor ?: resolvedPrimaryText,
            actionButtonBg = profileActionBg,
            actionButtonText = profileActionText,
            showHeaderWave = p.showHeaderWave,
            cardCornerRadiusDp = p.cardCornerRadiusDp.coerceIn(
                ProfileThemeTokens.MIN_CARD_CORNER_RADIUS_DP,
                ProfileThemeTokens.MAX_CARD_CORNER_RADIUS_DP
            ),
            hasExplicitCardBg = p.cardBgColor != null
        )

        // 5. Component-level overrides inheriting from resolvedGlobal
        val baseComponents = mapOf(
            ThemeConfig.COMPONENT_CARD to ResolvedComponentTheme(
                backgroundColor = resolvedSurface,
                textColor = resolvedPrimaryText,
                secondaryTextColor = resolvedSecondaryText,
                iconColor = resolvedPrimary,
                accentColor = resolvedAccent,
                borderColor = resolvedCardStroke,
                cornerRadiusDp = 16f
            ),
            ThemeConfig.COMPONENT_BUTTON_PRIMARY to ResolvedComponentTheme(
                backgroundColor = resolvedPrimary,
                textColor = resolvedOnPrimary,
                secondaryTextColor = resolvedOnPrimary,
                iconColor = resolvedOnPrimary,
                accentColor = resolvedAccent,
                borderColor = resolvedPrimary,
                cornerRadiusDp = 14f
            ),
            ThemeConfig.COMPONENT_BUTTON_TONAL to ResolvedComponentTheme(
                backgroundColor = resolvedSurfaceVariant,
                textColor = resolvedPrimaryText,
                secondaryTextColor = resolvedSecondaryText,
                iconColor = resolvedPrimary,
                accentColor = resolvedAccent,
                borderColor = resolvedCardStroke,
                cornerRadiusDp = 12f
            ),
            ThemeConfig.COMPONENT_LIST_ITEM to ResolvedComponentTheme(
                backgroundColor = Color.TRANSPARENT,
                textColor = resolvedPrimaryText,
                secondaryTextColor = resolvedSecondaryText,
                iconColor = resolvedPrimary,
                accentColor = resolvedAccent,
                borderColor = resolvedDivider,
                cornerRadiusDp = 12f
            ),
            ThemeConfig.COMPONENT_BADGE to ResolvedComponentTheme(
                backgroundColor = resolvedHome.badgeBg,
                textColor = resolvedHome.badgeText,
                secondaryTextColor = resolvedHome.badgeText,
                iconColor = resolvedHome.badgeText,
                accentColor = resolvedAccent,
                borderColor = Color.TRANSPARENT,
                cornerRadiusDp = 12f
            ),
            ThemeConfig.COMPONENT_DIALOG to ResolvedComponentTheme(
                backgroundColor = resolvedSurface,
                textColor = resolvedPrimaryText,
                secondaryTextColor = resolvedSecondaryText,
                iconColor = resolvedPrimary,
                accentColor = resolvedAccent,
                borderColor = resolvedCardStroke,
                cornerRadiusDp = 24f
            )
        )

        val resolvedComponents = buildMap {
            val allKeys = (baseComponents.keys + config.componentOverrides.keys).toSet()
            allKeys.forEach { key ->
                val base = baseComponents[key] ?: ResolvedComponentTheme(
                    backgroundColor = resolvedSurface,
                    textColor = resolvedPrimaryText,
                    secondaryTextColor = resolvedSecondaryText,
                    iconColor = resolvedPrimary,
                    accentColor = resolvedAccent,
                    borderColor = resolvedCardStroke,
                    cornerRadiusDp = 16f
                )
                val ov = config.componentOverrides[key]
                put(
                    key,
                    if (ov == null) base else ResolvedComponentTheme(
                        backgroundColor = ov.backgroundColor ?: base.backgroundColor,
                        textColor = ov.textColor ?: base.textColor,
                        secondaryTextColor = ov.secondaryTextColor ?: base.secondaryTextColor,
                        iconColor = ov.iconColor ?: base.iconColor,
                        accentColor = ov.accentColor ?: base.accentColor,
                        borderColor = ov.borderColor ?: base.borderColor,
                        cornerRadiusDp = ov.cornerRadiusDp ?: base.cornerRadiusDp
                    )
                )
            }
        }

        val glassStrengthPercent = g.glassEffectStrengthPercent.coerceIn(
            GlobalThemeTokens.MIN_GLASS_EFFECT_PERCENT,
            GlobalThemeTokens.MAX_GLASS_EFFECT_PERCENT
        )
        val glassEnabled = g.glassEffectEnabled
        val s = (glassStrengthPercent / 100f).coerceIn(0f, 1f)
        val hasWp = g.wallpaper.isCustom || (!ch.inheritGlobalBackground && ch.chatWallpaper?.isCustom == true)
        val resolvedGlass = ResolvedGlassTheme(
            enabled = glassEnabled,
            strengthPercent = glassStrengthPercent,
            strengthFraction = s,
            cardFillAlpha = if (!glassEnabled) 255 else if (hasWp) kotlin.math.round(235f - 85f * s).toInt().coerceIn(145, 255) else kotlin.math.round(246f - 38f * s).toInt().coerceIn(205, 255),
            panelFillAlpha = if (!glassEnabled) 255 else if (hasWp) kotlin.math.round(220f - 85f * s).toInt().coerceIn(130, 255) else kotlin.math.round(242f - 42f * s).toInt().coerceIn(196, 255),
            dialogFillAlpha = if (!glassEnabled) 255 else kotlin.math.round(244f - 44f * s).toInt().coerceIn(198, 255),
            rimStrokeAlpha = if (!glassEnabled) 180 else kotlin.math.round(72f + 98f * s).toInt().coerceIn(72, 175),
            wallpaperBlurDp = if (!glassEnabled) 0f else (1.0f + 7.0f * s),
            dialogBlurPx = if (!glassEnabled) 0 else kotlin.math.round(8f + 20f * s).toInt()
        )

        val aiCfg = config.aiStudio
        val defaultAiActiveGreen = c(if (isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green)
        val defaultAiMediaBg = if (isDark) {
            ColorUtils.blendARGB(resolvedSurface, Color.WHITE, 0.05f)
        } else {
            ColorUtils.blendARGB(resolvedSurface, Color.BLACK, 0.02f)
        }
        val defaultAiMediaStroke = ColorUtils.setAlphaComponent(resolvedDivider, if (isDark) 150 else 170)
        val defaultAiCodeBg = if (isDark) {
            ColorUtils.blendARGB(resolvedSurfaceVariant, Color.BLACK, 0.42f)
        } else {
            ColorUtils.blendARGB(resolvedSurfaceVariant, resolvedPrimary, 0.05f)
        }
        val resolvedAiAccent = aiCfg.accentColor ?: resolvedPrimary
        val resolvedAiStudio = ResolvedAiStudioTheme(
            accent = resolvedAiAccent,
            activeGreen = aiCfg.activeGreenColor ?: defaultAiActiveGreen,
            surface = aiCfg.surfaceColor ?: resolvedSurface,
            cardStroke = aiCfg.cardStrokeColor ?: resolvedCardStroke,
            sidebarBg = aiCfg.sidebarBgColor ?: aiCfg.surfaceColor ?: resolvedSurface,
            mediaCardBg = aiCfg.mediaCardBgColor ?: defaultAiMediaBg,
            mediaCardStroke = aiCfg.mediaCardStrokeColor ?: defaultAiMediaStroke,
            actionButton = aiCfg.actionButtonColor ?: resolvedAiAccent,
            codeBlockBg = aiCfg.codeBlockBgColor ?: defaultAiCodeBg,
            mediaCornerRadiusDp = aiCfg.mediaCornerRadiusDp.coerceIn(
                AiStudioThemeTokens.MIN_MEDIA_CORNER_RADIUS_DP,
                AiStudioThemeTokens.MAX_MEDIA_CORNER_RADIUS_DP
            ),
            showMediaBorders = aiCfg.showMediaBorders
        )

        return ResolvedTheme(
            mode = config.mode,
            isDark = isDark,
            isAmoled = isAmoled,
            configHash = config.hashCode(),
            global = resolvedGlobal,
            home = resolvedHome,
            chat = resolvedChat,
            bubbles = resolvedBubbles,
            profile = resolvedProfile,
            components = resolvedComponents,
            glass = resolvedGlass,
            aiStudio = resolvedAiStudio
        )
    }

    companion object {
        fun computeContrastRatio(@ColorInt foreground: Int, @ColorInt background: Int): Double {
            val opaqueBg = if (Color.alpha(background) < 255) {
                ColorUtils.setAlphaComponent(background, 255)
            } else {
                background
            }
            val effectiveFg = if (Color.alpha(foreground) < 255) {
                ColorUtils.compositeColors(foreground, opaqueBg)
            } else {
                foreground
            }
            return ColorUtils.calculateContrast(effectiveFg, opaqueBg)
        }

        fun isLowContrast(@ColorInt foreground: Int, @ColorInt background: Int, minRatio: Double = 4.5): Boolean {
            return computeContrastRatio(foreground, background) < minRatio
        }

        fun isLightColor(@ColorInt color: Int): Boolean {
            return ColorUtils.calculateLuminance(color) > 0.5
        }

        @ColorInt
        fun suggestReadableOnColor(@ColorInt background: Int): Int {
            val opaqueBg = ColorUtils.setAlphaComponent(background, 255)
            val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, opaqueBg)
            val darkInk = Color.parseColor("#111B21")
            val darkContrast = ColorUtils.calculateContrast(darkInk, opaqueBg)
            return if (darkContrast >= whiteContrast) darkInk else Color.WHITE
        }

        fun formatHex(@ColorInt color: Int, includeAlpha: Boolean = false): String {
            return if (includeAlpha || Color.alpha(color) != 255) {
                String.format(java.util.Locale.US, "#%08X", color)
            } else {
                String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and color)
            }
        }

        @ColorInt
        fun parseHexOrNull(raw: String): Int? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val normalized = if (trimmed.startsWith("#")) trimmed else "#$trimmed"
            if (normalized.length != 7 && normalized.length != 9) return null
            return try {
                Color.parseColor(normalized)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
