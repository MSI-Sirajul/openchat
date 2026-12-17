package com.msi.openchat.feature.ai

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemOpenchatAiCodeBlockBinding
import com.example.databinding.ItemOpenchatAiMessageBinding
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeRuntime
import kotlin.math.roundToInt

class OpenChatAiMessageAdapter private constructor(
    private val onCopyClick: (String) -> Unit,
    private val onRegenerateClick: ((OpenChatAiMessage) -> Unit)?,
    private val onShareClick: ((OpenChatAiMessage) -> Unit)?,
    private val onCopyCodeClick: ((String) -> Unit)?,
    @Suppress("UNUSED_PARAMETER") marker: Unit
) : ListAdapter<OpenChatAiMessage, OpenChatAiMessageAdapter.ViewHolder>(DiffCallback) {

    constructor(onCopyClick: (String) -> Unit) : this(onCopyClick, null, null, null, Unit)

    constructor(
        onCopyClick: (String) -> Unit,
        onRegenerateClick: (OpenChatAiMessage) -> Unit,
        onShareClick: (OpenChatAiMessage) -> Unit,
        onCopyCodeClick: (String) -> Unit
    ) : this(onCopyClick, onRegenerateClick, onShareClick, onCopyCodeClick, Unit)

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
        val copyIconTint: ColorStateList,
        val codeBg: Int,
        val codeHeaderBg: Int,
        val codeStroke: Int,
        val codeText: Int,
        val codeMutedText: Int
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

        val codeBg = if (theme.isDark) {
            ColorUtils.blendARGB(g.surfaceVariant, Color.BLACK, 0.42f)
        } else {
            ColorUtils.blendARGB(g.surfaceVariant, g.primary, 0.05f)
        }
        val codeHeaderBg = if (theme.isDark) {
            ColorUtils.blendARGB(codeBg, Color.WHITE, 0.06f)
        } else {
            ColorUtils.blendARGB(codeBg, Color.BLACK, 0.04f)
        }
        val codeStroke = ColorUtils.setAlphaComponent(g.divider, if (theme.isDark) 170 else 190)
        val codeText = if (ColorUtils.calculateContrast(bubbles.incomingText, ColorUtils.setAlphaComponent(codeBg, 255)) >= 4.5) {
            bubbles.incomingText
        } else if (theme.isDark) {
            Color.WHITE
        } else {
            Color.parseColor("#111B21")
        }
        val codeMutedText = ColorUtils.blendARGB(g.secondaryText, codeText, 0.25f)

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
            copyIconTint = ColorStateList.valueOf(g.secondaryText),
            codeBg = codeBg,
            codeHeaderBg = codeHeaderBg,
            codeStroke = codeStroke,
            codeText = codeText,
            codeMutedText = codeMutedText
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
        return ViewHolder(
            binding = binding,
            onCopyClick = onCopyClick,
            onRegenerateClick = onRegenerateClick,
            onShareClick = onShareClick,
            onCopyCodeClick = onCopyCodeClick
        )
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
        private val onCopyClick: (String) -> Unit,
        private val onRegenerateClick: ((OpenChatAiMessage) -> Unit)? = null,
        private val onShareClick: ((OpenChatAiMessage) -> Unit)? = null,
        private val onCopyCodeClick: ((String) -> Unit)? = null
    ) : RecyclerView.ViewHolder(binding.root) {

        private var lastAppliedThemeKey: Int = Int.MIN_VALUE
        private var lastAppliedRole: Boolean? = null
        private var currentMessage: OpenChatAiMessage? = null
        private var lastRenderedMarkdown: String? = null
        private var lastRenderedThemeKey: Int = Int.MIN_VALUE
        private var lastRenderedLinks: Boolean? = null

        init {
            binding.btnOpenchatAiCopy.setOnClickListener {
                val md = currentMessage?.text.orEmpty()
                if (md.isNotBlank()) {
                    onCopyClick(md)
                }
            }
            binding.btnOpenchatAiRegenerate.setOnClickListener {
                currentMessage?.let { msg ->
                    onRegenerateClick?.invoke(msg)
                }
            }
            binding.btnOpenchatAiShare.setOnClickListener {
                currentMessage?.let { msg ->
                    if (msg.text.isNotBlank()) {
                        onShareClick?.invoke(msg)
                    }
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
            val codeBg = if (resolved.isDark) {
                ColorUtils.blendARGB(g.surfaceVariant, Color.BLACK, 0.42f)
            } else {
                ColorUtils.blendARGB(g.surfaceVariant, g.primary, 0.05f)
            }
            val codeHeaderBg = if (resolved.isDark) {
                ColorUtils.blendARGB(codeBg, Color.WHITE, 0.06f)
            } else {
                ColorUtils.blendARGB(codeBg, Color.BLACK, 0.04f)
            }
            val codeText = if (ColorUtils.calculateContrast(bubbles.incomingText, ColorUtils.setAlphaComponent(codeBg, 255)) >= 4.5) {
                bubbles.incomingText
            } else if (resolved.isDark) {
                Color.WHITE
            } else {
                Color.parseColor("#111B21")
            }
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
                copyIconTint = ColorStateList.valueOf(g.secondaryText),
                codeBg = codeBg,
                codeHeaderBg = codeHeaderBg,
                codeStroke = ColorUtils.setAlphaComponent(g.divider, if (resolved.isDark) 170 else 190),
                codeText = codeText,
                codeMutedText = ColorUtils.blendARGB(g.secondaryText, codeText, 0.25f)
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
                    binding.textOpenchatAiUserMsg.highlightColor = OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT
                }
                currentMessage = item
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
                    binding.btnOpenchatAiRegenerate.imageTintList = paints.copyIconTint
                    binding.btnOpenchatAiShare.imageTintList = paints.copyIconTint
                    binding.textOpenchatAiModelMsg.setTextColor(paints.modelText)
                    binding.textOpenchatAiModelMsg.highlightColor = OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT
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

                val hasCompletedContent = !item.isStreaming && item.text.isNotBlank()
                currentMessage = item
                val actionsVis = if (hasCompletedContent) View.VISIBLE else View.GONE
                if (binding.layoutOpenchatAiMsgActions.visibility != actionsVis) {
                    binding.layoutOpenchatAiMsgActions.visibility = actionsVis
                }

                if (item.text.isBlank()) {
                    lastRenderedMarkdown = null
                    lastRenderedThemeKey = Int.MIN_VALUE
                    lastRenderedLinks = null
                    clearDynamicSegmentViews()
                    binding.textOpenchatAiModelMsg.visibility = View.VISIBLE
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
                        renderBubbleContent(item.text, paints, enableLinks)
                    }
                }
            }
        }

        private fun clearDynamicSegmentViews() {
            val bubble = binding.layoutOpenchatAiModelBubble
            if (bubble.childCount > 1) {
                bubble.removeViews(1, bubble.childCount - 1)
            }
        }

        private fun renderBubbleContent(
            markdown: String,
            paints: ThemePaintCache,
            enableLinks: Boolean
        ) {
            val bubble = binding.layoutOpenchatAiModelBubble
            if (!OpenChatMarkdownRenderer.containsFencedCodeBlock(markdown)) {
                clearDynamicSegmentViews()
                binding.textOpenchatAiModelMsg.visibility = View.VISIBLE
                OpenChatMarkdownRenderer.render(
                    textView = binding.textOpenchatAiModelMsg,
                    markdown = markdown,
                    resolved = paints.resolved,
                    surfaceBg = paints.modelBg,
                    baseTextColor = paints.modelText,
                    enableLinks = enableLinks
                )
                return
            }

            val segments = OpenChatMarkdownRenderer.splitCodeBlockSegments(markdown)
            val hasCodeSegment = segments.any { it is OpenChatMarkdownRenderer.MarkdownSegment.CodeBlock }
            if (!hasCodeSegment) {
                clearDynamicSegmentViews()
                binding.textOpenchatAiModelMsg.visibility = View.VISIBLE
                OpenChatMarkdownRenderer.render(
                    textView = binding.textOpenchatAiModelMsg,
                    markdown = markdown,
                    resolved = paints.resolved,
                    surfaceBg = paints.modelBg,
                    baseTextColor = paints.modelText,
                    enableLinks = enableLinks
                )
                return
            }

            clearDynamicSegmentViews()
            binding.textOpenchatAiModelMsg.visibility = View.GONE

            val ctx = bubble.context
            val inflater = LayoutInflater.from(ctx)
            val density = ctx.resources.displayMetrics.density
            val lineSpacingPx = 4f * density

            segments.forEachIndexed { index, segment ->
                when (segment) {
                    is OpenChatMarkdownRenderer.MarkdownSegment.Prose -> {
                        val tv = TextView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                if (index > 0) topMargin = (4f * density).roundToInt()
                                bottomMargin = (2f * density).roundToInt()
                            }
                            setTextColor(paints.modelText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                            setLineSpacing(lineSpacingPx, 1f)
                            highlightColor = OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT
                            setTextIsSelectable(true)
                            linksClickable = true
                        }
                        OpenChatMarkdownRenderer.render(
                            textView = tv,
                            markdown = segment.markdown,
                            resolved = paints.resolved,
                            surfaceBg = paints.modelBg,
                            baseTextColor = paints.modelText,
                            enableLinks = enableLinks
                        )
                        bubble.addView(tv)
                    }

                    is OpenChatMarkdownRenderer.MarkdownSegment.CodeBlock -> {
                        val codeBinding = ItemOpenchatAiCodeBlockBinding.inflate(inflater, bubble, false)
                        val radiusPx = 12f * density
                        codeBinding.layoutAiCodeBlock.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = radiusPx
                            setColor(paints.codeBg)
                            setStroke(paints.strokeWidthPx, paints.codeStroke)
                        }
                        codeBinding.layoutAiCodeBlockHeader.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
                            setColor(paints.codeHeaderBg)
                        }
                        codeBinding.dividerAiCodeBlock.setBackgroundColor(paints.codeStroke)
                        codeBinding.textAiCodeLanguage.text = segment.language.ifBlank {
                            ctx.getString(R.string.openchat_ai_code_label)
                        }
                        codeBinding.textAiCodeLanguage.setTextColor(paints.codeMutedText)
                        codeBinding.iconAiCodeCopy.imageTintList = ColorStateList.valueOf(paints.codeMutedText)
                        codeBinding.textAiCodeCopy.setTextColor(paints.codeMutedText)

                        codeBinding.textAiCodeBody.text = segment.code
                        codeBinding.textAiCodeBody.setTextColor(paints.codeText)
                        codeBinding.textAiCodeBody.highlightColor = OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT
                        codeBinding.textAiCodeBody.setTextIsSelectable(true)

                        codeBinding.btnAiCodeCopy.setOnClickListener {
                            val codeToCopy = segment.code
                            (onCopyCodeClick ?: onCopyClick).invoke(codeToCopy)
                        }
                        bubble.addView(codeBinding.root)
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
