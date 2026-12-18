package com.msi.openchat.feature.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Selection
import android.text.Spannable
import android.text.method.ArrowKeyMovementMethod
import android.text.style.ClickableSpan
import android.util.LruCache
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.databinding.ItemOpenchatAiCodeBlockBinding
import com.msi.openchat.core.theme.ResolvedTheme
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tables.TableTheme
import io.noties.markwon.linkify.LinkifyPlugin
import kotlin.math.roundToInt

/**
 * Renders rich Markdown replies & messages (headings, lists, bold/italic, strikethrough, inline &
 * fenced code blocks, blockquotes, links, and tables) using Markwon with dynamic ThemeEngine color
 * and contrast adaptation for both light/dark surfaces and colored outgoing bubbles.
 */
object OpenChatMarkdownRenderer {

    private val instanceCache = LruCache<String, Markwon>(10)
    private val FENCE_START_REGEX = Regex("^\\s{0,3}(`{3,}|~{3,})(.*)$")

    @JvmField
    val BLUE_SELECTION_HIGHLIGHT: Int = Color.argb(115, 33, 150, 243)

    sealed interface MarkdownSegment {
        data class Prose(val markdown: String) : MarkdownSegment
        data class CodeBlock(val language: String, val code: String) : MarkdownSegment
    }

    data class CodeBlockPalette(
        @ColorInt val cardBg: Int,
        @ColorInt val headerBg: Int,
        @ColorInt val strokeColor: Int,
        @ColorInt val codeText: Int,
        @ColorInt val mutedText: Int,
        val strokeWidthPx: Int
    )

    /**
     * Supports BOTH clickable Markdown/autolinked URLs and native drag-selection with handles.
     */
    object SelectableLinkMovementMethod : ArrowKeyMovementMethod() {
        override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val hasActiveDragSelection = Selection.getSelectionStart(buffer) != Selection.getSelectionEnd(buffer)
                if (!hasActiveDragSelection) {
                    var x = event.x.toInt() - widget.totalPaddingLeft + widget.scrollX
                    var y = event.y.toInt() - widget.totalPaddingTop + widget.scrollY
                    val layout = widget.layout
                    if (layout != null && y >= 0 && y <= layout.height) {
                        val line = layout.getLineForVertical(y)
                        if (x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)) {
                            val off = layout.getOffsetForHorizontal(line, x.toFloat())
                            val links = buffer.getSpans(off, off, ClickableSpan::class.java)
                            if (links.isNotEmpty()) {
                                links[0].onClick(widget)
                                return true
                            }
                        }
                    }
                }
            }
            return super.onTouchEvent(widget, buffer, event)
        }
    }

    @JvmStatic
    fun buildCodeBlockPalette(
        context: Context,
        resolved: ResolvedTheme,
        @ColorInt surfaceBg: Int,
        @ColorInt baseTextColor: Int
    ): CodeBlockPalette {
        val g = resolved.global
        val density = context.resources.displayMetrics.density
        val opaqueSurface = ColorUtils.setAlphaComponent(surfaceBg, 255)
        val isDarkBubble = resolved.isDark || ColorUtils.calculateLuminance(opaqueSurface) < 0.36
        val codeBg = if (isDarkBubble) {
            ColorUtils.blendARGB(opaqueSurface, Color.BLACK, 0.36f)
        } else {
            ColorUtils.blendARGB(g.surfaceVariant, g.primary, 0.05f)
        }
        val codeHeaderBg = if (isDarkBubble) {
            ColorUtils.blendARGB(codeBg, Color.WHITE, 0.08f)
        } else {
            ColorUtils.blendARGB(codeBg, Color.BLACK, 0.04f)
        }
        val codeStroke = ColorUtils.setAlphaComponent(
            if (isDarkBubble) Color.WHITE else g.divider,
            if (isDarkBubble) 46 else 185
        )
        val opaqueCodeBg = ColorUtils.setAlphaComponent(codeBg, 255)
        val codeText = if (ColorUtils.calculateContrast(baseTextColor, opaqueCodeBg) >= 4.5) {
            baseTextColor
        } else if (isDarkBubble) {
            Color.WHITE
        } else {
            Color.parseColor("#111B21")
        }
        val codeMuted = ColorUtils.blendARGB(codeText, if (isDarkBubble) Color.WHITE else g.secondaryText, 0.40f)
        return CodeBlockPalette(
            cardBg = codeBg,
            headerBg = codeHeaderBg,
            strokeColor = codeStroke,
            codeText = codeText,
            mutedText = codeMuted,
            strokeWidthPx = (1f * density).roundToInt().coerceAtLeast(1)
        )
    }

    @JvmStatic
    fun containsFencedCodeBlock(markdown: String): Boolean {
        if (markdown.isEmpty()) return false
        return markdown.contains("```") || markdown.contains("~~~")
    }

    @JvmStatic
    fun splitCodeBlockSegments(markdown: String): List<MarkdownSegment> {
        if (markdown.isEmpty()) return emptyList()
        if (!containsFencedCodeBlock(markdown)) {
            return listOf(MarkdownSegment.Prose(markdown))
        }

        val lines = markdown.lines()
        val segments = ArrayList<MarkdownSegment>()
        val proseBuf = StringBuilder()
        var codeBuf: StringBuilder? = null
        var fenceChar = '`'
        var fenceLen = 0
        var codeLang = ""

        fun flushProse() {
            val text = proseBuf.toString().trim('\n', '\r')
            if (text.isNotBlank()) {
                segments.add(MarkdownSegment.Prose(text))
            }
            proseBuf.setLength(0)
        }

        for (line in lines) {
            if (codeBuf == null) {
                val match = FENCE_START_REGEX.matchEntire(line)
                if (match != null) {
                    flushProse()
                    val fence = match.groupValues[1]
                    fenceChar = fence[0]
                    fenceLen = fence.length
                    codeLang = match.groupValues[2].trim()
                    codeBuf = StringBuilder()
                } else {
                    if (proseBuf.isNotEmpty()) proseBuf.append('\n')
                    proseBuf.append(line)
                }
            } else {
                val trimmed = line.trim()
                val isClosingFence = trimmed.length >= fenceLen &&
                    trimmed.all { it == fenceChar }
                if (isClosingFence) {
                    segments.add(MarkdownSegment.CodeBlock(codeLang, codeBuf.toString()))
                    codeBuf = null
                    fenceLen = 0
                    codeLang = ""
                } else {
                    if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                    codeBuf.append(line)
                }
            }
        }

        if (codeBuf != null) {
            segments.add(MarkdownSegment.CodeBlock(codeLang, codeBuf.toString()))
        }
        flushProse()

        return if (segments.isEmpty()) listOf(MarkdownSegment.Prose(markdown)) else segments
    }

    @JvmStatic
    @JvmOverloads
    fun render(
        textView: TextView,
        markdown: String,
        resolved: ResolvedTheme,
        @ColorInt surfaceBg: Int = resolved.bubbles.incomingBg,
        @ColorInt baseTextColor: Int = resolved.bubbles.incomingText,
        enableLinks: Boolean = true
    ) {
        textView.highlightColor = BLUE_SELECTION_HIGHLIGHT
        if (markdown.isEmpty()) {
            textView.text = ""
            return
        }
        val markwon = getOrCreateMarkwon(textView.context.applicationContext, resolved, surfaceBg, baseTextColor)
        markwon.setMarkdown(textView, markdown)
        if (enableLinks) {
            textView.movementMethod = if (textView.isTextSelectable) {
                SelectableLinkMovementMethod
            } else {
                SelectableLinkMovementMethod
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun renderBubbleSegments(
        segmentHost: ViewGroup,
        dynamicStartIndex: Int,
        primaryTextView: TextView,
        markdown: String,
        resolved: ResolvedTheme,
        @ColorInt surfaceBg: Int,
        @ColorInt baseTextColor: Int,
        textSizeSp: Float = 15f,
        maxTextWidthPx: Int = Int.MAX_VALUE,
        lineSpacingExtraPx: Float? = null,
        enableLinks: Boolean = true,
        onCopyCodeClick: ((String) -> Unit)? = null
    ) {
        if (segmentHost.childCount > dynamicStartIndex) {
            segmentHost.removeViews(dynamicStartIndex, segmentHost.childCount - dynamicStartIndex)
        }
        if (!containsFencedCodeBlock(markdown)) {
            primaryTextView.visibility = View.VISIBLE
            render(
                textView = primaryTextView,
                markdown = markdown,
                resolved = resolved,
                surfaceBg = surfaceBg,
                baseTextColor = baseTextColor,
                enableLinks = enableLinks
            )
            return
        }

        val segments = splitCodeBlockSegments(markdown)
        val hasCodeSegment = segments.any { it is MarkdownSegment.CodeBlock }
        if (!hasCodeSegment) {
            primaryTextView.visibility = View.VISIBLE
            render(
                textView = primaryTextView,
                markdown = markdown,
                resolved = resolved,
                surfaceBg = surfaceBg,
                baseTextColor = baseTextColor,
                enableLinks = enableLinks
            )
            return
        }

        primaryTextView.visibility = View.GONE
        val ctx = segmentHost.context
        val inflater = LayoutInflater.from(ctx)
        val density = ctx.resources.displayMetrics.density
        val spacingPx = lineSpacingExtraPx ?: (4f * density)
        val palette = buildCodeBlockPalette(ctx, resolved, surfaceBg, baseTextColor)

        segments.forEachIndexed { index, segment ->
            when (segment) {
                is MarkdownSegment.Prose -> {
                    val tv = TextView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (index > 0) topMargin = (4f * density).roundToInt()
                            bottomMargin = (2f * density).roundToInt()
                        }
                        if (maxTextWidthPx < Int.MAX_VALUE) {
                            maxWidth = maxTextWidthPx
                        }
                        setTextColor(baseTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                        setLineSpacing(spacingPx, 1f)
                        highlightColor = BLUE_SELECTION_HIGHLIGHT
                        setTextIsSelectable(true)
                        linksClickable = true
                    }
                    render(
                        textView = tv,
                        markdown = segment.markdown,
                        resolved = resolved,
                        surfaceBg = surfaceBg,
                        baseTextColor = baseTextColor,
                        enableLinks = enableLinks
                    )
                    segmentHost.addView(tv)
                }

                is MarkdownSegment.CodeBlock -> {
                    val codeBinding = ItemOpenchatAiCodeBlockBinding.inflate(inflater, segmentHost, false)
                    val radiusPx = 12f * density
                    codeBinding.layoutAiCodeBlock.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radiusPx
                        setColor(palette.cardBg)
                        setStroke(palette.strokeWidthPx, palette.strokeColor)
                    }
                    codeBinding.layoutAiCodeBlockHeader.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
                        setColor(palette.headerBg)
                    }
                    codeBinding.dividerAiCodeBlock.setBackgroundColor(palette.strokeColor)
                    codeBinding.textAiCodeLanguage.text = segment.language.ifBlank {
                        ctx.getString(R.string.openchat_ai_code_label)
                    }
                    codeBinding.textAiCodeLanguage.setTextColor(palette.mutedText)
                    codeBinding.iconAiCodeCopy.imageTintList = ColorStateList.valueOf(palette.mutedText)
                    codeBinding.textAiCodeCopy.setTextColor(palette.mutedText)

                    codeBinding.textAiCodeBody.text = segment.code
                    codeBinding.textAiCodeBody.setTextColor(palette.codeText)
                    codeBinding.textAiCodeBody.highlightColor = BLUE_SELECTION_HIGHLIGHT
                    codeBinding.textAiCodeBody.setTextIsSelectable(true)

                    codeBinding.btnAiCodeCopy.setOnClickListener {
                        val codeToCopy = segment.code
                        if (onCopyCodeClick != null) {
                            onCopyCodeClick.invoke(codeToCopy)
                        } else {
                            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cb?.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.openchat_ai_code_label), codeToCopy))
                            Toast.makeText(ctx, ctx.getString(R.string.openchat_ai_code_copied), Toast.LENGTH_SHORT).show()
                        }
                    }
                    segmentHost.addView(codeBinding.root)
                }
            }
        }
    }

    @JvmStatic
    fun getOrCreateMarkwon(
        context: Context,
        resolved: ResolvedTheme,
        @ColorInt surfaceBg: Int = resolved.bubbles.incomingBg,
        @ColorInt baseTextColor: Int = resolved.bubbles.incomingText
    ): Markwon {
        val g = resolved.global
        val opaqueSurface = ColorUtils.setAlphaComponent(surfaceBg, 255)
        val isDarkSurface = ColorUtils.calculateLuminance(opaqueSurface) < 0.36
        val key = "$isDarkSurface:$opaqueSurface:$baseTextColor:${g.primary}:${g.divider}"
        instanceCache.get(key)?.let { return it }

        val density = context.resources.displayMetrics.density
        val linkColor = ensureReadableAccent(g.primary, opaqueSurface, baseTextColor, isDarkSurface)
        val inlineCodeBg = if (isDarkSurface) {
            ColorUtils.blendARGB(opaqueSurface, Color.WHITE, 0.16f)
        } else {
            ColorUtils.blendARGB(opaqueSurface, g.primary, 0.09f)
        }
        val blockCodeBg = if (isDarkSurface) {
            ColorUtils.blendARGB(opaqueSurface, Color.BLACK, 0.32f)
        } else {
            ColorUtils.blendARGB(g.surfaceVariant, g.primary, 0.04f)
        }
        val blockCodeText = if (ColorUtils.calculateContrast(baseTextColor, ColorUtils.setAlphaComponent(blockCodeBg, 255)) >= 4.5) {
            baseTextColor
        } else if (isDarkSurface) {
            Color.WHITE
        } else {
            Color.parseColor("#111B21")
        }
        val tableBorder = ColorUtils.setAlphaComponent(if (isDarkSurface) Color.WHITE else g.divider, if (isDarkSurface) 65 else 185)
        val tableHeaderBg = ColorUtils.setAlphaComponent(linkColor, if (isDarkSurface) 38 else 22)
        val tableOddBg = ColorUtils.setAlphaComponent(if (isDarkSurface) Color.WHITE else g.surfaceVariant, if (isDarkSurface) 18 else 110)

        val tableTheme = TableTheme.Builder()
            .tableBorderColor(tableBorder)
            .tableBorderWidth((1f * density).roundToInt().coerceAtLeast(1))
            .tableCellPadding((8f * density).roundToInt())
            .tableHeaderRowBackgroundColor(tableHeaderBg)
            .tableOddRowBackgroundColor(tableOddBg)
            .tableEvenRowBackgroundColor(Color.TRANSPARENT)
            .build()

        val themePlugin = object : AbstractMarkwonPlugin() {
            override fun configureTheme(builder: MarkwonTheme.Builder) {
                builder
                    .linkColor(linkColor)
                    .isLinkUnderlined(true)
                    .codeTextColor(blockCodeText)
                    .codeBackgroundColor(inlineCodeBg)
                    .codeBlockTextColor(blockCodeText)
                    .codeBlockBackgroundColor(blockCodeBg)
                    .codeBlockMargin((10f * density).roundToInt())
                    .blockQuoteColor(linkColor)
                    .blockQuoteWidth((3f * density).roundToInt().coerceAtLeast(2))
                    .listItemColor(linkColor)
                    .headingBreakHeight((1f * density).roundToInt().coerceAtLeast(1))
                    .headingBreakColor(ColorUtils.setAlphaComponent(if (isDarkSurface) baseTextColor else g.divider, 140))
                    .thematicBreakColor(if (isDarkSurface) ColorUtils.setAlphaComponent(baseTextColor, 110) else g.divider)
                    .thematicBreakHeight((1f * density).roundToInt().coerceAtLeast(1))
                    .bulletWidth((5f * density).roundToInt().coerceAtLeast(3))
            }
        }

        val created = Markwon.builder(context)
            .usePlugin(TablePlugin.create(tableTheme))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .usePlugin(themePlugin)
            .build()

        instanceCache.put(key, created)
        return created
    }

    @ColorInt
    private fun ensureReadableAccent(
        @ColorInt accent: Int,
        @ColorInt background: Int,
        @ColorInt baseTextColor: Int,
        isDarkSurface: Boolean
    ): Int {
        val opaqueBg = ColorUtils.setAlphaComponent(background, 255)
        if (ColorUtils.calculateContrast(accent, opaqueBg) >= 3.2) {
            return accent
        }
        val blended = ColorUtils.blendARGB(accent, if (isDarkSurface) Color.WHITE else Color.BLACK, 0.55f)
        return if (ColorUtils.calculateContrast(blended, opaqueBg) >= 3.2) blended else baseTextColor
    }
}
