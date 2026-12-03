package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.widget.EditText
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.databinding.FragmentChatBinding
import com.msi.openchat.core.ui.AppBackgroundManager

object ChatThemeAdapter {

    fun apply(binding: FragmentChatBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val ch = resolved.chat
        val density = binding.root.resources.displayMetrics.density

        // 1. Toolbar & Action Icons
        binding.toolbarChat.setBackgroundColor(ch.toolbarBackground)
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

        // 2. Chat Background (solid color base + optional independent or global wallpaper)
        val wallpaper = ch.effectiveWallpaper.toAppBackgroundConfig()
        binding.coordinatorChat.setBackgroundColor(ch.chatBackground)
        AppBackgroundManager.applyBackground(
            imageView = binding.imgChatBackground,
            scrimView = binding.viewChatBackgroundScrim,
            config = wallpaper,
            isDark = resolved.isDark,
            forHome = false
        )

        // 3. Composer Bar, Input Pill, Cursor & Buttons
        binding.layoutInputBar.setBackgroundColor(ch.composerBg)
        binding.layoutRecordingBar.setBackgroundColor(ch.composerBg)
        binding.layoutDeletedUserNotice.setBackgroundColor(ch.composerBg)
        binding.textDeletedUserNotice.setTextColor(g.secondaryText)

        val inputDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ch.composerInputBg)
            cornerRadius = 24f * density
            setStroke((1f * density).toInt().coerceAtLeast(1), ch.composerInputBorder)
        }
        binding.etMessageInput.background = inputDrawable
        binding.etMessageInput.setTextColor(ch.composerText)
        binding.etMessageInput.setHintTextColor(ch.composerHint)
        applyCursorTint(binding.etMessageInput, ch.composerCursor)

        binding.btnChatAttach.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)
        binding.btnChatAi.imageTintList = ColorStateList.valueOf(ch.composerAiIcon)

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
        binding.layoutAiSmartReplies.setBackgroundColor(g.surface)
        binding.textAiSmartRepliesStatus.setTextColor(g.secondaryText)
        binding.btnDismissSmartReplies.imageTintList = ColorStateList.valueOf(g.secondaryText)

        binding.cardChatEmptyState.setCardBackgroundColor(cardTheme.backgroundColor)
        binding.cardChatEmptyState.strokeColor = cardTheme.borderColor
        binding.cardChatEmptyState.radius = cardTheme.cornerRadiusDp * density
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
