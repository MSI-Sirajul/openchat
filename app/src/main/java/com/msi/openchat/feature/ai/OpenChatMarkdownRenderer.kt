package com.msi.openchat.feature.ai

import android.content.Context
import android.graphics.Color
import android.text.method.LinkMovementMethod
import android.util.LruCache
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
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
 * Renders rich AI Markdown replies (headings, lists, bold/italic, strikethrough, inline & fenced
 * code blocks, blockquotes, links, and tables) using Markwon with dynamic ThemeEngine color and
 * contrast adaptation.
 */
object OpenChatMarkdownRenderer {

    private val instanceCache = LruCache<String, Markwon>(6)
    private val FENCE_START_REGEX = Regex("^\\s{0,3}(`{3,}|~{3,})(.*)$")

    @JvmField
    val BLUE_SELECTION_HIGHLIGHT: Int = Color.argb(115, 33, 150, 243)

    sealed interface MarkdownSegment {
        data class Prose(val markdown: String) : MarkdownSegment
        data class CodeBlock(val language: String, val code: String) : MarkdownSegment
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
        if (enableLinks && textView.movementMethod !is LinkMovementMethod) {
            textView.movementMethod = LinkMovementMethod.getInstance()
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
        val key = "${resolved.isDark}:$surfaceBg:$baseTextColor:${g.primary}:${g.divider}"
        instanceCache.get(key)?.let { return it }

        val density = context.resources.displayMetrics.density
        val opaqueSurface = ColorUtils.setAlphaComponent(surfaceBg, 255)
        val linkColor = ensureReadableAccent(g.primary, opaqueSurface, resolved.isDark)
        val inlineCodeBg = if (resolved.isDark) {
            ColorUtils.blendARGB(opaqueSurface, Color.WHITE, 0.12f)
        } else {
            ColorUtils.blendARGB(opaqueSurface, g.primary, 0.09f)
        }
        val blockCodeBg = if (resolved.isDark) {
            ColorUtils.blendARGB(g.surfaceVariant, Color.BLACK, 0.35f)
        } else {
            ColorUtils.blendARGB(g.surfaceVariant, g.primary, 0.04f)
        }
        val blockCodeText = if (ColorUtils.calculateContrast(baseTextColor, ColorUtils.setAlphaComponent(blockCodeBg, 255)) >= 4.5) {
            baseTextColor
        } else if (resolved.isDark) {
            Color.WHITE
        } else {
            Color.parseColor("#111B21")
        }
        val tableBorder = ColorUtils.setAlphaComponent(g.divider, 185)
        val tableHeaderBg = ColorUtils.setAlphaComponent(linkColor, if (resolved.isDark) 34 else 22)
        val tableOddBg = ColorUtils.setAlphaComponent(g.surfaceVariant, if (resolved.isDark) 95 else 110)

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
                    .headingBreakColor(ColorUtils.setAlphaComponent(g.divider, 150))
                    .thematicBreakColor(g.divider)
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
        isDark: Boolean
    ): Int {
        val opaqueBg = ColorUtils.setAlphaComponent(background, 255)
        if (ColorUtils.calculateContrast(accent, opaqueBg) >= 3.2) {
            return accent
        }
        return ColorUtils.blendARGB(accent, if (isDark) Color.WHITE else Color.BLACK, 0.35f)
    }
}
