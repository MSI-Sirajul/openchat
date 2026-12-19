package com.msi.openchat.feature.ai.media

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import coil.load
import com.example.R
import com.msi.openchat.core.theme.ResolvedTheme

/**
 * Renders rich, theme-aware in-app preview cards below completed AI response bubbles:
 * - YouTube & direct video thumbnail cards (opens sandboxed player dialog)
 * - Inline rounded image preview cards (opens fullscreen Coil viewer)
 * - Inline audio mini-player cards (play/pause, SeekBar, elapsed/total duration)
 * - Clean web link preview cards (safe HTTPS external open)
 */
object AiMediaCardBinder {

    private data class BoundAudioRef(
        val url: String,
        val playButton: ImageButton
    )

    private val AUDIO_REFS_TAG_KEY = R.id.layout_openchat_ai_media_container

    fun bind(
        container: LinearLayout,
        markdown: String,
        theme: ResolvedTheme
    ): String {
        val items = AiMediaExtractor.extract(markdown)
        if (items.isEmpty()) {
            release(container)
            container.visibility = View.GONE
            return ""
        }

        val signature = buildString {
            append(theme.configHash)
            append('|')
            append(theme.aiStudio.hashCode())
            append('|')
            items.forEach {
                append(it::class.simpleName)
                append(':')
                append(it.url)
                append(';')
            }
        }
        val prevSig = container.tag as? String
        if (prevSig == signature && container.childCount > 0) {
            container.visibility = View.VISIBLE
            return signature
        }

        release(container)
        container.removeAllViews()
        container.visibility = View.VISIBLE

        val audioRefs = mutableListOf<BoundAudioRef>()
        val density = container.resources.displayMetrics.density
        val gapPx = (8 * density).toInt()

        items.forEachIndexed { index, item ->
            val card = when (item) {
                is AiMediaExtractor.AiMediaItem.YouTubeVideo -> buildYouTubeCard(container, item, theme)
                is AiMediaExtractor.AiMediaItem.DirectVideo -> buildDirectVideoCard(container, item, theme)
                is AiMediaExtractor.AiMediaItem.DirectImage -> buildImageCard(container, item, theme)
                is AiMediaExtractor.AiMediaItem.DirectAudio -> {
                    val (view, ref) = buildAudioCard(container, item, theme)
                    audioRefs.add(ref)
                    view
                }
                is AiMediaExtractor.AiMediaItem.WebLink -> buildWebLinkCard(container, item, theme)
            }
            card.minimumWidth = (240 * density).toInt()
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) topMargin = gapPx
            }
            container.addView(card, lp)
        }

        container.tag = signature
        container.setTag(AUDIO_REFS_TAG_KEY, audioRefs)
        return signature
    }

    @Suppress("UNCHECKED_CAST")
    fun release(container: LinearLayout) {
        val refs = container.getTag(AUDIO_REFS_TAG_KEY) as? List<BoundAudioRef>
        refs?.forEach { ref ->
            AiMediaAudioController.detachIfBound(ref.url, ref.playButton)
        }
        container.setTag(AUDIO_REFS_TAG_KEY, null)
        container.tag = null
        container.removeAllViews()
    }

    private fun buildCardBackground(theme: ResolvedTheme, density: Float): GradientDrawable {
        val ai = theme.aiStudio
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ai.mediaCornerRadiusDp * density
            setColor(ai.mediaCardBg)
            if (ai.showMediaBorders) {
                setStroke((1f * density).toInt().coerceAtLeast(1), ai.mediaCardStroke)
            }
        }
    }

    private fun buildYouTubeCard(
        parent: ViewGroup,
        item: AiMediaExtractor.AiMediaItem.YouTubeVideo,
        theme: ResolvedTheme
    ): View {
        val ctx = parent.context
        val g = theme.global
        val accent = theme.aiStudio.accent
        val density = ctx.resources.displayMetrics.density
        val radiusPx = theme.aiStudio.mediaCornerRadiusDp * density

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = buildCardBackground(theme, density)
            clipToOutline = true
            isClickable = true
            isFocusable = true
            setOnClickListener { AiMediaPlayerDialog.showYouTube(ctx, item) }

            val thumbFrame = FrameLayout(ctx).apply {
                val thumbHeight = (156 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    thumbHeight
                )
                setBackgroundColor(Color.parseColor("#181A20"))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
                    setColor(Color.parseColor("#181A20"))
                }
                clipToOutline = true
            }

            val thumbImg = ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = item.title
                load(item.thumbnailUrl) {
                    crossfade(true)
                    placeholder(R.drawable.baseline_videocam_24)
                    error(R.drawable.baseline_videocam_24)
                }
            }

            val scrim = View(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.parseColor("#40000000"))
            }

            val playBadgeSize = (50 * density).toInt()
            val playBadge = FrameLayout(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(playBadgeSize, playBadgeSize, Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#D9000000"))
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#99FFFFFF"))
                }
                addView(ImageView(ctx).apply {
                    val iconSz = (26 * density).toInt()
                    layoutParams = FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER)
                    setImageResource(R.drawable.ic_play_24)
                    imageTintList = ColorStateList.valueOf(Color.WHITE)
                    contentDescription = "Play video"
                })
            }

            thumbFrame.addView(thumbImg)
            thumbFrame.addView(scrim)
            thumbFrame.addView(playBadge)
            addView(thumbFrame)

            addView(buildCaptionRow(ctx, item.title.ifBlank { "YouTube Video" }, "YouTube • Tap to watch", R.drawable.baseline_videocam_24, accent, g.primaryText, g.secondaryText))
        }
    }

    private fun buildDirectVideoCard(
        parent: ViewGroup,
        item: AiMediaExtractor.AiMediaItem.DirectVideo,
        theme: ResolvedTheme
    ): View {
        val ctx = parent.context
        val g = theme.global
        val density = ctx.resources.displayMetrics.density
        val pad = (12 * density).toInt()

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = buildCardBackground(theme, density)
            setPadding(pad, pad, pad, pad)
            minimumHeight = (56 * density).toInt()
            isClickable = true
            isFocusable = true
            setOnClickListener { AiMediaPlayerDialog.showDirectVideo(ctx, item) }

            val badgeSz = (42 * density).toInt()
            addView(FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(theme.aiStudio.accent, 32))
                }
                addView(ImageView(ctx).apply {
                    val iconSz = (22 * density).toInt()
                    layoutParams = FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER)
                    setImageResource(R.drawable.ic_play_24)
                    imageTintList = ColorStateList.valueOf(theme.aiStudio.accent)
                    contentDescription = "Play video"
                })
            })

            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (12 * density).toInt()
                }
                addView(TextView(ctx).apply {
                    text = item.title.ifBlank { "Video" }
                    setTextColor(g.primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(ctx).apply {
                    text = "Video • Tap to play inline"
                    setTextColor(g.secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                })
            })
        }
    }

    private fun buildImageCard(
        parent: ViewGroup,
        item: AiMediaExtractor.AiMediaItem.DirectImage,
        theme: ResolvedTheme
    ): View {
        val ctx = parent.context
        val g = theme.global
        val accent = theme.aiStudio.accent
        val density = ctx.resources.displayMetrics.density
        val radiusPx = theme.aiStudio.mediaCornerRadiusDp * density

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = buildCardBackground(theme, density)
            clipToOutline = true
            isClickable = true
            isFocusable = true
            setOnClickListener { AiMediaPlayerDialog.showImage(ctx, item) }

            val imageView = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (172 * density).toInt()
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
                    setColor(ColorUtils.setAlphaComponent(g.surfaceVariant, 180))
                }
                clipToOutline = true
                contentDescription = item.title.ifBlank { "Image preview" }
                load(item.url) {
                    crossfade(true)
                    placeholder(R.drawable.ic_image_24)
                    error(R.drawable.ic_image_24)
                }
            }
            addView(imageView)

            addView(
                buildCaptionRow(
                    ctx,
                    item.title.ifBlank { "Image" },
                    "Image • Tap to expand",
                    R.drawable.ic_image_24,
                    accent,
                    g.primaryText,
                    g.secondaryText
                )
            )
        }
    }

    private fun buildAudioCard(
        parent: ViewGroup,
        item: AiMediaExtractor.AiMediaItem.DirectAudio,
        theme: ResolvedTheme
    ): Pair<View, BoundAudioRef> {
        val ctx = parent.context
        val g = theme.global
        val density = ctx.resources.displayMetrics.density
        val pad = (10 * density).toInt()
        val touchPx = (48 * density).toInt()

        lateinit var playBtn: ImageButton
        val timeText = TextView(ctx).apply {
            text = "Tap play to listen"
            setTextColor(g.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
        }
        val seekBar = SeekBar(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (2 * density).toInt()
            }
            progressTintList = ColorStateList.valueOf(theme.aiStudio.accent)
            thumbTintList = ColorStateList.valueOf(theme.aiStudio.accent)
        }

        playBtn = ImageButton(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(touchPx, touchPx)
            val iconPad = (12 * density).toInt()
            setPadding(iconPad, iconPad, iconPad, iconPad)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(
                if (AiMediaAudioController.isPlaying(item.url)) R.drawable.ic_pause_24
                else R.drawable.ic_play_24
            )
            imageTintList = ColorStateList.valueOf(theme.aiStudio.accent)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(theme.aiStudio.accent, 28))
            }
            contentDescription = "Play or pause audio"
            setOnClickListener {
                AiMediaAudioController.togglePlay(item.url, playBtn, seekBar, timeText)
            }
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = buildCardBackground(theme, density)
            setPadding(pad, pad, pad + (4 * density).toInt(), pad)

            addView(playBtn)

            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (10 * density).toInt()
                }
                addView(TextView(ctx).apply {
                    text = item.title.ifBlank { "Audio Clip" }
                    setTextColor(g.primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(seekBar)
                addView(timeText)
            })
        }

        return card to BoundAudioRef(item.url, playBtn)
    }

    private fun buildWebLinkCard(
        parent: ViewGroup,
        item: AiMediaExtractor.AiMediaItem.WebLink,
        theme: ResolvedTheme
    ): View {
        val ctx = parent.context
        val g = theme.global
        val density = ctx.resources.displayMetrics.density
        val pad = (12 * density).toInt()

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = buildCardBackground(theme, density)
            setPadding(pad, pad, pad, pad)
            minimumHeight = (54 * density).toInt()
            isClickable = true
            isFocusable = true
            setOnClickListener { AiMediaPlayerDialog.openSafeExternalLink(ctx, item.url) }

            val badgeSz = (38 * density).toInt()
            addView(FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(theme.aiStudio.accent, 24))
                }
                addView(ImageView(ctx).apply {
                    val iconSz = (20 * density).toInt()
                    layoutParams = FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER)
                    setImageResource(R.drawable.ic_public_globe_24)
                    imageTintList = ColorStateList.valueOf(theme.aiStudio.accent)
                    contentDescription = "Web link"
                })
            })

            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (10 * density).toInt()
                    marginEnd = (8 * density).toInt()
                }
                addView(TextView(ctx).apply {
                    text = item.title.ifBlank { item.domain }
                    setTextColor(g.primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(ctx).apply {
                    text = item.domain
                    setTextColor(g.secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            })

            addView(ImageView(ctx).apply {
                val iconSz = (18 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(iconSz, iconSz)
                setImageResource(R.drawable.ic_open_in_new_18)
                imageTintList = ColorStateList.valueOf(g.secondaryText)
                contentDescription = "Open link"
            })
        }
    }

    private fun buildCaptionRow(
        ctx: android.content.Context,
        title: String,
        subtitle: String,
        iconRes: Int,
        primaryColor: Int,
        primaryText: Int,
        secondaryText: Int
    ): LinearLayout {
        val density = ctx.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (10 * density).toInt()
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, padH, padV)

            addView(ImageView(ctx).apply {
                val iconSz = (18 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(iconSz, iconSz)
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(primaryColor)
                contentDescription = null
            })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (10 * density).toInt()
                }
                addView(TextView(ctx).apply {
                    text = title
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(ctx).apply {
                    text = subtitle
                    setTextColor(secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                })
            })
        }
    }
}
