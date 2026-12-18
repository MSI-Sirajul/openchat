package com.msi.openchat.feature.chat.interaction

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.msi.openchat.data.model.Message
import kotlin.math.abs
import kotlin.math.min

/**
 * WhatsApp/Telegram-style horizontal Swipe-to-Reply ItemTouchHelper callback.
 * Supports swiping right on any eligible message with damped travel, circular reply badge,
 * and single haptic tick when crossing the trigger threshold.
 */
class MessageSwipeToReplyController(
    context: Context,
    private val accentColorProvider: () -> Int,
    private val messageAtPosition: (Int) -> Message?,
    private val isSelectionModeActive: () -> Boolean,
    private val onSwipeReply: (Message) -> Unit
) : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.RIGHT) {

    private val density = context.resources.displayMetrics.density
    private val triggerThresholdPx = 64f * density
    private val maxTranslationPx = 92f * density
    private val badgeRadiusPx = 18f * density
    private val iconSizePx = (20f * density).toInt()

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val replyDrawable: Drawable? =
        ContextCompat.getDrawable(context, R.drawable.ic_reply_24)?.mutate()

    private var activeSwipedView: RecyclerView.ViewHolder? = null
    private var triggeredHaptic = false
    private var currentDx = 0f

    override fun getSwipeDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
        if (isSelectionModeActive()) return 0
        val pos = viewHolder.bindingAdapterPosition
        val msg = if (pos != RecyclerView.NO_POSITION) messageAtPosition(pos) else null
        return if (msg != null && MessageInteractionPolicy.canReply(msg)) {
            ItemTouchHelper.RIGHT
        } else {
            0
        }
    }

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean = false

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        // Handled cleanly in convertToAbsoluteDirection so the row springs back without disappearing.
    }

    override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = 1.5f

    override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

    override fun convertToAbsoluteDirection(flags: Int, layoutDirection: Int): Int {
        if (triggeredHaptic) {
            val vh = activeSwipedView
            if (vh != null) {
                val pos = vh.bindingAdapterPosition
                val msg = if (pos != RecyclerView.NO_POSITION) messageAtPosition(pos) else null
                if (msg != null && MessageInteractionPolicy.canReply(msg)) {
                    onSwipeReply(msg)
                }
            }
            triggeredHaptic = false
            activeSwipedView = null
            currentDx = 0f
            return 0
        }
        return super.convertToAbsoluteDirection(flags, layoutDirection)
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

        val clampedDx = min(dX.coerceAtLeast(0f), maxTranslationPx)
        currentDx = clampedDx
        activeSwipedView = viewHolder

        if (isCurrentlyActive && clampedDx >= triggerThresholdPx && !triggeredHaptic) {
            triggeredHaptic = true
            viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (isCurrentlyActive && clampedDx < triggerThresholdPx * 0.85f) {
            triggeredHaptic = false
        }

        val itemView = viewHolder.itemView
        itemView.translationX = clampedDx

        if (clampedDx > 8f * density) {
            val progress = (abs(clampedDx) / triggerThresholdPx).coerceIn(0f, 1f)
            val accent = accentColorProvider()
            val alpha = (progress * 235).toInt().coerceIn(0, 235)
            val scale = 0.65f + (0.35f * progress)

            val centerX = itemView.left + 26f * density
            val centerY = itemView.top + itemView.height / 2f

            badgePaint.color = accent
            badgePaint.alpha = alpha
            c.drawCircle(centerX, centerY, badgeRadiusPx * scale, badgePaint)

            replyDrawable?.let { icon ->
                val half = ((iconSizePx * scale) / 2f).toInt()
                icon.setBounds(
                    (centerX - half).toInt(),
                    (centerY - half).toInt(),
                    (centerX + half).toInt(),
                    (centerY + half).toInt()
                )
                DrawableCompat.setTint(icon, android.graphics.Color.WHITE)
                icon.alpha = (progress * 255).toInt().coerceIn(0, 255)
                icon.draw(c)
            }
        }
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        if (triggeredHaptic) {
            val pos = viewHolder.bindingAdapterPosition
            val msg = if (pos != RecyclerView.NO_POSITION) messageAtPosition(pos) else null
            if (msg != null && MessageInteractionPolicy.canReply(msg)) {
                onSwipeReply(msg)
            }
        }
        triggeredHaptic = false
        activeSwipedView = null
        currentDx = 0f
        viewHolder.itemView.translationX = 0f
    }
}
