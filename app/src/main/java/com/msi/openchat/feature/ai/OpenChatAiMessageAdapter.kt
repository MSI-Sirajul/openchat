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
    private var paintCache: ThemePaintCache? = null

    internal data class ThemePaintCache(
        val themeKey: Int,
        val resolved: ResolvedTheme,
        val radiusPx: Float,
        val strokeWidthPx: Int,
        val userBg: Int,
        val userStroke: Int,
        val userText: Int,
        val modelBg: Int,
        val modelStroke: Int,
        val modelText: Int,
        val glassEnabled: Boolean,
        val greenActiveTint: ColorStateList,
        val badgeBg: Int,
        val badgeStroke: Int,
        val badgeTextColor: Int,
        val badgeTextTint: ColorStateList,
        val primaryTint: ColorStateList,
        val copyIconTint: ColorStateList
    )

    private fun obtainPaintCache(context: android.content.Context, theme: ResolvedTheme): ThemePaintCache {
        val key = computeThemeKey(theme)
        val existing = paintCache
        if (existing != null && existing.themeKey == key && existing.resolved == theme) {
            return existing
        }
        val density = context.resources.displayMetrics.density
        val g = theme.global
        val bubbles = theme.bubbles
        val radiusPx = bubbles.cornerRadiusDp.coerceIn(10f, 26f) * density
        val strokeWidthPx = (1f * density).toInt().coerceAtLeast(1)

        val userBg = GlassEffectStyler.computeGlassSurfaceColor(
            baseColor = bubbles.outgoingBg,
            resolved = theme,
            isDialog = false,
            preserveExact = false
        )
        val userStroke = GlassEffectStyler.computeGlassBorderColor(g.divider, theme)

        val modelBg = GlassEffectStyler.computeGlassSurfaceColor(
            baseColor = bubbles.incomingBg,
            resolved = theme,
            isDialog = false,
            preserveExact = false
        )
        val modelStroke = GlassEffectStyler.computeGlassBorderColor(g.cardStroke, theme)

        val greenActive = ContextCompat.getColor(
            context,
            if (theme.isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green
        )
        val badgeBg = ColorUtils.setAlphaComponent(greenActive, if (theme.isDark) 36 else 24)
        val badgeStroke = ColorUtils.setAlphaComponent(greenActive, if (theme.isDark) 130 else 110)
        val badgeTextColor = if (theme.isDark) {
            ColorUtils.blendARGB(greenActive, android.graphics.Color.WHITE, 0.25f)
        } else {
            ColorUtils.blendARGB(greenActive, android.graphics.Color.BLACK, 0.20f)
        }

        return ThemePaintCache(
            themeKey = key,
            resolved = theme,
            radiusPx = radiusPx,
            strokeWidthPx = strokeWidthPx,
            userBg = userBg,
            userStroke = userStroke,
            userText = bubbles.outgoingText,
            modelBg = modelBg,
            modelStroke = modelStroke,
            modelText = bubbles.incomingText,
            glassEnabled = theme.glass.enabled,
            greenActiveTint = ColorStateList.valueOf(greenActive),
            badgeBg = badgeBg,
            badgeStroke = badgeStroke,
            badgeTextColor = badgeTextColor,
            badgeTextTint = ColorStateList.valueOf(badgeTextColor),
            primaryTint = ColorStateList.valueOf(g.primary),
            copyIconTint = ColorStateList.valueOf(g.secondaryText)
        ).also { paintCache = it }
    }

    private fun computeThemeKey(resolved: ResolvedTheme): Int {
        var h = resolved.configHash
        h = 31 * h + if (resolved.isDark) 1 else 0
        h = 31 * h + if (resolved.isAmoled) 1 else 0
        h = 31 * h + resolved.bubbles.hashCode()
        h = 31 * h + resolved.glass.hashCode()
        return h
    }

    fun updateTheme(resolved: ResolvedTheme) {
        if (resolvedTheme == resolved) return
        resolvedTheme = resolved
        paintCache = null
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
        val paints = obtainPaintCache(holder.itemView.context, theme)
        holder.bind(getItem(position), paints)
    }

    class ViewHolder(
        private val binding: ItemOpenchatAiMessageBinding,
        private val onCopyClick: (String) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var lastAppliedThemeKey: Int = Int.MIN_VALUE
        private var lastAppliedRole: Boolean? = null
        private var currentCopyText: String = ""
        private var lastRenderedMarkdown: String? = null
        private var lastRenderedThemeKey: Int = Int.MIN_VALUE
        private var lastRenderedLinks: Boolean? = null

        init {
            binding.btnOpenchatAiCopy.setOnClickListener {
                if (currentCopyText.isNotBlank()) {
                    onCopyClick(currentCopyText)
                }
            }
        }

        fun bind(item: OpenChatAiMessage, resolved: ResolvedTheme) {
            val g = resolved.global
            val bubbles = resolved.bubbles
            val ctx = binding.root.context
            val density = ctx.resources.displayMetrics.density
            val greenActive = ContextCompat.getColor(
                ctx,
                if (resolved.isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green
            )
            val badgeTextColor = if (resolved.isDark) {
                ColorUtils.blendARGB(greenActive, android.graphics.Color.WHITE, 0.25f)
            } else {
                ColorUtils.blendARGB(greenActive, android.graphics.Color.BLACK, 0.20f)
            }
            val modelBg = GlassEffectStyler.computeGlassSurfaceColor(bubbles.incomingBg, resolved)
            val paints = ThemePaintCache(
                themeKey = resolved.configHash,
                resolved = resolved,
                radiusPx = bubbles.cornerRadiusDp.coerceIn(10f, 26f) * density,
                strokeWidthPx = (1f * density).toInt().coerceAtLeast(1),
                userBg = GlassEffectStyler.computeGlassSurfaceColor(bubbles.outgoingBg, resolved),
                userStroke = GlassEffectStyler.computeGlassBorderColor(g.divider, resolved),
                userText = bubbles.outgoingText,
                modelBg = modelBg,
                modelStroke = GlassEffectStyler.computeGlassBorderColor(g.cardStroke, resolved),
                modelText = bubbles.incomingText,
                glassEnabled = resolved.glass.enabled,
                greenActiveTint = ColorStateList.valueOf(greenActive),
                badgeBg = ColorUtils.setAlphaComponent(greenActive, if (resolved.isDark) 36 else 24),
                badgeStroke = ColorUtils.setAlphaComponent(greenActive, if (resolved.isDark) 130 else 110),
                badgeTextColor = badgeTextColor,
                badgeTextTint = ColorStateList.valueOf(badgeTextColor),
                primaryTint = ColorStateList.valueOf(g.primary),
                copyIconTint = ColorStateList.valueOf(g.secondaryText)
            )
            bind(item, paints)
        }

        internal fun bind(item: OpenChatAiMessage, paints: ThemePaintCache) {
            val ctx = binding.root.context
            val density = ctx.resources.displayMetrics.density
            val themeOrRoleChanged = lastAppliedThemeKey != paints.themeKey || lastAppliedRole != item.isUser

            if (item.isUser) {
                if (binding.layoutOpenchatAiUserBubble.visibility != View.VISIBLE) {
                    binding.layoutOpenchatAiUserBubble.visibility = View.VISIBLE
                }
                if (binding.layoutOpenchatAiModelBubble.visibility != View.GONE) {
                    binding.layoutOpenchatAiModelBubble.visibility = View.GONE
                }

                if (themeOrRoleChanged) {
                    lastAppliedThemeKey = paints.themeKey
                    lastAppliedRole = true
                    val tailPx = 4f * density
                    val r = paints.radiusPx
                    binding.layoutOpenchatAiUserBubble.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadii = floatArrayOf(r, r, tailPx, tailPx, r, r, r, r)
                        setColor(paints.userBg)
                        if (paints.glassEnabled) {
                            setStroke(paints.strokeWidthPx, paints.userStroke)
                        }
                    }
                    binding.textOpenchatAiUserMsg.setTextColor(paints.userText)
                }
                currentCopyText = ""
                lastRenderedMarkdown = null
                binding.textOpenchatAiUserMsg.text = item.text
            } else {
                if (binding.layoutOpenchatAiUserBubble.visibility != View.GONE) {
                    binding.layoutOpenchatAiUserBubble.visibility = View.GONE
                }
                if (binding.layoutOpenchatAiModelBubble.visibility != View.VISIBLE) {
                    binding.layoutOpenchatAiModelBubble.visibility = View.VISIBLE
                }

                if (themeOrRoleChanged) {
                    lastAppliedThemeKey = paints.themeKey
                    lastAppliedRole = false
                    val tailPx = 4f * density
                    val r = paints.radiusPx
                    binding.layoutOpenchatAiModelBubble.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadii = floatArrayOf(tailPx, tailPx, r, r, r, r, r, r)
                        setColor(paints.modelBg)
                        setStroke(paints.strokeWidthPx, paints.modelStroke)
                    }
                    binding.layoutOpenchatAiMsgBadge.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 999f * density
                        setColor(paints.badgeBg)
                        setStroke(paints.strokeWidthPx, paints.badgeStroke)
                    }
                    binding.viewOpenchatAiMsgActiveDot.backgroundTintList = paints.greenActiveTint
                    binding.imgOpenchatAiBadgeIcon.imageTintList = paints.badgeTextTint
                    binding.textOpenchatAiModelBadge.setTextColor(paints.badgeTextColor)
                    binding.progressOpenchatAiStreaming.indeterminateTintList = paints.primaryTint
                    binding.btnOpenchatAiCopy.imageTintList = paints.copyIconTint
                    binding.textOpenchatAiModelMsg.setTextColor(paints.modelText)
                }

                val modelTag = item.resolvedAgentLabel?.takeIf { it.isNotBlank() }
                    ?: if (item.modelOption == DeepSeekModelOption.REASONER) {
                        "${ctx.getString(R.string.openchat_ai_title)} • ${ctx.getString(R.string.openchat_ai_model_r1)}"
                    } else {
                        "${ctx.getString(R.string.openchat_ai_title)} • ${ctx.getString(R.string.openchat_ai_model_chat)}"
                    }
                if (binding.textOpenchatAiModelBadge.text?.toString() != modelTag) {
                    binding.textOpenchatAiModelBadge.text = modelTag
                }

                val streamingVis = if (item.isStreaming) View.VISIBLE else View.GONE
                if (binding.progressOpenchatAiStreaming.visibility != streamingVis) {
                    binding.progressOpenchatAiStreaming.visibility = streamingVis
                }

                val canCopy = !item.isStreaming && item.text.isNotBlank()
                currentCopyText = if (canCopy) item.text else ""
                val copyVis = if (canCopy) View.VISIBLE else View.GONE
                if (binding.btnOpenchatAiCopy.visibility != copyVis) {
                    binding.btnOpenchatAiCopy.visibility = copyVis
                }

                if (item.text.isBlank()) {
                    lastRenderedMarkdown = null
                    lastRenderedThemeKey = Int.MIN_VALUE
                    lastRenderedLinks = null
                    binding.textOpenchatAiModelMsg.text = ctx.getString(R.string.openchat_ai_thinking)
                } else {
                    val enableLinks = !item.isStreaming
                    if (lastRenderedMarkdown != item.text ||
                        lastRenderedThemeKey != paints.themeKey ||
                        lastRenderedLinks != enableLinks
                    ) {
                        lastRenderedMarkdown = item.text
                        lastRenderedThemeKey = paints.themeKey
                        lastRenderedLinks = enableLinks
                        OpenChatMarkdownRenderer.render(
                            textView = binding.textOpenchatAiModelMsg,
                            markdown = item.text,
                            resolved = paints.resolved,
                            surfaceBg = paints.modelBg,
                            baseTextColor = paints.modelText,
                            enableLinks = enableLinks
                        )
                    }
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
