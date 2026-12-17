package com.msi.openchat.feature.ai

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemOpenchatAiMessageBinding
import com.msi.openchat.core.motion.AppMotion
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
        val primaryColor: Int,
        val primaryTint: ColorStateList,
        val headerTextColor: Int,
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
        val headerTextColor = ColorUtils.blendARGB(g.secondaryText, g.primaryText, 0.35f)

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
            primaryColor = g.primary,
            primaryTint = ColorStateList.valueOf(g.primary),
            headerTextColor = headerTextColor,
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

    override fun onViewRecycled(holder: ViewHolder) {
        holder.onRecycled()
        super.onViewRecycled(holder)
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

        fun onRecycled() {
            AppMotion.pauseLottie(binding.lottieOpenchatAiMsgIcon)
        }

        fun bind(item: OpenChatAiMessage, resolved: ResolvedTheme) {
            val g = resolved.global
            val bubbles = resolved.bubbles
            val ctx = binding.root.context
            val density = ctx.resources.displayMetrics.density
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
                primaryColor = g.primary,
                primaryTint = ColorStateList.valueOf(g.primary),
                headerTextColor = ColorUtils.blendARGB(g.secondaryText, g.primaryText, 0.35f),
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
                if (binding.layoutOpenchatAiModelContainer.visibility != View.GONE) {
                    binding.layoutOpenchatAiModelContainer.visibility = View.GONE
                }
                AppMotion.pauseLottie(binding.lottieOpenchatAiMsgIcon)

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
                if (binding.layoutOpenchatAiModelContainer.visibility != View.VISIBLE) {
                    binding.layoutOpenchatAiModelContainer.visibility = View.VISIBLE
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
                    binding.imgOpenchatAiBadgeIcon.imageTintList = paints.primaryTint
                    binding.textOpenchatAiModelBadge.setTextColor(paints.headerTextColor)
                    binding.progressOpenchatAiStreaming.indeterminateTintList = paints.primaryTint
                    binding.btnOpenchatAiCopy.imageTintList = paints.copyIconTint
                    binding.textOpenchatAiModelMsg.setTextColor(paints.modelText)
                }

                AppMotion.bindEmptyStateLottie(
                    lottieView = binding.lottieOpenchatAiMsgIcon,
                    fallbackView = binding.imgOpenchatAiBadgeIcon,
                    rawRes = R.raw.lottie_ai_sparkle,
                    visible = true,
                    accentColor = paints.primaryColor,
                    playWhenVisible = true
                )

                val mainModelName = extractMainModelName(item.resolvedAgentLabel, item.modelOption)
                if (binding.textOpenchatAiModelBadge.text?.toString() != mainModelName) {
                    binding.textOpenchatAiModelBadge.text = mainModelName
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

    companion object {
        private val MODEL_WORD_SPLIT_REGEX = Regex("[^A-Za-z0-9]+")

        /**
         * Extracts only the clean main model/brand name (e.g. "Gemini", "DeepSeek", "Meta",
         * "Claude", "GPT", "Qwen", "Mistral", "Grok") with zero version numbers or metadata.
         */
        @JvmStatic
        fun extractMainModelName(
            rawLabel: String?,
            fallbackOption: DeepSeekModelOption = DeepSeekModelOption.CHAT
        ): String {
            val raw = rawLabel?.trim().orEmpty()
            if (raw.isEmpty()) return "Gemini"

            val segments = raw.split('•')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("In-App", ignoreCase = true) && !it.equals("Global", ignoreCase = true) }

            // Prefer the actual model ID segment if present (e.g., "deepseek/deepseek-chat-v3:free")
            val candidate = if (segments.size >= 2) segments[1] else segments.firstOrNull().orEmpty()
            val combinedLower = (candidate + " " + raw).lowercase()

            return when {
                combinedLower.contains("deepseek") -> "DeepSeek"
                combinedLower.contains("gemini") -> "Gemini"
                combinedLower.contains("gemma") -> "Gemma"
                combinedLower.contains("nemotron") -> "Nvidia"
                combinedLower.contains("meta-llama") || combinedLower.contains("meta") || combinedLower.contains("llama") -> "Meta"
                combinedLower.contains("claude") || combinedLower.contains("anthropic") -> "Claude"
                combinedLower.contains("gpt") || combinedLower.contains("chatgpt") -> "GPT"
                combinedLower.contains("openai") -> "OpenAI"
                combinedLower.contains("qwen") -> "Qwen"
                combinedLower.contains("mistral") || combinedLower.contains("mixtral") -> "Mistral"
                combinedLower.contains("grok") || combinedLower.contains("x-ai") || combinedLower.contains("xai") -> "Grok"
                combinedLower.contains("phi") -> "Phi"
                combinedLower.contains("cohere") || combinedLower.contains("command-") -> "Cohere"
                combinedLower.contains("sonar") || combinedLower.contains("perplexity") -> "Perplexity"
                else -> {
                    val cleanSegment = candidate.substringBefore(':').trim()
                    val primaryToken = if (cleanSegment.contains('/')) {
                        cleanSegment.substringAfter('/').ifBlank { cleanSegment.substringBefore('/') }
                    } else {
                        cleanSegment
                    }
                    val word = primaryToken.split(MODEL_WORD_SPLIT_REGEX)
                        .firstOrNull { token -> token.any { it.isLetter() } }
                        .orEmpty()
                    if (word.isNotEmpty() && !word.equals("auto", ignoreCase = true) && !word.equals("openrouter", ignoreCase = true)) {
                        word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                    } else {
                        segments.firstOrNull()
                            ?.takeIf { !it.equals("OpenRouter", ignoreCase = true) && !it.equals("Custom", ignoreCase = true) }
                            ?: "Gemini"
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
