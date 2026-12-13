package com.msi.openchat.feature.ai

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemOpenchatAiMessageBinding
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeRuntime

class OpenChatAiMessageAdapter(
    private val onCopyClick: (String) -> Unit
) : ListAdapter<OpenChatAiMessage, OpenChatAiMessageAdapter.ViewHolder>(DiffCallback) {

    private var resolvedTheme: ResolvedTheme? = null

    fun updateTheme(resolved: ResolvedTheme) {
        if (resolvedTheme == resolved) return
        resolvedTheme = resolved
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemOpenchatAiMessageBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding, onCopyClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val theme = resolvedTheme ?: ThemeRuntime.current(holder.itemView.context)
        holder.bind(getItem(position), theme)
    }

    class ViewHolder(
        private val binding: ItemOpenchatAiMessageBinding,
        private val onCopyClick: (String) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: OpenChatAiMessage, resolved: ResolvedTheme) {
            val ctx = binding.root.context
            val density = ctx.resources.displayMetrics.density
            val g = resolved.global
            val bubbles = resolved.bubbles
            val radiusPx = bubbles.cornerRadiusDp.coerceIn(10f, 26f) * density

            if (item.isUser) {
                binding.layoutOpenchatAiUserBubble.visibility = View.VISIBLE
                binding.layoutOpenchatAiModelBubble.visibility = View.GONE

                val userBg = GlassEffectStyler.computeGlassSurfaceColor(
                    baseColor = bubbles.outgoingBg,
                    resolved = resolved,
                    isDialog = false,
                    preserveExact = false
                )
                val userStroke = GlassEffectStyler.computeGlassBorderColor(g.divider, resolved)
                binding.layoutOpenchatAiUserBubble.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadii = floatArrayOf(
                        radiusPx, radiusPx,
                        4f * density, 4f * density,
                        radiusPx, radiusPx,
                        radiusPx, radiusPx
                    )
                    setColor(userBg)
                    if (resolved.glass.enabled) {
                        setStroke((1f * density).toInt().coerceAtLeast(1), userStroke)
                    }
                }
                binding.textOpenchatAiUserMsg.setTextColor(bubbles.outgoingText)
                binding.textOpenchatAiUserMsg.text = item.text
            } else {
                binding.layoutOpenchatAiUserBubble.visibility = View.GONE
                binding.layoutOpenchatAiModelBubble.visibility = View.VISIBLE

                val modelBg = GlassEffectStyler.computeGlassSurfaceColor(
                    baseColor = bubbles.incomingBg,
                    resolved = resolved,
                    isDialog = false,
                    preserveExact = false
                )
                val modelStroke = GlassEffectStyler.computeGlassBorderColor(g.cardStroke, resolved)
                binding.layoutOpenchatAiModelBubble.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadii = floatArrayOf(
                        4f * density, 4f * density,
                        radiusPx, radiusPx,
                        radiusPx, radiusPx,
                        radiusPx, radiusPx
                    )
                    setColor(modelBg)
                    setStroke((1f * density).toInt().coerceAtLeast(1), modelStroke)
                }

                // Active model & agent badge with crisp green dot
                val greenActive = ContextCompat.getColor(
                    ctx,
                    if (resolved.isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green
                )
                val badgeBg = ColorUtils.setAlphaComponent(greenActive, if (resolved.isDark) 36 else 24)
                val badgeStroke = ColorUtils.setAlphaComponent(greenActive, if (resolved.isDark) 130 else 110)
                val badgeTextColor = if (resolved.isDark) {
                    ColorUtils.blendARGB(greenActive, android.graphics.Color.WHITE, 0.25f)
                } else {
                    ColorUtils.blendARGB(greenActive, android.graphics.Color.BLACK, 0.20f)
                }
                binding.layoutOpenchatAiMsgBadge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * density
                    setColor(badgeBg)
                    setStroke((1f * density).toInt().coerceAtLeast(1), badgeStroke)
                }
                binding.viewOpenchatAiMsgActiveDot.backgroundTintList = ColorStateList.valueOf(greenActive)
                binding.imgOpenchatAiBadgeIcon.imageTintList = ColorStateList.valueOf(badgeTextColor)
                binding.textOpenchatAiModelBadge.setTextColor(badgeTextColor)

                val modelTag = item.resolvedAgentLabel?.takeIf { it.isNotBlank() }
                    ?: if (item.modelOption == DeepSeekModelOption.REASONER) {
                        "${ctx.getString(R.string.openchat_ai_title)} • ${ctx.getString(R.string.openchat_ai_model_r1)}"
                    } else {
                        "${ctx.getString(R.string.openchat_ai_title)} • ${ctx.getString(R.string.openchat_ai_model_chat)}"
                    }
                binding.textOpenchatAiModelBadge.text = modelTag

                binding.progressOpenchatAiStreaming.indeterminateTintList = ColorStateList.valueOf(g.primary)
                binding.progressOpenchatAiStreaming.visibility =
                    if (item.isStreaming) View.VISIBLE else View.GONE

                val canCopy = !item.isStreaming && item.text.isNotBlank()
                binding.btnOpenchatAiCopy.visibility = if (canCopy) View.VISIBLE else View.GONE
                binding.btnOpenchatAiCopy.imageTintList = ColorStateList.valueOf(g.secondaryText)
                binding.btnOpenchatAiCopy.setOnClickListener {
                    if (item.text.isNotBlank()) {
                        onCopyClick(item.text)
                    }
                }

                binding.textOpenchatAiModelMsg.setTextColor(bubbles.incomingText)
                val displayText = item.text.ifBlank { ctx.getString(R.string.openchat_ai_thinking) }
                if (item.text.isBlank()) {
                    binding.textOpenchatAiModelMsg.text = displayText
                } else {
                    OpenChatMarkdownRenderer.render(
                        textView = binding.textOpenchatAiModelMsg,
                        markdown = displayText,
                        resolved = resolved,
                        surfaceBg = modelBg,
                        baseTextColor = bubbles.incomingText,
                        enableLinks = !item.isStreaming
                    )
                }
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<OpenChatAiMessage>() {
        override fun areItemsTheSame(oldItem: OpenChatAiMessage, newItem: OpenChatAiMessage): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: OpenChatAiMessage, newItem: OpenChatAiMessage): Boolean =
            oldItem == newItem
    }
}
