package com.msi.openchat.feature.chat.interaction

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBlurHelper
import com.msi.openchat.data.model.Message

/**
 * Floating focused Reaction Pill + Vertical Action Menu overlay with a real-time
 * spotlight cutout around the held [bubbleView] so the selected message stays
 * bright, highlighted, clearly visible, and completely stationary:
 * - Default (enough room below): reaction pill above bubble, action menu below bubble.
 * - Bottom message (not enough room below): reaction pill above bubble, action menu stacked
 *   above the reaction pill.
 *
 * Fully synchronized with OpenChat's theme engine, frosted glass blur ([AppBlurHelper]),
 * and reduced-motion-aware animations ([AppMotion]).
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
    private var isDismissing = false
    private val density = context.resources.displayMetrics.density

    private fun dp(value: Int): Int = (value * density).toInt()

    @SuppressLint("InflateParams")
    fun show(startExpanded: Boolean = false) {
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.popup_message_interaction, null) as FrameLayout

        val scrimPlaceholder = root.findViewById<View>(R.id.viewBubbleSpotlightScrim)
        val reactionPill = root.findViewById<LinearLayout>(R.id.cardReactionPill)
        val quickRow = root.findViewById<LinearLayout>(R.id.layoutQuickReactionsRow)
        val btnMoreReactions = root.findViewById<ImageButton>(R.id.btnMoreReactions)
        val menuScroll = root.findViewById<ScrollView>(R.id.scrollActionMenu)
        val menuCard = root.findViewById<LinearLayout>(R.id.cardActionMenu)

        val resolvedTheme = resolveTheme()
        val palette = resolvePalette(resolvedTheme)
        val isDark = resolvedTheme?.isDark ?: (ColorUtils.calculateLuminance(palette.surfaceColor) < 0.45)
        val hostWindow = findHostWindow(anchorParent.context) ?: findHostWindow(context)
        val reducedMotion = AppMotion.isSystemReducedMotion(context)

        // Exact bubble coordinates on screen (never moves or hides the original bubble)
        val bubbleLoc = IntArray(2)
        bubbleView.getLocationOnScreen(bubbleLoc)
        val bubbleLeft = bubbleLoc[0]
        val bubbleTop = bubbleLoc[1]
        val bubbleRight = bubbleLeft + bubbleView.width
        val bubbleBottom = bubbleTop + bubbleView.height
        val bubbleCornerRadiusPx = ((resolvedTheme?.bubbles?.cornerRadiusDp ?: 18f).coerceIn(10f, 24f)) * density

        // Replace scrim placeholder with hardware-layer spotlight cutout highlighting the held bubble
        val scrimColor = Color.argb(if (isDark) 0x9C else 0x6E, 0, 0, 0)
        val glowColor = ColorUtils.setAlphaComponent(palette.accentColor, if (isDark) 130 else 105)
        val ringColor = ColorUtils.setAlphaComponent(
            if (isDark) ColorUtils.blendARGB(palette.accentColor, Color.WHITE, 0.35f) else palette.accentColor,
            if (isDark) 235 else 210
        )
        val spotlightView = BubbleSpotlightScrimView(
            context = context,
            scrimColor = scrimColor,
            glowColor = glowColor,
            ringColor = ringColor,
            targetScreenRect = RectF(
                bubbleLeft.toFloat(),
                bubbleTop.toFloat(),
                bubbleRight.toFloat(),
                bubbleBottom.toFloat()
            ),
            cornerRadiusPx = bubbleCornerRadiusPx
        )
        val placeholderIdx = root.indexOfChild(scrimPlaceholder)
        if (placeholderIdx >= 0) {
            root.removeViewAt(placeholderIdx)
            root.addView(
                spotlightView,
                placeholderIdx,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }

        // Style reaction pill & action menu with OpenChat theme + frosted blur
        if (resolvedTheme != null) {
            AppBlurHelper.applyCardRegionBlur(reactionPill, hostWindow, resolvedTheme, cornerRadiusDp = 999f)
            AppBlurHelper.applyCardRegionBlur(menuScroll, hostWindow, resolvedTheme, cornerRadiusDp = 18f)
            GlassEffectStyler.stylePopupMenuContainer(menuScroll, resolvedTheme, hostWindow = null, cornerRadiusDp = 18f)
            menuCard.setBackgroundColor(Color.TRANSPARENT)
        } else {
            reactionPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                setColor(palette.surfaceColor)
                setStroke(dp(1), palette.dividerColor)
            }
            menuScroll.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(palette.surfaceColor)
                setStroke(dp(1), palette.dividerColor)
            }
            menuCard.setBackgroundColor(Color.TRANSPARENT)
        }
        btnMoreReactions.imageTintList = ColorStateList.valueOf(palette.secondaryTextColor)

        val canReact = MessageInteractionPolicy.canReact(message)
        if (canReact) {
            reactionPill.visibility = View.VISIBLE
            val activeEmoji = ReactionManager.activeEmojiForUser(message, currentUserId)
            ReactionCatalog.quickEmojis.forEachIndexed { idx, emoji ->
                val isActive = activeEmoji == emoji
                val emojiBtn = TextView(context).apply {
                    text = emoji
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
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
                        if (outValue.resourceId != 0) setBackgroundResource(outValue.resourceId)
                    }
                    if (!reducedMotion) {
                        scaleX = 0.55f
                        scaleY = 0.55f
                        alpha = 0f
                        animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setStartDelay((idx * 20).toLong())
                            .setDuration(200L)
                            .setInterpolator(OvershootInterpolator(1.6f))
                            .start()
                    }
                    setOnClickListener {
                        dismiss(immediate = true)
                        onReactionSelected(emoji)
                    }
                }
                quickRow.addView(emojiBtn)
            }
            btnMoreReactions.setOnClickListener {
                dismiss(immediate = true)
                onMoreReactions()
            }
        } else {
            reactionPill.visibility = View.GONE
        }

        // Compute safe vertical bounds from window insets so overlays never overlap status/nav bars
        val dm = context.resources.displayMetrics
        val rootInsets = ViewCompat.getRootWindowInsets(anchorParent)
        val sysBars = rootInsets?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val safeTop = (sysBars?.top ?: dp(24)) + dp(8)
        val safeBottom = dm.heightPixels - (sysBars?.bottom ?: 0) - dp(12)
        val sideMargin = dp(12)
        val gapPx = dp(8)

        fun applyPlacement() {
            val pillHeight = if (canReact) {
                reactionPill.measure(
                    View.MeasureSpec.makeMeasureSpec((dm.widthPixels - sideMargin * 2).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                reactionPill.measuredHeight
            } else {
                0
            }

            menuScroll.layoutParams = menuScroll.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            menuScroll.measure(
                View.MeasureSpec.makeMeasureSpec((dm.widthPixels - sideMargin * 2).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val naturalMenuHeight = menuScroll.measuredHeight

            val placement = computeMenuPlacement(
                screenHeight = dm.heightPixels,
                safeTop = safeTop,
                safeBottom = safeBottom,
                bubbleTop = bubbleTop,
                bubbleBottom = bubbleBottom,
                pillHeight = pillHeight,
                naturalMenuHeight = naturalMenuHeight,
                gapPx = gapPx
            )

            val horizGravity = if (isOutgoing) Gravity.TOP or Gravity.END else Gravity.TOP or Gravity.START

            if (canReact) {
                val pillLp = (reactionPill.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = horizGravity
                    topMargin = placement.pillTop
                    marginStart = sideMargin
                    marginEnd = sideMargin
                }
                reactionPill.layoutParams = pillLp
            }

            val menuLp = (menuScroll.layoutParams as FrameLayout.LayoutParams).apply {
                gravity = horizGravity
                topMargin = placement.menuTop
                height = placement.menuHeight
                marginStart = sideMargin
                marginEnd = sideMargin
            }
            menuScroll.layoutParams = menuLp

            // Pivot animations from the edge closest to the message bubble
            menuScroll.pivotX = if (isOutgoing) dp(232).toFloat() else 0f
            menuScroll.pivotY = if (placement.menuPlacedAbove) placement.menuHeight.toFloat() else 0f
            reactionPill.pivotX = if (isOutgoing) reactionPill.measuredWidth.toFloat() else 0f
            reactionPill.pivotY = pillHeight.toFloat()
        }

        // Populate vertical action menu
        var expanded = startExpanded
        fun renderMenu() {
            menuCard.removeAllViews()
            val actions = if (expanded) {
                MessageInteractionPolicy.completeActions(message, currentUserId, isStarred)
            } else {
                MessageInteractionPolicy.primaryActions(message, currentUserId, isStarred)
            }
            actions.forEachIndexed { index, action ->
                if (index > 0 && (action == MessageAction.DELETE || action == MessageAction.DELETE_FOR_ME)) {
                    val divider = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(1)
                        ).apply {
                            setMargins(dp(12), dp(3), dp(12), dp(3))
                        }
                        setBackgroundColor(palette.dividerColor)
                    }
                    menuCard.addView(divider)
                }

                val isDestructive = action == MessageAction.DELETE ||
                    action == MessageAction.DELETE_FOR_ME ||
                    action == MessageAction.DELETE_FOR_EVERYONE
                val labelColor = if (isDestructive) palette.errorColor else palette.textColor
                val iconColor = if (isDestructive) palette.errorColor else palette.secondaryTextColor

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(46)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    val outValue = TypedValue()
                    context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                    if (outValue.resourceId != 0) setBackgroundResource(outValue.resourceId)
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
                        applyPlacement()
                        AppMotion.animateOverflowPopupContent(menuCard)
                    } else {
                        dismiss(immediate = true)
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
        applyPlacement()

        // Dismiss on outside tap
        root.setOnClickListener { dismiss() }

        // Entrance animation synced with AppMotion curves
        if (!reducedMotion) {
            val decel = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
            spotlightView.alpha = 0f
            spotlightView.animate().alpha(1f).setDuration(150L).start()

            if (canReact) {
                reactionPill.alpha = 0f
                reactionPill.scaleX = 0.88f
                reactionPill.scaleY = 0.88f
                reactionPill.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(OvershootInterpolator(1.25f))
                    .start()
            }

            menuScroll.alpha = 0f
            menuScroll.scaleX = 0.92f
            menuScroll.scaleY = 0.92f
            menuScroll.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .setInterpolator(decel)
                .start()
        }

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

    fun dismiss(immediate: Boolean = false) {
        val popup = popupWindow ?: return
        if (isDismissing) return
        if (immediate || AppMotion.isSystemReducedMotion(context)) {
            popupWindow = null
            try {
                popup.dismiss()
            } catch (_: Exception) {}
            return
        }
        isDismissing = true
        val content = popup.contentView
        if (content == null || !content.isAttachedToWindow) {
            isDismissing = false
            popupWindow = null
            try {
                popup.dismiss()
            } catch (_: Exception) {}
            return
        }
        content.animate()
            .alpha(0f)
            .setDuration(120L)
            .withEndAction {
                isDismissing = false
                popupWindow = null
                try {
                    popup.dismiss()
                } catch (_: Exception) {}
            }
            .start()
    }

    /**
     * Fullscreen scrim that punches out a bright rounded-rect spotlight window directly over
     * the held message bubble and outlines it with a crisp theme-primary highlight ring.
     */
    internal class BubbleSpotlightScrimView(
        context: Context,
        private val scrimColor: Int,
        private val glowColor: Int,
        private val ringColor: Int,
        internal val targetScreenRect: RectF,
        internal val cornerRadiusPx: Float
    ) : View(context) {
        private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = glowColor
            strokeWidth = 5f * resources.displayMetrics.density
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ringColor
            strokeWidth = 1.75f * resources.displayMetrics.density
        }
        private val drawRect = RectF()
        private val viewLoc = IntArray(2)
        private val padPx = 3f * resources.displayMetrics.density

        init {
            // Software/offscreen layer ensures PorterDuff.Mode.CLEAR cuts out the scrim cleanly
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(scrimColor)
            if (targetScreenRect.width() <= 0f || targetScreenRect.height() <= 0f) return

            getLocationOnScreen(viewLoc)
            drawRect.set(
                targetScreenRect.left - viewLoc[0] - padPx,
                targetScreenRect.top - viewLoc[1] - padPx,
                targetScreenRect.right - viewLoc[0] + padPx,
                targetScreenRect.bottom - viewLoc[1] + padPx
            )
            val radius = cornerRadiusPx + padPx
            canvas.drawRoundRect(drawRect, radius, radius, clearPaint)
            canvas.drawRoundRect(drawRect, radius, radius, glowPaint)
            canvas.drawRoundRect(drawRect, radius, radius, ringPaint)
        }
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
        val textColor: Int,
        val secondaryTextColor: Int,
        val dividerColor: Int,
        val accentColor: Int,
        val errorColor: Int
    )

    private fun resolveTheme(): ResolvedTheme? = try {
        ServiceLocator.themeRuntime.resolvedTheme.value
    } catch (_: Exception) {
        null
    }

    private fun resolvePalette(resolved: ResolvedTheme?): OverlayPalette {
        val surface = resolved?.global?.surface ?: ContextCompat.getColor(context, R.color.color_surface)
        val text = resolved?.global?.primaryText ?: ContextCompat.getColor(context, R.color.color_primary_text)
        val secondary = resolved?.global?.secondaryText ?: ContextCompat.getColor(context, R.color.color_secondary_text)
        val divider = resolved?.global?.divider ?: ContextCompat.getColor(context, R.color.color_divider)
        val accent = resolved?.global?.primary ?: ContextCompat.getColor(context, R.color.color_primary)
        val error = resolved?.global?.error ?: Color.parseColor("#E53935")
        return OverlayPalette(
            surfaceColor = ColorUtils.setAlphaComponent(surface, 238),
            textColor = text,
            secondaryTextColor = secondary,
            dividerColor = divider,
            accentColor = accent,
            errorColor = error
        )
    }

    private fun findHostWindow(ctx: Context?): Window? {
        var current = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current.window
            current = current.baseContext
        }
        return null
    }

    internal data class MenuPlacement(
        val pillTop: Int,
        val menuTop: Int,
        val menuHeight: Int,
        val menuPlacedAbove: Boolean
    )

    companion object {
        /**
         * Pure placement calculator guaranteeing the message bubble itself is never moved:
         * - If there is enough space below [bubbleBottom] for the menu, place the pill above
         *   the bubble and the menu directly below the bubble.
         * - Otherwise (e.g., last/bottom messages), keep the pill just above the bubble and
         *   stack the action menu cleanly ABOVE the pill.
         */
        internal fun computeMenuPlacement(
            screenHeight: Int,
            safeTop: Int,
            safeBottom: Int,
            bubbleTop: Int,
            bubbleBottom: Int,
            pillHeight: Int,
            naturalMenuHeight: Int,
            gapPx: Int
        ): MenuPlacement {
            val effectiveBottom = safeBottom.coerceAtLeast(safeTop + 1).coerceAtMost(screenHeight)
            val spaceBelow = (effectiveBottom - bubbleBottom - gapPx).coerceAtLeast(0)
            val pillSpace = if (pillHeight > 0) pillHeight + gapPx else 0
            val spaceAboveForMenu = (bubbleTop - pillSpace - gapPx - safeTop).coerceAtLeast(0)

            val placeAbove = spaceBelow < naturalMenuHeight && spaceAboveForMenu >= spaceBelow

            return if (!placeAbove) {
                val menuHeight = naturalMenuHeight.coerceAtMost(spaceBelow.coerceAtLeast(1))
                val maxMenuTop = (effectiveBottom - menuHeight).coerceAtLeast(safeTop)
                val menuTop = (bubbleBottom + gapPx).coerceIn(safeTop, maxMenuTop)
                val pillTop = if (pillHeight > 0) {
                    (bubbleTop - gapPx - pillHeight).coerceAtLeast(safeTop)
                } else {
                    safeTop
                }
                MenuPlacement(
                    pillTop = pillTop,
                    menuTop = menuTop,
                    menuHeight = menuHeight,
                    menuPlacedAbove = false
                )
            } else {
                val pillTop = if (pillHeight > 0) {
                    (bubbleTop - gapPx - pillHeight).coerceAtLeast(safeTop)
                } else {
                    bubbleTop.coerceAtLeast(safeTop)
                }
                val availableAbove = (pillTop - gapPx - safeTop).coerceAtLeast(0)
                val maxAllowedHeight = availableAbove.coerceAtLeast((bubbleTop - safeTop - gapPx).coerceAtLeast(1))
                val menuHeight = naturalMenuHeight.coerceAtMost(
                    if (availableAbove > 0) availableAbove else maxAllowedHeight
                )
                val menuTop = (pillTop - gapPx - menuHeight).coerceAtLeast(safeTop)
                MenuPlacement(
                    pillTop = pillTop,
                    menuTop = menuTop,
                    menuHeight = menuHeight,
                    menuPlacedAbove = true
                )
            }
        }
    }
}
