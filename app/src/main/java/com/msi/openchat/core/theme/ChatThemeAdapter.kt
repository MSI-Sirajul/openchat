package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.widget.EditText
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.databinding.FragmentChatBinding
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.AppBlurHelper

object ChatThemeAdapter {

    fun apply(binding: FragmentChatBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val ch = resolved.chat
        val density = binding.root.resources.displayMetrics.density

        val wallpaper = ch.effectiveWallpaper.toAppBackgroundConfig()
        val hasWallpaper = wallpaper.isCustom
        val chatBarAlpha = if (hasWallpaper) {
            val opacityFrac = AppBackgroundManager.computeBackgroundAlpha(wallpaper.opacityPercent)
            kotlin.math.round(255f - (115f * opacityFrac)).toInt().coerceIn(120, 255)
        } else {
            255
        }

        val hasIndependentChatWallpaper = ch.effectiveWallpaper != g.wallpaper && hasWallpaper
        val hostMainBg = binding.root.rootView?.findViewById<View>(R.id.img_main_app_background)
        val hostMainScrim = binding.root.rootView?.findViewById<View>(R.id.view_main_app_background_scrim)
        val useSharedHostBg = hasWallpaper && !hasIndependentChatWallpaper && hostMainBg != null
        val hostWindow = (binding.root.context as? android.app.Activity)?.window
        val blurBgView: View? = if (useSharedHostBg) hostMainBg else binding.imgChatBackground
        val blurScrimView: View? = if (useSharedHostBg) hostMainScrim else binding.viewChatBackgroundScrim

        // 1. Toolbar & Action Icons (subtle frosted blur over wallpaper)
        AppBlurHelper.applyChromeBarBlur(
            barView = binding.toolbarChat,
            hostWindow = hostWindow,
            resolved = resolved,
            baseColor = ch.toolbarBackground,
            isBottomBar = false,
            backgroundImageView = blurBgView,
            backgroundScrimView = blurScrimView
        )
        binding.toolbarChat.navigationIcon?.let { icon ->
            val wrapped = icon.mutate()
            wrapped.setTint(ch.toolbarBackIcon)
            binding.toolbarChat.navigationIcon = wrapped
        }
        binding.toolbarChat.setNavigationIconTint(ch.toolbarBackIcon)
        binding.textChatContactName.setTextColor(ch.toolbarTitle)
        binding.textChatContactStatus.setTextColor(ch.toolbarSubtitle)
        binding.textChatAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.textChatAvatar.setTextColor(g.avatarText)

        binding.btnChatCall.imageTintList = ColorStateList.valueOf(ch.toolbarAudioCallIcon)
        binding.btnChatVideoCall.imageTintList = ColorStateList.valueOf(ch.toolbarVideoCallIcon)
        binding.btnChatMore.imageTintList = ColorStateList.valueOf(ch.toolbarOverflowIcon)

        binding.viewChatToolbarDivider.setBackgroundColor(ch.divider)
        binding.viewChatComposerDivider.setBackgroundColor(ch.divider)

        // 2. Chat Background (share MainActivity's fixed full-screen layer when inheriting global wallpaper)
        binding.coordinatorChat.setBackgroundColor(if (useSharedHostBg) Color.TRANSPARENT else ch.chatBackground)
        if (useSharedHostBg) {
            AppBackgroundManager.clearBackground(binding.imgChatBackground, binding.viewChatBackgroundScrim)
        } else {
            AppBackgroundManager.applyBackground(
                imageView = binding.imgChatBackground,
                scrimView = binding.viewChatBackgroundScrim,
                config = wallpaper,
                isDark = resolved.isDark,
                forHome = false,
                blurRadiusDp = resolved.glass.wallpaperBlurDp
            )
        }

        // 3. Composer Bar, Input Pill, Cursor & Buttons (subtle frosted blur over wallpaper)
        val effectiveComposerBg = ColorUtils.setAlphaComponent(ch.composerBg, chatBarAlpha)
        AppBlurHelper.applyChromeBarBlur(
            barView = binding.layoutInputBar,
            hostWindow = hostWindow,
            resolved = resolved,
            baseColor = ch.composerBg,
            isBottomBar = true,
            backgroundImageView = blurBgView,
            backgroundScrimView = blurScrimView
        )
        binding.layoutRecordingBar.setBackgroundColor(effectiveComposerBg)
        binding.layoutDeletedUserNotice.setBackgroundColor(effectiveComposerBg)
        binding.textDeletedUserNotice.setTextColor(g.secondaryText)

        val inputDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(GlassEffectStyler.computeGlassSurfaceColor(ch.composerInputBg, resolved))
            cornerRadius = 24f * density
            setStroke(
                (1f * density).toInt().coerceAtLeast(1),
                GlassEffectStyler.computeGlassBorderColor(ch.composerInputBorder, resolved)
            )
        }
        binding.layoutComposerInputPill.background = inputDrawable
        binding.etMessageInput.background = null
        binding.etMessageInput.setTextColor(ch.composerText)
        binding.etMessageInput.setHintTextColor(ch.composerHint)
        applyCursorTint(binding.etMessageInput, ch.composerCursor)

        binding.btnChatAttach.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)
        binding.btnChatEmoji.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)

        val sendBgDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ch.composerSendBg)
        }
        binding.btnChatSendOrMic.background = sendBgDrawable
        binding.btnChatSendOrMic.setColorFilter(ch.composerSendIcon)

        binding.btnSendRecording.backgroundTintList = ColorStateList.valueOf(ch.composerSendBg)
        binding.btnSendRecording.iconTint = ColorStateList.valueOf(ch.composerSendIcon)
        binding.btnSendRecording.setTextColor(ch.composerSendIcon)

        // 4. Smart Replies Strip & Empty State Card
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)
        val tonalTheme = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        binding.layoutAiSmartReplies.setBackgroundColor(
            GlassEffectStyler.computeGlassPanelColor(g.surface, resolved)
        )
        binding.textAiSmartRepliesStatus.setTextColor(g.secondaryText)
        binding.btnDismissSmartReplies.imageTintList = ColorStateList.valueOf(g.secondaryText)

        GlassEffectStyler.styleSurface(
            view = binding.cardChatEmptyState,
            resolved = resolved,
            customBg = cardTheme.backgroundColor,
            customBorder = g.divider,
            cornerRadiusDp = 20f,
            strokeWidthDp = 0f
        )
        binding.layoutChatEmptyIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgChatEmptyIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textChatEmptyTitle.setTextColor(g.primaryText)
        binding.textChatEmptySubtitle.setTextColor(g.secondaryText)

        listOf(
            binding.btnChatSuggestion1,
            binding.btnChatSuggestion2,
            binding.btnChatSuggestion3,
            binding.btnChatSuggestion4
        ).forEach { btn ->
            btn.backgroundTintList = ColorStateList.valueOf(tonalTheme.backgroundColor)
            btn.strokeColor = ColorStateList.valueOf(tonalTheme.borderColor)
            btn.setTextColor(tonalTheme.textColor)
        }

        // 5. Typing Indicator Bubble
        BubbleThemeAdapter.applyTypingIndicator(binding, resolved)

        // 6. Selection Toolbar, Pinned Banner, Reply/Edit Composer Bar & Inline Emoji Panel
        binding.layoutSelectionToolbar.setBackgroundColor(
            ColorUtils.setAlphaComponent(ch.toolbarBackground, chatBarAlpha)
        )
        binding.textSelectionCount.setTextColor(ch.toolbarTitle)
        listOf(
            binding.btnSelectionClose,
            binding.btnSelectionReply,
            binding.btnSelectionStar,
            binding.btnSelectionCopy,
            binding.btnSelectionForward
        ).forEach { it.imageTintList = ColorStateList.valueOf(ch.toolbarOverflowIcon) }
        binding.btnSelectionDelete.imageTintList = ColorStateList.valueOf(g.error)

        binding.layoutPinnedBanner.setBackgroundColor(
            GlassEffectStyler.computeGlassPanelColor(g.surface, resolved)
        )
        binding.viewPinnedAccentBar.setBackgroundColor(g.primary)
        binding.iconPinnedBanner.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textPinnedTitle.setTextColor(g.primary)
        binding.textPinnedSnippet.setTextColor(g.primaryText)
        binding.btnUnpinBanner.imageTintList = ColorStateList.valueOf(g.secondaryText)

        binding.layoutReplyEditBar.setBackgroundColor(effectiveComposerBg)
        binding.viewReplyEditAccent.setBackgroundColor(g.primary)
        binding.iconReplyEditBar.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textReplyEditTitle.setTextColor(g.primary)
        binding.textReplyEditSnippet.setTextColor(ch.composerHint)
        binding.btnCancelReplyEdit.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)

        binding.containerInlineEmojiPanel.setBackgroundColor(g.surface)

        // 7. In-Chat Search Bar & Jump-to-Bottom Button
        binding.layoutChatSearchBar.setBackgroundColor(
            GlassEffectStyler.computeGlassPanelColor(g.surface, resolved)
        )
        binding.iconChatSearch.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.etChatSearch.setTextColor(g.primaryText)
        binding.etChatSearch.setHintTextColor(g.secondaryText)
        applyCursorTint(binding.etChatSearch, ch.composerCursor)
        binding.textChatSearchCount.setTextColor(g.secondaryText)
        listOf(
            binding.btnChatSearchPrev,
            binding.btnChatSearchNext,
            binding.btnChatSearchClose
        ).forEach { it.imageTintList = ColorStateList.valueOf(g.secondaryText) }

        val jumpBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(GlassEffectStyler.computeGlassSurfaceColor(g.surface, resolved))
            setStroke((1f * density).toInt().coerceAtLeast(1), g.divider)
        }
        binding.btnJumpToBottom.background = jumpBg
        binding.btnJumpToBottom.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.badgeJumpUnreadCount.backgroundTintList = ColorStateList.valueOf(g.primary)
    }

    fun applyCursorTint(editText: EditText, @ColorInt cursorColor: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val density = editText.resources.displayMetrics.density
            val cursor = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(cursorColor)
                setSize((2f * density).toInt().coerceAtLeast(2), (18f * density).toInt())
            }
            editText.textCursorDrawable = cursor
        }
        editText.highlightColor = ColorUtils.setAlphaComponent(cursorColor, 72)
    }
}
