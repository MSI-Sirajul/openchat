package com.msi.openchat.core.theme

import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import com.example.R
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.core.ui.AppBackgroundConfig

enum class AppThemeMode(
    val storageKey: String,
    @StringRes val displayNameRes: Int,
    @StringRes val descriptionRes: Int
) {
    SYSTEM("system", R.string.settings_theme_system, R.string.settings_theme_system_desc),
    LIGHT("light", R.string.settings_theme_light, R.string.settings_theme_light_desc),
    DARK("dark", R.string.settings_theme_dark, R.string.settings_theme_dark_desc)
}

enum class BubbleCornerStyle(
    val storageKey: String,
    @StringRes val labelRes: Int
) {
    ROUNDED_TAIL("rounded_tail", R.string.theme_bubble_style_rounded_tail),
    UNIFORM("uniform", R.string.theme_bubble_style_uniform),
    PILL("pill", R.string.theme_bubble_style_pill),
    SHARP("sharp", R.string.theme_bubble_style_sharp);

    companion object {
        fun fromKey(key: String?): BubbleCornerStyle {
            return values().firstOrNull { it.storageKey == key } ?: ROUNDED_TAIL
        }
    }
}

data class WallpaperConfig(
    val type: String = AppBackgroundConfig.TYPE_DEFAULT,
    val value: String = "",
    val applyToHome: Boolean = true,
    val opacityPercent: Float = AppBackgroundConfig.DEFAULT_OPACITY_PERCENT
) {
    val isCustom: Boolean
        get() = type != AppBackgroundConfig.TYPE_DEFAULT &&
            (type == AppBackgroundConfig.TYPE_PRESET ||
                type == AppBackgroundConfig.TYPE_SOLID ||
                type == AppBackgroundConfig.TYPE_IMAGE) &&
            value.isNotBlank()

    fun toAppBackgroundConfig(): AppBackgroundConfig = AppBackgroundConfig(
        type = type,
        value = value,
        applyToHome = applyToHome,
        opacityPercent = opacityPercent.coerceIn(
            AppBackgroundConfig.MIN_OPACITY_PERCENT,
            AppBackgroundConfig.MAX_OPACITY_PERCENT
        )
    )

    companion object {
        fun fromAppBackgroundConfig(bg: AppBackgroundConfig): WallpaperConfig = WallpaperConfig(
            type = bg.type,
            value = bg.value,
            applyToHome = bg.applyToHome,
            opacityPercent = bg.opacityPercent.coerceIn(
                AppBackgroundConfig.MIN_OPACITY_PERCENT,
                AppBackgroundConfig.MAX_OPACITY_PERCENT
            )
        )
    }
}

data class GlobalThemeTokens(
    val amoledPureBlack: Boolean = false,
    @ColorInt val backgroundColor: Int? = null,
    @ColorInt val surfaceColor: Int? = null,
    @ColorInt val surfaceVariantColor: Int? = null,
    @ColorInt val primaryColor: Int? = null,
    @ColorInt val secondaryColor: Int? = null,
    @ColorInt val accentColor: Int? = null,
    @ColorInt val primaryTextColor: Int? = null,
    @ColorInt val secondaryTextColor: Int? = null,
    @ColorInt val dividerColor: Int? = null,
    @ColorInt val cardStrokeColor: Int? = null,
    @ColorInt val errorColor: Int? = null,
    @ColorInt val onlineColor: Int? = null,
    val wallpaper: WallpaperConfig = WallpaperConfig(),
    val glassEffectEnabled: Boolean = true,
    val glassEffectStrengthPercent: Float = DEFAULT_GLASS_EFFECT_PERCENT
) {
    companion object {
        const val DEFAULT_GLASS_EFFECT_PERCENT = 42f
        const val MIN_GLASS_EFFECT_PERCENT = 0f
        const val MAX_GLASS_EFFECT_PERCENT = 100f
    }
}

data class HomeThemeTokens(
    val showNavLabels: Boolean = true,
    val toolbarSubtitleText: String? = null,
    @ColorInt val toolbarBackgroundColor: Int? = null,
    @ColorInt val toolbarTitleColor: Int? = null,
    @ColorInt val toolbarSubtitleColor: Int? = null,
    @ColorInt val toolbarProfileRingColor: Int? = null,
    @ColorInt val toolbarAiIconColor: Int? = null,
    @ColorInt val toolbarRequestsIconColor: Int? = null,
    @ColorInt val toolbarSettingsIconColor: Int? = null,
    @ColorInt val toolbarSelectionIconColor: Int? = null,
    @ColorInt val searchBgColor: Int? = null,
    @ColorInt val searchStrokeColor: Int? = null,
    @ColorInt val searchTextColor: Int? = null,
    @ColorInt val searchHintColor: Int? = null,
    @ColorInt val searchIconColor: Int? = null,
    @ColorInt val bottomNavBgColor: Int? = null,
    @ColorInt val bottomNavSelectedIconColor: Int? = null,
    @ColorInt val bottomNavUnselectedIconColor: Int? = null,
    @ColorInt val bottomNavSelectedTextColor: Int? = null,
    @ColorInt val bottomNavUnselectedTextColor: Int? = null,
    @ColorInt val bottomNavIndicatorColor: Int? = null,
    @ColorInt val bottomNavDividerColor: Int? = null,
    @ColorInt val bottomNavRippleColor: Int? = null,
    @ColorInt val fabBgColor: Int? = null,
    @ColorInt val fabIconColor: Int? = null,
    @ColorInt val badgeBgColor: Int? = null,
    @ColorInt val badgeTextColor: Int? = null
)

data class ChatThemeTokens(
    @ColorInt val toolbarBackgroundColor: Int? = null,
    @ColorInt val toolbarTitleColor: Int? = null,
    @ColorInt val toolbarSubtitleColor: Int? = null,
    @ColorInt val toolbarBackIconColor: Int? = null,
    @ColorInt val toolbarAudioCallIconColor: Int? = null,
    @ColorInt val toolbarVideoCallIconColor: Int? = null,
    @ColorInt val toolbarOverflowIconColor: Int? = null,
    val inheritGlobalBackground: Boolean = true,
    val chatWallpaper: WallpaperConfig? = null,
    @ColorInt val chatBackgroundColor: Int? = null,
    @ColorInt val composerBgColor: Int? = null,
    @ColorInt val composerInputBgColor: Int? = null,
    @ColorInt val composerInputBorderColor: Int? = null,
    @ColorInt val composerTextColor: Int? = null,
    @ColorInt val composerHintColor: Int? = null,
    @ColorInt val composerCursorColor: Int? = null,
    @ColorInt val composerAttachIconColor: Int? = null,
    @ColorInt val composerAiIconColor: Int? = null,
    @ColorInt val composerCameraIconColor: Int? = null,
    @ColorInt val composerEmojiIconColor: Int? = null,
    @ColorInt val composerSendBgColor: Int? = null,
    @ColorInt val composerSendIconColor: Int? = null,
    @ColorInt val dividerColor: Int? = null
)

data class BubbleThemeTokens(
    @ColorInt val incomingBgColor: Int? = null,
    @ColorInt val incomingTextColor: Int? = null,
    @ColorInt val outgoingBgColor: Int? = null,
    @ColorInt val outgoingTextColor: Int? = null,
    @ColorInt val timestampIncomingColor: Int? = null,
    @ColorInt val timestampOutgoingColor: Int? = null,
    @ColorInt val sentTickColor: Int? = null,
    @ColorInt val deliveredTickColor: Int? = null,
    @ColorInt val readReceiptColor: Int? = null,
    @ColorInt val failedIndicatorColor: Int? = null,
    @ColorInt val voiceAccentColor: Int? = null,
    @ColorInt val fileIconColor: Int? = null,
    @ColorInt val dateCapsuleBgColor: Int? = null,
    @ColorInt val dateCapsuleTextColor: Int? = null,
    @ColorInt val senderNameColor: Int? = null,
    val cornerRadiusDp: Float = SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP,
    val sizeScale: Float = SessionManager.DEFAULT_BUBBLE_SIZE_SCALE,
    val transparencyPercent: Float = SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT,
    val horizontalPaddingDp: Float = DEFAULT_HORIZONTAL_PADDING_DP,
    val verticalPaddingDp: Float = DEFAULT_VERTICAL_PADDING_DP,
    val itemSpacingDp: Float = DEFAULT_ITEM_SPACING_DP,
    val maxWidthPercent: Int = DEFAULT_MAX_WIDTH_PERCENT,
    val cornerStyle: BubbleCornerStyle = BubbleCornerStyle.ROUNDED_TAIL
) {
    companion object {
        const val DEFAULT_HORIZONTAL_PADDING_DP = 12f
        const val MIN_HORIZONTAL_PADDING_DP = 6f
        const val MAX_HORIZONTAL_PADDING_DP = 24f

        const val DEFAULT_VERTICAL_PADDING_DP = 7f
        const val MIN_VERTICAL_PADDING_DP = 4f
        const val MAX_VERTICAL_PADDING_DP = 16f

        const val DEFAULT_ITEM_SPACING_DP = 4f
        const val MIN_ITEM_SPACING_DP = 0f
        const val MAX_ITEM_SPACING_DP = 18f

        const val DEFAULT_MAX_WIDTH_PERCENT = 82
        const val MIN_MAX_WIDTH_PERCENT = 60
        const val MAX_MAX_WIDTH_PERCENT = 92
    }
}

data class ProfileThemeTokens(
    @ColorInt val screenBgColor: Int? = null,
    @ColorInt val headerWaveColor: Int? = null,
    @ColorInt val topBarIconColor: Int? = null,
    @ColorInt val avatarRingColor: Int? = null,
    @ColorInt val cameraBadgeBgColor: Int? = null,
    @ColorInt val cameraBadgeIconColor: Int? = null,
    @ColorInt val nameTextColor: Int? = null,
    @ColorInt val usernameTextColor: Int? = null,
    @ColorInt val cardBgColor: Int? = null,
    @ColorInt val cardStrokeColor: Int? = null,
    @ColorInt val detailIconColor: Int? = null,
    @ColorInt val detailLabelColor: Int? = null,
    @ColorInt val detailValueColor: Int? = null,
    @ColorInt val actionButtonBgColor: Int? = null,
    @ColorInt val actionButtonTextColor: Int? = null,
    val showHeaderWave: Boolean = true,
    val cardCornerRadiusDp: Float = DEFAULT_CARD_CORNER_RADIUS_DP
) {
    companion object {
        const val DEFAULT_CARD_CORNER_RADIUS_DP = 20f
        const val MIN_CARD_CORNER_RADIUS_DP = 8f
        const val MAX_CARD_CORNER_RADIUS_DP = 32f
    }
}

data class AiStudioThemeTokens(
    @ColorInt val accentColor: Int? = null,
    @ColorInt val activeGreenColor: Int? = null,
    @ColorInt val surfaceColor: Int? = null,
    @ColorInt val cardStrokeColor: Int? = null,
    @ColorInt val sidebarBgColor: Int? = null,
    @ColorInt val mediaCardBgColor: Int? = null,
    @ColorInt val mediaCardStrokeColor: Int? = null,
    @ColorInt val actionButtonColor: Int? = null,
    @ColorInt val codeBlockBgColor: Int? = null,
    val mediaCornerRadiusDp: Float = DEFAULT_MEDIA_CORNER_RADIUS_DP,
    val showMediaBorders: Boolean = true
) {
    companion object {
        const val DEFAULT_MEDIA_CORNER_RADIUS_DP = 14f
        const val MIN_MEDIA_CORNER_RADIUS_DP = 6f
        const val MAX_MEDIA_CORNER_RADIUS_DP = 28f
    }
}

data class ComponentThemeOverride(
    @ColorInt val backgroundColor: Int? = null,
    @ColorInt val textColor: Int? = null,
    @ColorInt val secondaryTextColor: Int? = null,
    @ColorInt val iconColor: Int? = null,
    @ColorInt val accentColor: Int? = null,
    @ColorInt val borderColor: Int? = null,
    val cornerRadiusDp: Float? = null
) {
    val isEmpty: Boolean
        get() = backgroundColor == null &&
            textColor == null &&
            secondaryTextColor == null &&
            iconColor == null &&
            accentColor == null &&
            borderColor == null &&
            cornerRadiusDp == null
}

data class ThemeConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val mode: AppThemeMode = AppThemeMode.SYSTEM,
    val global: GlobalThemeTokens = GlobalThemeTokens(),
    val home: HomeThemeTokens = HomeThemeTokens(),
    val chat: ChatThemeTokens = ChatThemeTokens(),
    val bubbles: BubbleThemeTokens = BubbleThemeTokens(),
    val profile: ProfileThemeTokens = ProfileThemeTokens(),
    val aiStudio: AiStudioThemeTokens = AiStudioThemeTokens(),
    val componentOverrides: Map<String, ComponentThemeOverride> = emptyMap(),
    val updatedAtMs: Long = 0L
) {
    fun clearAllColorOverrides(): ThemeConfig {
        val clearedComponents = componentOverrides.mapValues { (_, ov) ->
            ComponentThemeOverride(cornerRadiusDp = ov.cornerRadiusDp)
        }.filterValues { !it.isEmpty }
        val cleanGlobalWallpaper = if (global.wallpaper.type == AppBackgroundConfig.TYPE_SOLID) {
            WallpaperConfig(applyToHome = global.wallpaper.applyToHome)
        } else {
            global.wallpaper
        }
        val cleanChatWallpaper = if (chat.chatWallpaper?.type == AppBackgroundConfig.TYPE_SOLID) {
            null
        } else {
            chat.chatWallpaper
        }
        return copy(
            global = GlobalThemeTokens(
                amoledPureBlack = if (mode != AppThemeMode.LIGHT) global.amoledPureBlack else false,
                wallpaper = cleanGlobalWallpaper,
                glassEffectEnabled = global.glassEffectEnabled,
                glassEffectStrengthPercent = global.glassEffectStrengthPercent
            ),
            home = HomeThemeTokens(
                showNavLabels = home.showNavLabels,
                toolbarSubtitleText = home.toolbarSubtitleText
            ),
            chat = ChatThemeTokens(
                inheritGlobalBackground = if (cleanChatWallpaper == null && !chat.inheritGlobalBackground) true else chat.inheritGlobalBackground,
                chatWallpaper = cleanChatWallpaper
            ),
            bubbles = bubbles.copy(
                incomingBgColor = null,
                incomingTextColor = null,
                outgoingBgColor = null,
                outgoingTextColor = null,
                timestampIncomingColor = null,
                timestampOutgoingColor = null,
                sentTickColor = null,
                deliveredTickColor = null,
                readReceiptColor = null,
                failedIndicatorColor = null,
                voiceAccentColor = null,
                fileIconColor = null,
                dateCapsuleBgColor = null,
                dateCapsuleTextColor = null,
                senderNameColor = null
            ),
            profile = ProfileThemeTokens(
                showHeaderWave = profile.showHeaderWave,
                cardCornerRadiusDp = profile.cardCornerRadiusDp
            ),
            aiStudio = AiStudioThemeTokens(
                mediaCornerRadiusDp = aiStudio.mediaCornerRadiusDp,
                showMediaBorders = aiStudio.showMediaBorders
            ),
            componentOverrides = clearedComponents
        )
    }

    fun normalized(): ThemeConfig = copy(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        bubbles = bubbles.copy(
            cornerRadiusDp = bubbles.cornerRadiusDp.coerceIn(
                SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
                SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP
            ),
            sizeScale = bubbles.sizeScale.coerceIn(
                SessionManager.MIN_BUBBLE_SIZE_SCALE,
                SessionManager.MAX_BUBBLE_SIZE_SCALE
            ),
            transparencyPercent = bubbles.transparencyPercent.coerceIn(
                SessionManager.MIN_BUBBLE_TRANSPARENCY_PERCENT,
                SessionManager.MAX_BUBBLE_TRANSPARENCY_PERCENT
            ),
            horizontalPaddingDp = bubbles.horizontalPaddingDp.coerceIn(
                BubbleThemeTokens.MIN_HORIZONTAL_PADDING_DP,
                BubbleThemeTokens.MAX_HORIZONTAL_PADDING_DP
            ),
            verticalPaddingDp = bubbles.verticalPaddingDp.coerceIn(
                BubbleThemeTokens.MIN_VERTICAL_PADDING_DP,
                BubbleThemeTokens.MAX_VERTICAL_PADDING_DP
            ),
            itemSpacingDp = bubbles.itemSpacingDp.coerceIn(
                BubbleThemeTokens.MIN_ITEM_SPACING_DP,
                BubbleThemeTokens.MAX_ITEM_SPACING_DP
            ),
            maxWidthPercent = bubbles.maxWidthPercent.coerceIn(
                BubbleThemeTokens.MIN_MAX_WIDTH_PERCENT,
                BubbleThemeTokens.MAX_MAX_WIDTH_PERCENT
            )
        ),
        global = global.copy(
            amoledPureBlack = if (mode != AppThemeMode.LIGHT) global.amoledPureBlack else false,
            wallpaper = global.wallpaper.copy(
                opacityPercent = global.wallpaper.opacityPercent.coerceIn(
                    AppBackgroundConfig.MIN_OPACITY_PERCENT,
                    AppBackgroundConfig.MAX_OPACITY_PERCENT
                )
            ),
            glassEffectStrengthPercent = global.glassEffectStrengthPercent.coerceIn(
                GlobalThemeTokens.MIN_GLASS_EFFECT_PERCENT,
                GlobalThemeTokens.MAX_GLASS_EFFECT_PERCENT
            )
        ),
        chat = chat.copy(
            chatWallpaper = chat.chatWallpaper?.copy(
                opacityPercent = chat.chatWallpaper.opacityPercent.coerceIn(
                    AppBackgroundConfig.MIN_OPACITY_PERCENT,
                    AppBackgroundConfig.MAX_OPACITY_PERCENT
                )
            )
        ),
        profile = profile.copy(
            cardCornerRadiusDp = profile.cardCornerRadiusDp.coerceIn(
                ProfileThemeTokens.MIN_CARD_CORNER_RADIUS_DP,
                ProfileThemeTokens.MAX_CARD_CORNER_RADIUS_DP
            )
        ),
        aiStudio = aiStudio.copy(
            mediaCornerRadiusDp = aiStudio.mediaCornerRadiusDp.coerceIn(
                AiStudioThemeTokens.MIN_MEDIA_CORNER_RADIUS_DP,
                AiStudioThemeTokens.MAX_MEDIA_CORNER_RADIUS_DP
            )
        ),
        componentOverrides = componentOverrides.filterValues { !it.isEmpty }
    )

    fun countCustomOverrides(): Int {
        var count = 0
        if (mode != AppThemeMode.SYSTEM) count++
        if (global.amoledPureBlack) count++
        listOf(
            global.backgroundColor, global.surfaceColor, global.surfaceVariantColor,
            global.primaryColor, global.secondaryColor, global.accentColor,
            global.primaryTextColor, global.secondaryTextColor, global.dividerColor,
            global.cardStrokeColor, global.errorColor, global.onlineColor
        ).forEach { if (it != null) count++ }
        if (global.wallpaper.isCustom) count++
        if (!global.glassEffectEnabled ||
            kotlin.math.abs(global.glassEffectStrengthPercent - GlobalThemeTokens.DEFAULT_GLASS_EFFECT_PERCENT) > 0.5f
        ) {
            count++
        }

        if (!home.showNavLabels) count++
        if (!home.toolbarSubtitleText.isNullOrBlank()) count++
        listOf(
            home.toolbarBackgroundColor, home.toolbarTitleColor, home.toolbarSubtitleColor,
            home.toolbarProfileRingColor, home.toolbarAiIconColor, home.toolbarRequestsIconColor,
            home.toolbarSettingsIconColor, home.toolbarSelectionIconColor,
            home.searchBgColor, home.searchStrokeColor, home.searchTextColor,
            home.searchHintColor, home.searchIconColor,
            home.bottomNavBgColor, home.bottomNavSelectedIconColor, home.bottomNavUnselectedIconColor,
            home.bottomNavSelectedTextColor, home.bottomNavUnselectedTextColor,
            home.bottomNavIndicatorColor, home.bottomNavDividerColor, home.bottomNavRippleColor,
            home.fabBgColor, home.fabIconColor, home.badgeBgColor, home.badgeTextColor
        ).forEach { if (it != null) count++ }

        listOf(
            chat.toolbarBackgroundColor, chat.toolbarTitleColor, chat.toolbarSubtitleColor,
            chat.toolbarBackIconColor, chat.toolbarAudioCallIconColor, chat.toolbarVideoCallIconColor,
            chat.toolbarOverflowIconColor, chat.chatBackgroundColor,
            chat.composerBgColor, chat.composerInputBgColor, chat.composerInputBorderColor,
            chat.composerTextColor, chat.composerHintColor, chat.composerCursorColor,
            chat.composerAttachIconColor, chat.composerAiIconColor, chat.composerCameraIconColor,
            chat.composerEmojiIconColor, chat.composerSendBgColor, chat.composerSendIconColor,
            chat.dividerColor
        ).forEach { if (it != null) count++ }
        if (!chat.inheritGlobalBackground && chat.chatWallpaper?.isCustom == true) count++

        listOf(
            bubbles.incomingBgColor, bubbles.incomingTextColor,
            bubbles.outgoingBgColor, bubbles.outgoingTextColor,
            bubbles.timestampIncomingColor, bubbles.timestampOutgoingColor,
            bubbles.sentTickColor, bubbles.deliveredTickColor, bubbles.readReceiptColor,
            bubbles.failedIndicatorColor, bubbles.voiceAccentColor, bubbles.fileIconColor,
            bubbles.dateCapsuleBgColor, bubbles.dateCapsuleTextColor, bubbles.senderNameColor
        ).forEach { if (it != null) count++ }
        if (bubbles.cornerRadiusDp != SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP) count++
        if (bubbles.sizeScale != SessionManager.DEFAULT_BUBBLE_SIZE_SCALE) count++
        if (bubbles.transparencyPercent != SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT) count++
        if (bubbles.horizontalPaddingDp != BubbleThemeTokens.DEFAULT_HORIZONTAL_PADDING_DP) count++
        if (bubbles.verticalPaddingDp != BubbleThemeTokens.DEFAULT_VERTICAL_PADDING_DP) count++
        if (bubbles.itemSpacingDp != BubbleThemeTokens.DEFAULT_ITEM_SPACING_DP) count++
        if (bubbles.maxWidthPercent != BubbleThemeTokens.DEFAULT_MAX_WIDTH_PERCENT) count++
        if (bubbles.cornerStyle != BubbleCornerStyle.ROUNDED_TAIL) count++

        listOf(
            profile.screenBgColor, profile.headerWaveColor, profile.topBarIconColor,
            profile.avatarRingColor, profile.cameraBadgeBgColor, profile.cameraBadgeIconColor,
            profile.nameTextColor, profile.usernameTextColor, profile.cardBgColor,
            profile.cardStrokeColor, profile.detailIconColor, profile.detailLabelColor,
            profile.detailValueColor, profile.actionButtonBgColor, profile.actionButtonTextColor
        ).forEach { if (it != null) count++ }
        if (!profile.showHeaderWave) count++
        if (profile.cardCornerRadiusDp != ProfileThemeTokens.DEFAULT_CARD_CORNER_RADIUS_DP) count++

        listOf(
            aiStudio.accentColor, aiStudio.activeGreenColor, aiStudio.surfaceColor,
            aiStudio.cardStrokeColor, aiStudio.sidebarBgColor, aiStudio.mediaCardBgColor,
            aiStudio.mediaCardStrokeColor, aiStudio.actionButtonColor, aiStudio.codeBlockBgColor
        ).forEach { if (it != null) count++ }
        if (aiStudio.mediaCornerRadiusDp != AiStudioThemeTokens.DEFAULT_MEDIA_CORNER_RADIUS_DP) count++
        if (!aiStudio.showMediaBorders) count++

        componentOverrides.values.forEach { ov ->
            listOf(
                ov.backgroundColor, ov.textColor, ov.secondaryTextColor,
                ov.iconColor, ov.accentColor, ov.borderColor
            ).forEach { if (it != null) count++ }
            if (ov.cornerRadiusDp != null) count++
        }
        return count
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2

        const val COMPONENT_CARD = "card"
        const val COMPONENT_BUTTON_PRIMARY = "button_primary"
        const val COMPONENT_BUTTON_TONAL = "button_tonal"
        const val COMPONENT_LIST_ITEM = "list_item"
        const val COMPONENT_BADGE = "badge"
        const val COMPONENT_DIALOG = "dialog"
    }
}
