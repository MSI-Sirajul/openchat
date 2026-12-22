package com.msi.openchat.feature.ai.media

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import coil.load
import com.example.R
import com.google.android.material.button.MaterialButton
import java.util.Locale

/**
 * Sandboxed in-app viewers/players for validated public HTTPS links inside AI chat:
 * - YouTube embed via youtube-nocookie.com inside a locked-down WebView (no JS bridge, no file/content access).
 * - Direct video playback via VideoView + MediaController with clean teardown.
 * - Fullscreen image viewer powered by Coil.
 * - Safe external link opener guarded by [AiMediaExtractor.isSafePublicHttpsUrl].
 */
object AiMediaPlayerDialog {

    private var activeDialog: Dialog? = null

    fun showYouTube(context: Context, item: AiMediaExtractor.AiMediaItem.YouTubeVideo) {
        if (!AiMediaExtractor.isSafePublicHttpsUrl(item.embedUrl)) {
            Toast.makeText(context, "Blocked unsafe video URL", Toast.LENGTH_SHORT).show()
            return
        }
        dismissActive()
        AiMediaAudioController.stopAll()

        val dialog = createDarkOverlayDialog(context)
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E6101318"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }

        val header = buildHeader(context, item.title.ifBlank { "YouTube Video" }) {
            dialog.dismiss()
        }
        root.addView(header)

        val playerContainer = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            val width = context.resources.displayMetrics.widthPixels - pad * 2
            val height = (width * 9f / 16f).toInt().coerceAtLeast((200 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                height
            ).apply {
                topMargin = (12 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.BLACK)
            }
            clipToOutline = true
        }

        val progress = ProgressBar(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        @SuppressLint("SetJavaScriptEnabled")
        val webView = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
            if (com.msi.openchat.core.performance.DevicePerformanceTier.isEmulator()) {
                setLayerType(WebView.LAYER_TYPE_SOFTWARE, null)
            } else {
                setLayerType(WebView.LAYER_TYPE_NONE, null)
            }
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    progress.visibility = View.GONE
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val target = request?.url ?: return true
                    val host = target.host?.lowercase(Locale.US).orEmpty()
                    val scheme = target.scheme?.lowercase(Locale.US).orEmpty()
                    val allowedEmbed = scheme == "https" && (
                        host == "www.youtube-nocookie.com" ||
                            host == "youtube-nocookie.com" ||
                            host == "www.youtube.com" ||
                            host == "m.youtube.com"
                        )
                    if (allowedEmbed && target.path.orEmpty().startsWith("/embed/")) {
                        return false
                    }
                    openSafeExternalLink(context, target.toString())
                    return true
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    try {
                        (view?.parent as? ViewGroup)?.removeView(view)
                        view?.destroy()
                    } catch (_: Throwable) {}
                    try {
                        if (dialog.isShowing) {
                            dialog.dismiss()
                        }
                    } catch (_: Throwable) {}
                    Toast.makeText(
                        context,
                        "Video player restarted. Try opening the video in Browser.",
                        Toast.LENGTH_SHORT
                    ).show()
                    return true
                }
            }
        }

        playerContainer.addView(webView)
        playerContainer.addView(progress)
        root.addView(playerContainer)

        val openExternalBtn = buildExternalButton(context, "Open in Browser") {
            openSafeExternalLink(context, item.url)
        }
        root.addView(openExternalBtn)

        dialog.setContentView(root)
        dialog.setOnDismissListener {
            try {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.removeAllViews()
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            } catch (_: Exception) {}
            if (activeDialog === dialog) activeDialog = null
        }

        webView.loadUrl(item.embedUrl)
        activeDialog = dialog
        dialog.show()
    }

    fun showDirectVideo(context: Context, item: AiMediaExtractor.AiMediaItem.DirectVideo) {
        if (!AiMediaExtractor.isSafePublicHttpsUrl(item.url)) {
            Toast.makeText(context, "Blocked unsafe video URL", Toast.LENGTH_SHORT).show()
            return
        }
        dismissActive()
        AiMediaAudioController.stopAll()

        val dialog = createDarkOverlayDialog(context)
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E6101318"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }

        root.addView(buildHeader(context, item.title.ifBlank { "Video" }) { dialog.dismiss() })

        val frame = FrameLayout(context).apply {
            val width = context.resources.displayMetrics.widthPixels - pad * 2
            val height = (width * 9f / 16f).toInt().coerceAtLeast((200 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                height
            ).apply {
                topMargin = (12 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.BLACK)
            }
            clipToOutline = true
        }

        val progress = ProgressBar(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val errorLabel = TextView(context).apply {
            visibility = View.GONE
            text = "Unable to play this video inline."
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val videoView = VideoView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            val controller = MediaController(context)
            controller.setAnchorView(this)
            setMediaController(controller)
            setOnPreparedListener {
                progress.visibility = View.GONE
                errorLabel.visibility = View.GONE
                start()
            }
            setOnErrorListener { _, _, _ ->
                progress.visibility = View.GONE
                errorLabel.visibility = View.VISIBLE
                true
            }
        }

        frame.addView(videoView)
        frame.addView(progress)
        frame.addView(errorLabel)
        root.addView(frame)

        root.addView(buildExternalButton(context, "Open in Browser") {
            openSafeExternalLink(context, item.url)
        })

        dialog.setContentView(root)
        dialog.setOnDismissListener {
            try {
                videoView.stopPlayback()
            } catch (_: Exception) {}
            if (activeDialog === dialog) activeDialog = null
        }

        videoView.setVideoURI(Uri.parse(item.url))
        activeDialog = dialog
        dialog.show()
    }

    fun showImage(context: Context, item: AiMediaExtractor.AiMediaItem.DirectImage) {
        if (!AiMediaExtractor.isSafePublicHttpsUrl(item.url)) {
            Toast.makeText(context, "Blocked unsafe image URL", Toast.LENGTH_SHORT).show()
            return
        }
        dismissActive()

        val dialog = createDarkOverlayDialog(context)
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EA0C0F14"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(pad, (20 * density).toInt(), pad, pad)
        }

        root.addView(buildHeader(context, item.title.ifBlank { "Image Preview" }) { dialog.dismiss() })

        val imageView = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = (12 * density).toInt()
                bottomMargin = (12 * density).toInt()
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = item.title.ifBlank { "Image preview" }
            setOnClickListener { dialog.dismiss() }
            load(item.url) {
                crossfade(true)
                error(R.drawable.ic_image_24)
            }
        }
        root.addView(imageView)

        val openBtn = buildExternalButton(context, "Open Source") {
            openSafeExternalLink(context, item.url)
        }
        root.addView(openBtn)

        dialog.setContentView(root)
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }

        activeDialog = dialog
        dialog.show()
    }

    @JvmStatic
    fun openSafeExternalLink(context: Context, rawUrl: String?) {
        if (!AiMediaExtractor.isSafePublicHttpsUrl(rawUrl)) {
            Toast.makeText(context, "Unsafe link blocked", Toast.LENGTH_SHORT).show()
            return
        }
        com.msi.openchat.core.web.WebEngineManager.getInstance(context)
            .openUrl(context, rawUrl!!.trim(), null)
    }

    @JvmStatic
    fun dismissActive() {
        try {
            activeDialog?.dismiss()
        } catch (_: Exception) {}
        activeDialog = null
    }

    private fun createDarkOverlayDialog(context: Context): Dialog {
        return Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            setCancelable(true)
            setCanceledOnTouchOutside(true)
        }
    }

    private fun buildHeader(context: Context, title: String, onClose: () -> Unit): LinearLayout {
        val density = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(TextView(context).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 15f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (12 * density).toInt()
                }
            })
            val touchPx = (48 * density).toInt()
            val padPx = (12 * density).toInt()
            addView(ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(touchPx, touchPx)
                setPadding(padPx, padPx, padPx, padPx)
                setImageResource(R.drawable.ic_close_24)
                setColorFilter(Color.WHITE)
                background = null
                contentDescription = "Close"
                setOnClickListener { onClose() }
            })
        }
    }

    private fun buildExternalButton(
        context: Context,
        label: String,
        onClick: () -> Unit
    ): MaterialButton {
        val density = context.resources.displayMetrics.density
        return MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label
            setTextColor(Color.WHITE)
            setIconResource(R.drawable.ic_open_in_new_18)
            iconTint = android.content.res.ColorStateList.valueOf(Color.WHITE)
            strokeColor = android.content.res.ColorStateList.valueOf(Color.parseColor("#66FFFFFF"))
            isAllCaps = false
            minHeight = (48 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = (14 * density).toInt()
            }
            setOnClickListener { onClick() }
        }
    }
}
