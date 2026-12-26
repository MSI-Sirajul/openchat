package com.msi.openchat.feature.chat.interaction

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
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
import com.msi.openchat.core.motion.OpenChatMotionEngine
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBlurHelper
import com.msi.openchat.data.model.Message

/**
 * Full-screen blurred Message Interaction overlay popup with zero overlap and zero 4-sided border:
 * - [DisplayMode.BOTH] (long press): Message ALWAYS sits cleanly in the middle between the
 *   reaction pill and the action menu:
 *   - Upper/middle messages: `[Reaction Pill] -> gap -> [Message] -> gap -> [Action Menu]`
 *   - Lower/bottom messages: `[Action Menu] -> gap -> [Message] -> gap -> [Reaction Pill]`
 * - [DisplayMode.EMOJI_ONLY] (single-tap -> emoji icon): Shows ONLY the reaction pill + message.
 * - [DisplayMode.MENU_ONLY] (single-tap -> 3-dot icon): Shows ONLY the action menu + message.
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
    private val displayMode: DisplayMode = DisplayMode.BOTH,
    private val onReactionSelected: (emoji: String) -> Unit,
    private val onMoreReactions: () -> Unit,
    private val onActionSelected: (action: MessageAction) -> Unit
) {
    enum class DisplayMode {
        BOTH,
        EMOJI_ONLY,
        MENU_ONLY
    }

    private var popupWindow: PopupWindow? = null
    private var isDismissing = false
    private var bubbleSnapshotBitmap: Bitmap? = null
    private var bubblePreviewView: ImageView? = null
    private var reactionPillView: View? = null
    private var menuScrollView: View? = null
    private var origBubbleTopLocal: Float = 0f
    private var originalBubbleVisibility: Int = View.VISIBLE
    private val density = context.resources.displayMetrics.density

    private fun dp(value: Int): Int = (value * density).toInt()

    @SuppressLint("InflateParams")
    fun show(startExpanded: Boolean = false) {
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.popup_message_interaction, null) as FrameLayout

        val blurredBackdrop = root.findViewById<ImageView>(R.id.imgOverlayBlurredBackdrop)
        val scrimView = root.findViewById<View>(R.id.viewBubbleSpotlightScrim)
        val bubblePreview = root.findViewById<ImageView>(R.id.imgBubblePreview)
        val reactionPill = root.findViewById<LinearLayout>(R.id.cardReactionPill)
        val quickRow = root.findViewById<LinearLayout>(R.id.layoutQuickReactionsRow)
        val btnMoreReactions = root.findViewById<ImageButton>(R.id.btnMoreReactions)
        val menuScroll = root.findViewById<ScrollView>(R.id.scrollActionMenu)
        val menuCard = root.findViewById<LinearLayout>(R.id.cardActionMenu)
        bubblePreviewView = bubblePreview
        reactionPillView = reactionPill
        menuScrollView = menuScroll

        val resolvedTheme = resolveTheme()
        val palette = resolvePalette(resolvedTheme)
        val isDark = resolvedTheme?.isDark ?: (ColorUtils.calculateLuminance(palette.surfaceColor) < 0.45)
        val hostWindow = findHostWindow(anchorParent.context) ?: findHostWindow(context)
        val reducedMotion = AppMotion.isSystemReducedMotion(context)

        // Keep background chat sharp and readable — NO full-screen blur.
        // Frosted blur is applied strictly to the reaction pill and action menu cards below.
        blurredBackdrop.setImageDrawable(null)
        blurredBackdrop.visibility = View.GONE

        // Stronger borderless scrim so the selected bubble, pill, and menu pop cleanly above toolbar/content
        val scrimColor = Color.argb(if (isDark) 0x80 else 0x46, 0, 0, 0)
        scrimView.setBackgroundColor(scrimColor)

        // Capture crisp snapshot of the bubble (no border, no stroke, no 4-sided highlight)
        val bubbleLocScreen = IntArray(2)
        bubbleView.getLocationOnScreen(bubbleLocScreen)
        val bubbleWidth = bubbleView.width
        val bubbleHeight = bubbleView.height
        val snapshot = captureBubbleSnapshot(bubbleView)
        bubbleSnapshotBitmap = snapshot
        originalBubbleVisibility = bubbleView.visibility

        // Style reaction pill & action menu with OpenChat theme + frosted glass
        if (resolvedTheme != null) {
            // Keep reaction pill crisp and high-opacity (do not overwrite async with wallpaper-only 56% blur)
            val pillSurface = ColorUtils.setAlphaComponent(palette.surfaceColor, if (isDark) 242 else 248)
            val borderStroke = GlassEffectStyler.computeGlassBorderColor(palette.dividerColor, resolvedTheme)
            reactionPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                setColor(pillSurface)
                setStroke(dp(1), borderStroke)
            }
            AppBlurHelper.applyCardRegionBlur(menuScroll, hostWindow, resolvedTheme, cornerRadiusDp = 18f)
            GlassEffectStyler.stylePopupMenuContainer(menuScroll, resolvedTheme, hostWindow = null, cornerRadiusDp = 18f)
            menuCard.setBackgroundColor(Color.TRANSPARENT)
        } else {
            reactionPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                setColor(ColorUtils.setAlphaComponent(palette.surfaceColor, if (isDark) 242 else 248))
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

        val showReactions = displayMode != DisplayMode.MENU_ONLY && MessageInteractionPolicy.canReact(message)
        val showMenu = displayMode != DisplayMode.EMOJI_ONLY

        if (showReactions) {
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

        // Populate vertical action menu only when requested
        var expanded = startExpanded
        var applyPlacementRef: ((animateBubble: Boolean) -> Unit)? = null
        fun renderMenu() {
            if (!showMenu) {
                menuScroll.visibility = View.GONE
                return
            }
            menuScroll.visibility = View.VISIBLE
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
                        applyPlacementRef?.invoke(true)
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

        val sideMargin = dp(12)
        val gapPx = dp(10)

        fun applyPlacement(animateBubble: Boolean) {
            val rootLoc = IntArray(2)
            root.getLocationOnScreen(rootLoc)
            val dm = context.resources.displayMetrics
            val containerW = if (root.width > 0) root.width else dm.widthPixels
            val containerH = if (root.height > 0) root.height else dm.heightPixels

            val rootInsets = ViewCompat.getRootWindowInsets(anchorParent)
            val sysBars = rootInsets?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // Convert screen inset bounds strictly into popup root's local coordinate space
            val safeTop = ((sysBars?.top ?: dp(24)) - rootLoc[1]).coerceAtLeast(0) + dp(8)
            val safeBottom = (containerH - (sysBars?.bottom ?: 0) - dp(12)).coerceAtLeast(safeTop + 1)

            val safeHeight = (safeBottom - safeTop).coerceAtLeast(1)
            val pillHeight = if (showReactions) {
                reactionPill.measure(
                    View.MeasureSpec.makeMeasureSpec((containerW - sideMargin * 2).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                reactionPill.measuredHeight.coerceAtLeast(dp(56))
            } else {
                0
            }

            val naturalMenuHeight = if (showMenu) {
                menuScroll.layoutParams = menuScroll.layoutParams.apply {
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                menuScroll.measure(
                    View.MeasureSpec.makeMeasureSpec((containerW - sideMargin * 2).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                menuScroll.measuredHeight
            } else {
                0
            }

            // Cap oversized expanded bubbles so the reaction pill & menu never collide with the toolbar
            val previewHeight = computeCappedPreviewHeight(
                bubbleHeight = bubbleHeight,
                safeHeight = safeHeight,
                pillHeight = pillHeight,
                naturalMenuHeight = naturalMenuHeight,
                gapPx = gapPx,
                minPreviewHeight = dp(120),
                displayMode = displayMode
            )

            // Exact bubble position relative to popup root (100% immune to status bar / cutout shifts)
            val bubbleLeftLocal = bubbleLocScreen[0] - rootLoc[0]
            val bubbleTopLocal = bubbleLocScreen[1] - rootLoc[1]
            val previewBottomLocal = bubbleTopLocal + previewHeight
            origBubbleTopLocal = bubbleTopLocal.toFloat()

            val placement = computeMenuPlacement(
                screenHeight = containerH,
                safeTop = safeTop,
                safeBottom = safeBottom,
                bubbleTop = bubbleTopLocal,
                bubbleBottom = previewBottomLocal,
                pillHeight = pillHeight,
                naturalMenuHeight = naturalMenuHeight,
                gapPx = gapPx,
                displayMode = displayMode
            )

            // Render crisp borderless floating bubble snapshot cleanly in the middle slot
            if (snapshot != null && bubbleWidth > 0 && bubbleHeight > 0 && previewHeight > 0) {
                val displayBitmap = if (bubbleHeight > previewHeight) {
                    createTopCroppedPreviewBitmap(snapshot, previewHeight, fadeHeightPx = dp(28))
                } else {
                    snapshot
                }
                bubblePreview.setImageBitmap(displayBitmap)
                bubblePreview.scaleType = if (bubbleHeight > previewHeight) {
                    ImageView.ScaleType.FIT_START
                } else {
                    ImageView.ScaleType.FIT_CENTER
                }
                bubblePreview.visibility = View.VISIBLE
                val previewLp = (bubblePreview.layoutParams as FrameLayout.LayoutParams).apply {
                    width = bubbleWidth
                    height = previewHeight
                    gravity = Gravity.TOP or Gravity.START
                    leftMargin = bubbleLeftLocal.coerceIn(0, (containerW - bubbleWidth).coerceAtLeast(0))
                    topMargin = if (animateBubble) placement.adjustedBubbleTop else bubbleTopLocal
                }
                bubblePreview.layoutParams = previewLp
                if (animateBubble && !reducedMotion) {
                    val startOffset = (bubbleTopLocal.coerceIn(safeTop, (safeBottom - previewHeight).coerceAtLeast(safeTop)) - placement.adjustedBubbleTop).toFloat()
                    bubblePreview.translationY = startOffset
                    bubblePreview.animate()
                        .translationY(0f)
                        .setDuration(190L)
                        .setInterpolator(PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f))
                        .start()
                } else {
                    bubblePreview.translationY = 0f
                }
                bubbleView.visibility = View.INVISIBLE
            } else {
                bubblePreview.visibility = View.GONE
            }

            val horizGravity = if (isOutgoing) Gravity.TOP or Gravity.END else Gravity.TOP or Gravity.START

            if (showReactions) {
                val pillLp = (reactionPill.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = horizGravity
                    topMargin = placement.pillTop
                    marginStart = sideMargin
                    marginEnd = sideMargin
                }
                reactionPill.layoutParams = pillLp
                reactionPill.pivotX = if (isOutgoing) reactionPill.measuredWidth.toFloat() else 0f
                reactionPill.pivotY = if (placement.pillPlacedBelow) 0f else pillHeight.toFloat()
            }

            if (showMenu) {
                val menuLp = (menuScroll.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = horizGravity
                    topMargin = placement.menuTop
                    height = placement.menuHeight
                    marginStart = sideMargin
                    marginEnd = sideMargin
                }
                menuScroll.layoutParams = menuLp
                menuScroll.pivotX = if (isOutgoing) dp(232).toFloat() else 0f
                menuScroll.pivotY = if (placement.menuPlacedAbove) placement.menuHeight.toFloat() else 0f
            }
        }
        applyPlacementRef = ::applyPlacement

        // Dismiss on outside tap
        root.setOnClickListener { dismiss() }

        val popup = PopupWindow(
            root,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            true
        ).apply {
            isOutsideTouchable = true
            isFocusable = true
            isClippingEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                isAttachedInDecor = false
            }
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(16).toFloat()
            animationStyle = 0
            setOnDismissListener {
                restoreOriginalBubbleAndBitmaps()
            }
        }
        popupWindow = popup

        // Hide content briefly until exact post-layout popup root origin is known (eliminates jump/overlap)
        bubblePreview.alpha = 0f
        reactionPill.alpha = 0f
        menuScroll.alpha = 0f
        blurredBackdrop.alpha = 0f
        scrimView.alpha = 0f

        popup.showAtLocation(anchorParent, Gravity.NO_GRAVITY, 0, 0)

        root.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (root.width <= 0 || root.height <= 0) return
                root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                applyPlacement(animateBubble = true)

                if (reducedMotion) {
                    scrimView.alpha = 1f
                    bubblePreview.alpha = 1f
                    if (showReactions) reactionPill.alpha = 1f
                    if (showMenu) menuScroll.alpha = 1f
                } else {
                    scrimView.animate().alpha(1f).setDuration(OpenChatMotionEngine.DURATION_FAST).start()
                    bubblePreview.alpha = 1f

                    if (showReactions) {
                        OpenChatMotionEngine.fadeZoomIn(
                            view = reactionPill,
                            durationMs = OpenChatMotionEngine.DURATION_MEDIUM,
                            startScale = 0.84f,
                            overshoot = true
                        )
                    }
                    if (showMenu) {
                        OpenChatMotionEngine.fadeZoomIn(
                            view = menuScroll,
                            durationMs = OpenChatMotionEngine.DURATION_MEDIUM,
                            startScale = 0.88f,
                            overshoot = false
                        )
                    }
                }
            }
        })
    }

    fun dismiss(immediate: Boolean = false) {
        val popup = popupWindow ?: return
        if (isDismissing) return
        val root = popup.contentView
        if (immediate || root == null || AppMotion.isSystemReducedMotion(context)) {
            popupWindow = null
            try {
                popup.dismiss()
            } catch (_: Exception) {
                restoreOriginalBubbleAndBitmaps()
            }
            return
        }
        isDismissing = true
        val preview = bubblePreviewView
        if (preview != null && preview.visibility == View.VISIBLE) {
            val lp = preview.layoutParams as? FrameLayout.LayoutParams
            val deltaY = origBubbleTopLocal - (lp?.topMargin ?: origBubbleTopLocal.toInt())
            preview.animate()
                .translationY(deltaY)
                .alpha(0.95f)
                .setDuration(120L)
                .start()
        }
        val pill = reactionPillView
        val menu = menuScrollView
        if (pill != null && pill.visibility == View.VISIBLE) {
            OpenChatMotionEngine.fadeZoomOut(pill, durationMs = 125L, endScale = 0.86f, hideAfter = false)
        }
        if (menu != null && menu.visibility == View.VISIBLE) {
            OpenChatMotionEngine.fadeZoomOut(menu, durationMs = 125L, endScale = 0.88f, hideAfter = false)
        }
        root.animate()
            .alpha(0f)
            .setDuration(135L)
            .withEndAction {
                isDismissing = false
                popupWindow = null
                try {
                    popup.dismiss()
                } catch (_: Exception) {
                    restoreOriginalBubbleAndBitmaps()
                }
            }
            .start()
    }

    private fun restoreOriginalBubbleAndBitmaps() {
        try {
            bubbleView.visibility = originalBubbleVisibility
        } catch (_: Exception) {}
        bubbleSnapshotBitmap = null
        bubblePreviewView = null
        reactionPillView = null
        menuScrollView = null
    }

    private fun captureBubbleSnapshot(view: View): Bitmap? {
        if (view.width <= 0 || view.height <= 0) return null
        return try {
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Legacy-compatible borderless scrim view (no 4-sided highlight stroke/border).
     */
    internal class BubbleSpotlightScrimView(
        context: Context,
        private val scrimColor: Int,
        @Suppress("UNUSED_PARAMETER") glowColor: Int = Color.TRANSPARENT,
        @Suppress("UNUSED_PARAMETER") ringColor: Int = Color.TRANSPARENT,
        internal val targetScreenRect: RectF,
        internal val cornerRadiusPx: Float
    ) : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(scrimColor)
        }
    }

    private fun labelFor(action: MessageAction): String = when (action) {
        MessageAction.REPLY -> context.getString(R.string.msg_action_reply)
        MessageAction.FORWARD -> context.getString(R.string.msg_action_forward)
        MessageAction.COPY -> if (message.type == com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT) {
            context.getString(R.string.msg_action_copy_call_info)
        } else {
            context.getString(R.string.msg_action_copy)
        }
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
        MessageAction.CALL_BACK -> context.getString(R.string.msg_action_call_back)
        MessageAction.VIDEO_CALL -> context.getString(R.string.msg_action_video_call)
        MessageAction.CALL_DETAILS -> context.getString(R.string.msg_action_call_details)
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
        MessageAction.REACTIONS_INFO, MessageAction.CALL_DETAILS -> R.drawable.ic_info_24
        MessageAction.DELETE, MessageAction.DELETE_FOR_ME, MessageAction.DELETE_FOR_EVERYONE -> R.drawable.ic_delete_24
        MessageAction.MORE -> R.drawable.ic_more_vert_24
        MessageAction.CALL_BACK -> R.drawable.outline_call_24
        MessageAction.VIDEO_CALL -> R.drawable.baseline_videocam_24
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
            surfaceColor = ColorUtils.setAlphaComponent(surface, 240),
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
        val adjustedBubbleTop: Int,
        val menuPlacedAbove: Boolean,
        val pillPlacedBelow: Boolean
    )

    companion object {
        /**
         * Caps the floating preview height for very tall/expanded bubbles so the reaction pill
         * and action menu always have clean breathing room inside `[safeTop, safeBottom]`.
         */
        internal fun computeCappedPreviewHeight(
            bubbleHeight: Int,
            safeHeight: Int,
            pillHeight: Int,
            naturalMenuHeight: Int,
            gapPx: Int,
            minPreviewHeight: Int,
            displayMode: DisplayMode = DisplayMode.BOTH
        ): Int {
            if (bubbleHeight <= 0) return 0
            val effPillH = if (displayMode == DisplayMode.MENU_ONLY) 0 else pillHeight.coerceAtLeast(0)
            val effMenuReserve = when (displayMode) {
                DisplayMode.EMOJI_ONLY -> 0
                DisplayMode.MENU_ONLY -> naturalMenuHeight.coerceAtMost((safeHeight * 0.45f).toInt())
                DisplayMode.BOTH -> naturalMenuHeight.coerceAtMost((safeHeight * 0.34f).toInt())
            }
            val gapsReserve = when (displayMode) {
                DisplayMode.BOTH -> gapPx * 2
                else -> gapPx
            }
            val availableForBubble = (safeHeight - effPillH - effMenuReserve - gapsReserve)
                .coerceAtLeast(minPreviewHeight.coerceAtMost(safeHeight))
            val fractionCap = (safeHeight * 0.46f).toInt().coerceAtLeast(minPreviewHeight.coerceAtMost(safeHeight))
            val maxAllowed = minOf(availableForBubble, fractionCap).coerceAtLeast(1)
            return bubbleHeight.coerceAtMost(maxAllowed)
        }

        /**
         * Top-crops a tall bubble snapshot with a gentle bottom alpha fade so it feels
         * intentionally previewed rather than abruptly cut off or stretched.
         */
        private fun createTopCroppedPreviewBitmap(
            source: Bitmap,
            targetHeight: Int,
            fadeHeightPx: Int
        ): Bitmap {
            val cropH = targetHeight.coerceIn(1, source.height)
            return try {
                val cropped = Bitmap.createBitmap(source.width, cropH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(cropped)
                canvas.drawBitmap(source, 0f, 0f, null)
                val actualFade = fadeHeightPx.coerceIn(1, cropH / 2)
                val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    shader = LinearGradient(
                        0f,
                        (cropH - actualFade).toFloat(),
                        0f,
                        cropH.toFloat(),
                        Color.WHITE,
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, (cropH - actualFade).toFloat(), source.width.toFloat(), cropH.toFloat(), fadePaint)
                cropped
            } catch (_: Throwable) {
                source
            }
        }

        /**
         * Pure non-overlapping placement calculator ensuring the message bubble ALWAYS sits
         * cleanly between the reaction pill and action menu in [DisplayMode.BOTH]:
         * - Upper/middle message (`menuPlacedAbove = false`):
         *   `[Reaction Pill] -> gap -> [Bubble] -> gap -> [Action Menu]`
         * - Lower/bottom message (`menuPlacedAbove = true`):
         *   `[Action Menu] -> gap -> [Bubble] -> gap -> [Reaction Pill]`
         * - [DisplayMode.EMOJI_ONLY]: pill above bubble if room, else below bubble.
         * - [DisplayMode.MENU_ONLY]: menu below bubble if room, else above bubble.
         *
         * If the bubble starts too close to the top or bottom edge to fit its neighbors inside
         * `[safeTop, safeBottom]`, `adjustedBubbleTop` gently shifts it into the safe region
         * so nothing ever overlaps.
         */
        internal fun computeMenuPlacement(
            screenHeight: Int,
            safeTop: Int,
            safeBottom: Int,
            bubbleTop: Int,
            bubbleBottom: Int,
            pillHeight: Int,
            naturalMenuHeight: Int,
            gapPx: Int,
            displayMode: DisplayMode = DisplayMode.BOTH
        ): MenuPlacement {
            val effectiveBottom = safeBottom.coerceAtLeast(safeTop + 1).coerceAtMost(screenHeight)
            val safeHeight = (effectiveBottom - safeTop).coerceAtLeast(1)
            val bubbleH = (bubbleBottom - bubbleTop).coerceAtLeast(1)
            val effPillH = if (displayMode == DisplayMode.MENU_ONLY) 0 else pillHeight.coerceAtLeast(0)
            val effNatMenuH = if (displayMode == DisplayMode.EMOJI_ONLY) 0 else naturalMenuHeight.coerceAtLeast(0)

            // Handle EMOJI_ONLY mode cleanly
            if (displayMode == DisplayMode.EMOJI_ONLY) {
                val roomAbove = bubbleTop - gapPx - safeTop
                val roomBelow = effectiveBottom - bubbleBottom - gapPx
                val placePillBelow = roomAbove < effPillH && roomBelow >= roomAbove
                var adjTop = bubbleTop
                if (!placePillBelow) {
                    val neededTop = safeTop + effPillH + gapPx
                    if (adjTop < neededTop) adjTop = neededTop
                    val maxTop = effectiveBottom - bubbleH
                    if (adjTop > maxTop) adjTop = maxTop.coerceAtLeast(safeTop)
                    val pillTop = (adjTop - gapPx - effPillH).coerceAtLeast(safeTop)
                    return MenuPlacement(
                        pillTop = pillTop,
                        menuTop = 0,
                        menuHeight = 0,
                        adjustedBubbleTop = adjTop,
                        menuPlacedAbove = false,
                        pillPlacedBelow = false
                    )
                } else {
                    val maxBottom = effectiveBottom - effPillH - gapPx
                    if (adjTop + bubbleH > maxBottom) adjTop = (maxBottom - bubbleH).coerceAtLeast(safeTop)
                    val pillTop = (adjTop + bubbleH + gapPx).coerceAtMost((effectiveBottom - effPillH).coerceAtLeast(safeTop))
                    return MenuPlacement(
                        pillTop = pillTop,
                        menuTop = 0,
                        menuHeight = 0,
                        adjustedBubbleTop = adjTop,
                        menuPlacedAbove = false,
                        pillPlacedBelow = true
                    )
                }
            }

            // Handle MENU_ONLY mode cleanly
            if (displayMode == DisplayMode.MENU_ONLY) {
                val roomBelow = (effectiveBottom - bubbleBottom - gapPx).coerceAtLeast(0)
                val roomAbove = (bubbleTop - gapPx - safeTop).coerceAtLeast(0)
                val placeMenuAbove = roomBelow < effNatMenuH && roomAbove > roomBelow
                var adjTop = bubbleTop
                if (!placeMenuAbove) {
                    val menuH = effNatMenuH.coerceAtMost((safeHeight - bubbleH - gapPx).coerceAtLeast(1))
                    val overflowBottom = (adjTop + bubbleH + gapPx + menuH) - effectiveBottom
                    if (overflowBottom > 0) adjTop = (adjTop - overflowBottom).coerceAtLeast(safeTop)
                    val menuTop = adjTop + bubbleH + gapPx
                    return MenuPlacement(
                        pillTop = 0,
                        menuTop = menuTop,
                        menuHeight = menuH.coerceAtMost((effectiveBottom - menuTop).coerceAtLeast(1)),
                        adjustedBubbleTop = adjTop,
                        menuPlacedAbove = false,
                        pillPlacedBelow = false
                    )
                } else {
                    val menuH = effNatMenuH.coerceAtMost((safeHeight - bubbleH - gapPx).coerceAtLeast(1))
                    val neededTop = safeTop + menuH + gapPx
                    if (adjTop < neededTop) adjTop = neededTop.coerceAtMost((effectiveBottom - bubbleH).coerceAtLeast(safeTop))
                    val availAbove = (adjTop - gapPx - safeTop).coerceAtLeast(1)
                    val finalMenuH = menuH.coerceAtMost(availAbove)
                    val menuTop = (adjTop - gapPx - finalMenuH).coerceAtLeast(safeTop)
                    return MenuPlacement(
                        pillTop = 0,
                        menuTop = menuTop,
                        menuHeight = finalMenuH,
                        adjustedBubbleTop = adjTop,
                        menuPlacedAbove = true,
                        pillPlacedBelow = false
                    )
                }
            }

            // BOTH mode: message is ALWAYS strictly between pill and menu with ZERO overlap!
            val spaceBelowRaw = (effectiveBottom - bubbleBottom - gapPx).coerceAtLeast(0)
            val spaceAboveRaw = (bubbleTop - gapPx - safeTop).coerceAtLeast(0)
            val placeMenuAbove = spaceBelowRaw < effNatMenuH && spaceAboveRaw >= spaceBelowRaw

            val pillReserve = if (effPillH > 0) effPillH + gapPx else 0
            val maxMenuBudget = (safeHeight - bubbleH - pillReserve - (if (effNatMenuH > 0) gapPx else 0)).coerceAtLeast(1)
            val resolvedMenuH = effNatMenuH.coerceAtMost(maxMenuBudget)

            return if (!placeMenuAbove) {
                // Upper / middle message: [Reaction Pill] -> gap -> [Bubble] -> gap -> [Action Menu]
                val minBubbleTop = safeTop + pillReserve
                val maxBubbleTop = (effectiveBottom - resolvedMenuH - (if (resolvedMenuH > 0) gapPx else 0) - bubbleH)
                    .coerceAtLeast(minBubbleTop)
                val adjBubbleTop = bubbleTop.coerceIn(minBubbleTop, maxBubbleTop)
                val adjBubbleBottom = adjBubbleTop + bubbleH
                val pillTop = (adjBubbleTop - gapPx - effPillH).coerceAtLeast(safeTop)
                val menuTop = adjBubbleBottom + gapPx
                val finalMenuH = resolvedMenuH.coerceAtMost((effectiveBottom - menuTop).coerceAtLeast(1))
                MenuPlacement(
                    pillTop = pillTop,
                    menuTop = menuTop,
                    menuHeight = finalMenuH,
                    adjustedBubbleTop = adjBubbleTop,
                    menuPlacedAbove = false,
                    pillPlacedBelow = false
                )
            } else {
                // Lower / bottom message (exact opposite!): [Action Menu] -> gap -> [Bubble] -> gap -> [Reaction Pill]
                val minBubbleTop = safeTop + resolvedMenuH + (if (resolvedMenuH > 0) gapPx else 0)
                val maxBubbleTop = (effectiveBottom - pillReserve - bubbleH).coerceAtLeast(minBubbleTop)
                val adjBubbleTop = bubbleTop.coerceIn(minBubbleTop, maxBubbleTop)
                val adjBubbleBottom = adjBubbleTop + bubbleH
                val availAbove = (adjBubbleTop - gapPx - safeTop).coerceAtLeast(1)
                val finalMenuH = resolvedMenuH.coerceAtMost(availAbove)
                val menuTop = (adjBubbleTop - gapPx - finalMenuH).coerceAtLeast(safeTop)
                val pillTop = (adjBubbleBottom + gapPx).coerceAtMost((effectiveBottom - effPillH).coerceAtLeast(safeTop))
                MenuPlacement(
                    pillTop = pillTop,
                    menuTop = menuTop,
                    menuHeight = finalMenuH,
                    adjustedBubbleTop = adjBubbleTop,
                    menuPlacedAbove = true,
                    pillPlacedBelow = true
                )
            }
        }
    }
}
