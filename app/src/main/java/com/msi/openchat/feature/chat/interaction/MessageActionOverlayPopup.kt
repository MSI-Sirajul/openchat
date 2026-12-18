package com.msi.openchat.feature.chat.interaction

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Message

/**
 * Floating focused Reaction Pill + Vertical Action Menu overlay inspired by WhatsApp,
 * Telegram, and Messenger while matching OpenChat's native Light/Dark/AMOLED/Glass themes.
 */
class MessageActionOverlayPopup(
    private val context: Context,
    private val anchorParent: View,
    private val bubbleView: View,
    private val message: Message,
    private val isOutgoing: Boolean,
    private val currentUserId: String?,
    private val isStarred: Boolean,
    private val isCurrentlySpeaking: Boolean,
    private val onReactionSelected: (emoji: String) -> Unit,
    private val onMoreReactions: () -> Unit,
    private val onActionSelected: (action: MessageAction) -> Unit
) {
    private var popupWindow: PopupWindow? = null
    private val density = context.resources.displayMetrics.density

    private fun dp(value: Int): Int = (value * density).toInt()

    @SuppressLint("InflateParams")
    fun show(startExpanded: Boolean = false) {
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.popup_message_interaction, null)

        val cluster = root.findViewById<LinearLayout>(R.id.layoutOverlayCluster)
        val reactionPill = root.findViewById<LinearLayout>(R.id.cardReactionPill)
        val quickRow = root.findViewById<LinearLayout>(R.id.layoutQuickReactionsRow)
        val btnMoreReactions = root.findViewById<ImageButton>(R.id.btnMoreReactions)
        val previewText = root.findViewById<TextView>(R.id.textOverlayBubblePreview)
        val menuScroll = root.findViewById<ScrollView>(R.id.scrollActionMenu)
        val menuCard = root.findViewById<LinearLayout>(R.id.cardActionMenu)

        val palette = resolvePalette()
        val isDark = ColorUtils.calculateLuminance(palette.surfaceColor) < 0.45

        // Style pill and menu card dynamically for Light/Dark/AMOLED/Glass themes
        reactionPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(palette.surfaceColor)
            setStroke(dp(1), palette.dividerColor)
        }
        menuCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(palette.surfaceColor)
            setStroke(dp(1), palette.dividerColor)
        }
        btnMoreReactions.imageTintList = ColorStateList.valueOf(palette.secondaryTextColor)

        // Subtle target message preview snippet inside overlay for visual focus
        val snippet = when {
            message.isDeletedForEveryone -> context.getString(R.string.msg_action_deleted_placeholder)
            !message.content.isNullOrBlank() -> message.content.orEmpty().trim()
            message.type == "image" || message.type == "photo" -> "Photo"
            message.type == "video" -> "Video"
            message.type == "audio" || message.type == "voice" -> "Voice message"
            else -> ""
        }
        if (snippet.isNotBlank()) {
            previewText.visibility = View.VISIBLE
            previewText.text = snippet
            previewText.setTextColor(if (isOutgoing) palette.accentOnColor else palette.textColor)
            previewText.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(if (isOutgoing) palette.accentColor else palette.surfaceVariantColor)
            }
        } else {
            previewText.visibility = View.GONE
        }

        // Reaction bar
        if (MessageInteractionPolicy.canReact(message)) {
            reactionPill.visibility = View.VISIBLE
            val activeEmoji = ReactionManager.activeEmojiForUser(message, currentUserId)
            ReactionCatalog.quickEmojis.forEachIndexed { idx, emoji ->
                val isActive = activeEmoji == emoji
                val emojiBtn = TextView(context).apply {
                    text = emoji
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(48))
                    contentDescription = emoji
                    if (isActive) {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(ColorUtils.setAlphaComponent(palette.accentColor, 58))
                        }
                    } else {
                        val outValue = TypedValue()
                        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                        setBackgroundResource(outValue.resourceId)
                    }
                    scaleX = 0.5f
                    scaleY = 0.5f
                    alpha = 0f
                    animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setStartDelay((idx * 24).toLong())
                        .setDuration(220L)
                        .setInterpolator(OvershootInterpolator(1.8f))
                        .start()
                    setOnClickListener {
                        dismiss()
                        onReactionSelected(emoji)
                    }
                }
                quickRow.addView(emojiBtn)
            }
            btnMoreReactions.setOnClickListener {
                dismiss()
                onMoreReactions()
            }
        } else {
            reactionPill.visibility = View.GONE
        }

        // Populate vertical menu
        var expanded = startExpanded
        fun renderMenu() {
            menuCard.removeAllViews()
            val actions = if (expanded) {
                MessageInteractionPolicy.completeActions(message, currentUserId, isStarred)
            } else {
                MessageInteractionPolicy.primaryActions(message, currentUserId, isStarred)
            }
            actions.forEachIndexed { index, action ->
                if (index > 0 && action == MessageAction.DELETE || action == MessageAction.DELETE_FOR_ME) {
                    val divider = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(1)
                        ).apply {
                            setMargins(dp(12), dp(4), dp(12), dp(4))
                        }
                        setBackgroundColor(palette.dividerColor)
                    }
                    menuCard.addView(divider)
                }

                val isDestructive = action == MessageAction.DELETE ||
                    action == MessageAction.DELETE_FOR_ME ||
                    action == MessageAction.DELETE_FOR_EVERYONE
                val labelColor = if (isDestructive) Color.parseColor("#E53935") else palette.textColor
                val iconColor = if (isDestructive) Color.parseColor("#E53935") else palette.secondaryTextColor

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    val outValue = TypedValue()
                    context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                    setBackgroundResource(outValue.resourceId)
                    contentDescription = labelFor(action)
                }

                val label = TextView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    text = labelFor(action)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(labelColor)
                }

                val icon = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                        marginStart = dp(12)
                    }
                    setImageDrawable(ContextCompat.getDrawable(context, iconFor(action))?.mutate())
                    imageTintList = ColorStateList.valueOf(iconColor)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }

                row.addView(label)
                row.addView(icon)
                row.setOnClickListener {
                    if (action == MessageAction.MORE) {
                        expanded = true
                        renderMenu()
                        menuCard.alpha = 0f
                        menuCard.animate().alpha(1f).setDuration(140L).start()
                    } else {
                        dismiss()
                        onActionSelected(action)
                    }
                }
                menuCard.addView(row)

                if (index < actions.lastIndex &&
                    actions[index + 1] != MessageAction.DELETE &&
                    actions[index + 1] != MessageAction.DELETE_FOR_ME &&
                    !isDestructive
                ) {
                    val hairline = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            1
                        ).apply {
                            setMargins(dp(16), 0, dp(16), 0)
                        }
                        setBackgroundColor(ColorUtils.setAlphaComponent(palette.dividerColor, if (isDark) 95 else 110))
                    }
                    menuCard.addView(hairline)
                }
            }
        }
        renderMenu()

        // Alignment matching bubble side
        cluster.gravity = if (isOutgoing) Gravity.END else Gravity.START
        val pillParams = reactionPill.layoutParams as LinearLayout.LayoutParams
        pillParams.gravity = if (isOutgoing) Gravity.END else Gravity.START
        reactionPill.layoutParams = pillParams
        val previewParams = previewText.layoutParams as LinearLayout.LayoutParams
        previewParams.gravity = if (isOutgoing) Gravity.END else Gravity.START
        previewText.layoutParams = previewParams
        val scrollParams = menuScroll.layoutParams as LinearLayout.LayoutParams
        scrollParams.gravity = if (isOutgoing) Gravity.END else Gravity.START
        menuScroll.layoutParams = scrollParams

        // Dismiss on outside tap
        root.setOnClickListener { dismiss() }

        // Measure and position cleanly within screen bounds
        val dm = context.resources.displayMetrics
        val maxMenuHeight = (dm.heightPixels * 0.44f).toInt()
        menuScroll.layoutParams = menuScroll.layoutParams.apply {
            height = LinearLayout.LayoutParams.WRAP_CONTENT
        }
        cluster.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels - dp(48), View.MeasureSpec.AT_MOST)
        )
        val measuredHeight = cluster.measuredHeight.coerceAtMost(dm.heightPixels - dp(64))
        if (menuScroll.measuredHeight > maxMenuHeight) {
            menuScroll.layoutParams = menuScroll.layoutParams.apply { height = maxMenuHeight }
        }

        val bubbleLoc = IntArray(2)
        bubbleView.getLocationOnScreen(bubbleLoc)
        val preferredY = (bubbleLoc[1] - dp(60)).coerceIn(dp(44), (dm.heightPixels - measuredHeight - dp(24)).coerceAtLeast(dp(44)))

        val lp = cluster.layoutParams as android.widget.FrameLayout.LayoutParams
        lp.gravity = if (isOutgoing) Gravity.TOP or Gravity.END else Gravity.TOP or Gravity.START
        lp.topMargin = preferredY
        cluster.layoutParams = lp

        // Entrance animation
        cluster.alpha = 0f
        cluster.scaleX = 0.94f
        cluster.scaleY = 0.94f
        cluster.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(170L)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()

        val popup = PopupWindow(
            root,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            true
        ).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(16).toFloat()
            animationStyle = 0
        }
        popupWindow = popup
        popup.showAtLocation(anchorParent, Gravity.NO_GRAVITY, 0, 0)
    }

    fun dismiss() {
        try {
            popupWindow?.dismiss()
        } catch (_: Exception) {}
        popupWindow = null
    }

    private fun labelFor(action: MessageAction): String = when (action) {
        MessageAction.REPLY -> context.getString(R.string.msg_action_reply)
        MessageAction.FORWARD -> context.getString(R.string.msg_action_forward)
        MessageAction.COPY -> context.getString(R.string.msg_action_copy)
        MessageAction.SMART_COPY -> context.getString(R.string.msg_action_smart_copy)
        MessageAction.TRANSLATE -> context.getString(R.string.msg_action_translate)
        MessageAction.PIN -> context.getString(R.string.msg_action_pin)
        MessageAction.UNPIN -> context.getString(R.string.msg_action_unpin)
        MessageAction.STAR -> context.getString(R.string.msg_action_star)
        MessageAction.UNSTAR -> context.getString(R.string.msg_action_unstar)
        MessageAction.EDIT -> context.getString(R.string.msg_action_edit)
        MessageAction.SELECT -> context.getString(R.string.msg_action_select)
        MessageAction.SPEAK -> context.getString(
            if (isCurrentlySpeaking) R.string.msg_action_stop_speak else R.string.msg_action_speak
        )
        MessageAction.REACTIONS_INFO -> context.getString(R.string.msg_action_reactions_info)
        MessageAction.DELETE -> context.getString(R.string.msg_action_delete)
        MessageAction.DELETE_FOR_ME -> context.getString(R.string.msg_action_delete_for_me)
        MessageAction.DELETE_FOR_EVERYONE -> context.getString(R.string.msg_action_delete_for_everyone)
        MessageAction.MORE -> context.getString(R.string.msg_action_more)
    }

    private fun iconFor(action: MessageAction): Int = when (action) {
        MessageAction.REPLY -> R.drawable.ic_reply_24
        MessageAction.FORWARD -> R.drawable.ic_forward_24
        MessageAction.COPY, MessageAction.SMART_COPY -> R.drawable.ic_copy_24
        MessageAction.TRANSLATE -> R.drawable.ic_translate_24
        MessageAction.PIN, MessageAction.UNPIN -> R.drawable.ic_pin_24
        MessageAction.STAR -> R.drawable.ic_star_24
        MessageAction.UNSTAR -> R.drawable.ic_star_filled_24
        MessageAction.EDIT -> R.drawable.ic_edit_24
        MessageAction.SELECT -> R.drawable.ic_select_all_24
        MessageAction.SPEAK -> if (isCurrentlySpeaking) R.drawable.ic_volume_off_24 else R.drawable.ic_volume_up_24
        MessageAction.REACTIONS_INFO -> R.drawable.ic_info_24
        MessageAction.DELETE, MessageAction.DELETE_FOR_ME, MessageAction.DELETE_FOR_EVERYONE -> R.drawable.ic_delete_24
        MessageAction.MORE -> R.drawable.ic_more_vert_24
    }

    private data class OverlayPalette(
        val surfaceColor: Int,
        val surfaceVariantColor: Int,
        val textColor: Int,
        val secondaryTextColor: Int,
        val dividerColor: Int,
        val accentColor: Int,
        val accentOnColor: Int
    )

    private fun resolvePalette(): OverlayPalette {
        val resolved = try {
            ServiceLocator.themeRuntime.resolvedTheme.value
        } catch (_: Exception) {
            null
        }
        val surface = resolved?.global?.surface ?: ContextCompat.getColor(context, R.color.color_surface)
        val surfaceVariant = resolved?.global?.surfaceVariant ?: ContextCompat.getColor(context, R.color.color_surface_variant)
        val text = resolved?.global?.primaryText ?: ContextCompat.getColor(context, R.color.color_primary_text)
        val secondary = resolved?.global?.secondaryText ?: ContextCompat.getColor(context, R.color.color_secondary_text)
        val divider = resolved?.global?.divider ?: ContextCompat.getColor(context, R.color.color_divider)
        val accent = resolved?.global?.primary ?: ContextCompat.getColor(context, R.color.color_primary)
        val accentOn = if (ColorUtils.calculateLuminance(accent) > 0.55) Color.BLACK else Color.WHITE
        return OverlayPalette(
            surfaceColor = ColorUtils.setAlphaComponent(surface, 245),
            surfaceVariantColor = surfaceVariant,
            textColor = text,
            secondaryTextColor = secondary,
            dividerColor = divider,
            accentColor = accent,
            accentOnColor = accentOn
        )
    }
}
