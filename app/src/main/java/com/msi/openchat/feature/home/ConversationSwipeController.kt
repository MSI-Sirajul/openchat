package com.msi.openchat.feature.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.data.model.Conversation
import kotlin.math.abs
import kotlin.math.min

/**
 * Horizontal swipe actions for the Home chat list:
 * - Swipe right: Pin / Unpin conversation
 * - Swipe left: Mute / Unmute conversation
 *
 * Rows spring back cleanly after crossing the trigger threshold without removing the row.
 */
class ConversationSwipeController(
    private val context: Context,
    private val getItemAt: (Int) -> Conversation?,
    private val isPinned: (String) -> Boolean,
    private val isMuted: (String) -> Boolean,
    private val isSwipeEnabled: () -> Boolean,
    private val onSwipePin: (Conversation) -> Unit,
    private val onSwipeMute: (Conversation) -> Unit,
    private val onDragStateChanged: (Boolean) -> Unit = {}
) : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {

    private var themePrimary: Int = ContextCompat.getColor(context, R.color.oc_blue)
    private var themeMutedBg: Int = ColorUtils.setAlphaComponent(
        ContextCompat.getColor(context, R.color.oc_text_secondary),
        210
    )
    private var labelColor: Int = Color.WHITE

    private val density: Float = context.resources.displayMetrics.density
    private val triggerDistancePx: Float = 76f * density
    private val maxTranslationPx: Float = 104f * density
    private val cornerRadiusPx: Float = 16f * density
    private val horizontalInsetPx: Float = 10f * density
    private val verticalInsetPx: Float = 6f * density
    private val iconSizePx: Int = (20f * density).toInt()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11.5f * density
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val rectF = RectF()

    private var currentTriggeredForView: RecyclerView.ViewHolder? = null
    private var didTriggerRight: Boolean = false
    private var didTriggerLeft: Boolean = false
    private var isActiveDrag: Boolean = false

    fun updateTheme(resolved: ResolvedTheme) {
        themePrimary = resolved.global.primary
        themeMutedBg = ColorUtils.blendARGB(
            resolved.global.surface,
            resolved.global.secondaryText,
            if (resolved.isDark) 0.35f else 0.55f
        )
        labelColor = if (ColorUtils.calculateLuminance(themePrimary) > 0.62) {
            Color.BLACK
        } else {
            Color.WHITE
        }
        textPaint.color = Color.WHITE
    }

    override fun isLongPressDragEnabled(): Boolean = false

    override fun isItemViewSwipeEnabled(): Boolean = isSwipeEnabled()

    override fun getMovementFlags(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder
    ): Int {
        if (!isSwipeEnabled()) return makeMovementFlags(0, 0)
        return makeMovementFlags(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT)
    }

    override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = 1.5f

    override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean = false

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        // Spring-back actions are fired cleanly on release inside convertToAbsoluteDirection/clearView.
    }

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
        val nowDragging = actionState == ItemTouchHelper.ACTION_STATE_SWIPE
        if (nowDragging != isActiveDrag) {
            isActiveDrag = nowDragging
            onDragStateChanged(nowDragging)
        }
    }

    override fun convertToAbsoluteDirection(flags: Int, layoutDirection: Int): Int {
        if (currentTriggeredForView != null) {
            val vh = currentTriggeredForView
            val pos = vh?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
            val conv = if (pos != RecyclerView.NO_POSITION) getItemAt(pos) else null
            val right = didTriggerRight
            val left = didTriggerLeft
            currentTriggeredForView = null
            didTriggerRight = false
            didTriggerLeft = false
            if (conv != null && vh != null) {
                vh.itemView.post {
                    if (right) onSwipePin(conv) else if (left) onSwipeMute(conv)
                }
            }
            return 0
        }
        return super.convertToAbsoluteDirection(flags, layoutDirection)
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        val pos = viewHolder.bindingAdapterPosition
        val conv = if (pos != RecyclerView.NO_POSITION) getItemAt(pos) else null
        if (conv != null && (didTriggerRight || didTriggerLeft)) {
            val right = didTriggerRight
            currentTriggeredForView = null
            didTriggerRight = false
            didTriggerLeft = false
            viewHolder.itemView.post {
                if (right) onSwipePin(conv) else onSwipeMute(conv)
            }
        }
        viewHolder.itemView.translationX = 0f
        if (isActiveDrag) {
            isActiveDrag = false
            onDragStateChanged(false)
        }
    }

    override fun onChildDraw(
        c: Canvas,
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        dX: Float,
        dY: Float,
        actionState: Int,
        isCurrentlyActive: Boolean
    ) {
        if (actionState != ItemTouchHelper.ACTION_STATE_SWIPE) {
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            return
        }

        val itemView = viewHolder.itemView
        val clampedDx = when {
            dX > 0f -> min(dX, maxTranslationPx)
            dX < 0f -> -min(abs(dX), maxTranslationPx)
            else -> 0f
        }

        val absDx = abs(clampedDx)
        val crossed = absDx >= triggerDistancePx
        if (isCurrentlyActive) {
            if (clampedDx > 0f && crossed && !didTriggerRight) {
                didTriggerRight = true
                didTriggerLeft = false
                currentTriggeredForView = viewHolder
                itemView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } else if (clampedDx < 0f && crossed && !didTriggerLeft) {
                didTriggerLeft = true
                didTriggerRight = false
                currentTriggeredForView = viewHolder
                itemView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } else if (!crossed && currentTriggeredForView === viewHolder) {
                didTriggerRight = false
                didTriggerLeft = false
                currentTriggeredForView = null
            }
        }

        val pos = viewHolder.bindingAdapterPosition
        val conv = if (pos != RecyclerView.NO_POSITION) getItemAt(pos) else null

        if (conv != null && absDx > 4f) {
            val progress = (absDx / triggerDistancePx).coerceIn(0f, 1f)
            val top = itemView.top + verticalInsetPx
            val bottom = itemView.bottom - verticalInsetPx
            val centerY = (top + bottom) / 2f

            if (clampedDx > 0f) {
                // Swipe Right -> Pin / Unpin
                val pinned = isPinned(conv.id)
                val rightEdge = (itemView.left + clampedDx - horizontalInsetPx * 0.5f)
                    .coerceAtLeast(itemView.left + horizontalInsetPx + 1f)
                rectF.set(itemView.left + horizontalInsetPx, top, rightEdge, bottom)
                bgPaint.color = ColorUtils.setAlphaComponent(
                    themePrimary,
                    (175 + 80 * progress).toInt().coerceIn(0, 255)
                )
                c.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, bgPaint)

                val iconCenterX = rectF.centerX()
                val iconRes = R.drawable.ic_pin_24
                val label = context.getString(
                    if (pinned) R.string.home_swipe_unpin else R.string.home_swipe_pin
                )
                if (rectF.width() > 36f * density) {
                    drawActionIconAndLabel(c, iconRes, label, iconCenterX, centerY, labelColor, progress)
                }
            } else {
                // Swipe Left -> Mute / Unmute
                val muted = isMuted(conv.id)
                val leftEdge = (itemView.right + clampedDx + horizontalInsetPx * 0.5f)
                    .coerceAtMost(itemView.right - horizontalInsetPx - 1f)
                rectF.set(leftEdge, top, itemView.right - horizontalInsetPx, bottom)
                bgPaint.color = ColorUtils.setAlphaComponent(
                    themeMutedBg,
                    (185 + 70 * progress).toInt().coerceIn(0, 255)
                )
                c.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, bgPaint)

                val iconCenterX = rectF.centerX()
                val iconRes = if (muted) R.drawable.ic_notifications_24 else R.drawable.ic_notifications_off_24
                val label = context.getString(
                    if (muted) R.string.home_swipe_unmute else R.string.home_swipe_mute
                )
                if (rectF.width() > 36f * density) {
                    drawActionIconAndLabel(c, iconRes, label, iconCenterX, centerY, Color.WHITE, progress)
                }
            }
        }

        itemView.translationX = clampedDx
    }

    private fun drawActionIconAndLabel(
        canvas: Canvas,
        iconRes: Int,
        label: String,
        centerX: Float,
        centerY: Float,
        tintColor: Int,
        progress: Float
    ) {
        val alpha = (progress * 255f).toInt().coerceIn(0, 255)
        val drawable = ContextCompat.getDrawable(context, iconRes)?.mutate()
        if (drawable != null) {
            val half = iconSizePx / 2
            val iconYOffset = (-8f * density).toInt()
            DrawableCompat.setTint(drawable, ColorUtils.setAlphaComponent(tintColor, alpha))
            drawable.setBounds(
                (centerX - half).toInt(),
                (centerY - half + iconYOffset).toInt(),
                (centerX + half).toInt(),
                (centerY + half + iconYOffset).toInt()
            )
            drawable.draw(canvas)
        }
        textPaint.color = ColorUtils.setAlphaComponent(tintColor, alpha)
        canvas.drawText(label, centerX, centerY + 18f * density, textPaint)
    }
}
