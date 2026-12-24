package com.msi.openchat.feature.chat.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.widget.MediaController
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.example.R
import com.example.databinding.ActivitySharedMediaGalleryBinding
import com.google.android.material.tabs.TabLayout
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.media.MediaDownloadManager
import com.msi.openchat.core.media.PersistableUriManager
import com.msi.openchat.core.privacy.ScreenSecurityManager
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemedActivity
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.web.WebEngineManager
import com.msi.openchat.core.web.WebSecurityManager
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine
import com.msi.openchat.feature.chat.interaction.MessageLocalStateStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Full-screen edge-to-edge Shared Media, Links, and Files gallery for a conversation.
 *
 * Reads strictly from the active conversation's local store (updating live as new messages sync),
 * respects deleted-for-everyone and locally hidden message IDs, and matches all OpenChat themes.
 */
class SharedMediaGalleryActivity : ThemedActivity() {

    private lateinit var binding: ActivitySharedMediaGalleryBinding
    private lateinit var conversationId: String
    private var contactName: String = ""
    private var activeTab: Int = TAB_MEDIA

    private var galleryContent = SharedGalleryContent(emptyList(), emptyList(), emptyList())
    private var currentTheme: ResolvedTheme? = null
    private var activePreviewMessage: Message? = null
    private var activePreviewFile: File? = null
    private var activePreviewUri: Uri? = null
    private var activePreviewJob: Job? = null

    private val mediaAdapter = GalleryMediaAdapter { msg -> showMediaPreview(msg) }
    private val linkAdapter = GalleryLinkAdapter(
        onOpenLink = { item -> openSafeLink(item.url) },
        onCopyLink = { item -> copyLinkToClipboard(item.url) },
        onRequestPreview = { url, cb ->
            lifecycleScope.launch {
                val data = MessageLinkPreviewEngine.fetchPreview(url, applicationContext)
                cb(data)
            }
        }
    )
    private val fileAdapter = GalleryFileAdapter(
        onOpenFile = { msg -> openFileAttachment(msg) },
        onShareFile = { msg -> shareMediaOrFile(msg) }
    )

    private val previewBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeMediaPreview()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER)

        binding = ActivitySharedMediaGalleryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        conversationId = intent?.getStringExtra(EXTRA_CONVERSATION_ID)?.trim().orEmpty()
        contactName = intent?.getStringExtra(EXTRA_CONTACT_NAME)?.trim().orEmpty()
        activeTab = intent?.getIntExtra(EXTRA_INITIAL_TAB, TAB_MEDIA)?.coerceIn(TAB_MEDIA, TAB_FILES) ?: TAB_MEDIA

        if (conversationId.isBlank()) {
            finish()
            return
        }

        onBackPressedDispatcher.addCallback(this, previewBackCallback)
        setupWindowInsets()
        setupToolbarAndTabs()
        setupPreviewOverlay()
        observeThemeAndMessages()
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.galleryRoot) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.layoutGalleryHeader.setPadding(sysBars.left, sysBars.top, sysBars.right, 0)
            binding.recyclerGallery.setPadding(sysBars.left, 8, sysBars.right, sysBars.bottom + 24)
            binding.layoutGalleryPreviewTopBar.setPadding(
                sysBars.left + 8,
                sysBars.top + 8,
                sysBars.right + 8,
                8
            )
            insets
        }
    }

    private fun setupToolbarAndTabs() {
        binding.toolbarGallery.title = contactName.ifBlank { getString(R.string.gallery_title_default) }
        binding.toolbarGallery.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        binding.tabsGallery.getTabAt(activeTab)?.select()
        binding.tabsGallery.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val pos = tab?.position ?: TAB_MEDIA
                if (activeTab != pos) {
                    activeTab = pos
                    renderActiveTab()
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) = Unit
            override fun onTabReselected(tab: TabLayout.Tab?) = Unit
        })
    }

    private fun setupPreviewOverlay() {
        binding.btnGalleryPreviewClose.setOnClickListener { closeMediaPreview() }
        binding.btnGalleryPreviewShare.setOnClickListener {
            activePreviewMessage?.let { shareMediaOrFile(it, activePreviewFile, activePreviewUri) }
        }
        binding.layoutGalleryPreview.setOnClickListener {
            val bar = binding.layoutGalleryPreviewTopBar
            bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }

    private fun observeThemeAndMessages() {
        val currentUserId = ServiceLocator.sessionManager.getUserId().orEmpty()
        val localStateStore = MessageLocalStateStore(applicationContext, currentUserId)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        applyTheme(resolved)
                    }
                }
                launch {
                    binding.progressGalleryLoading.visibility = View.VISIBLE
                    ServiceLocator.chatRepository.observeLocalMessages(conversationId).collect { messages ->
                        binding.progressGalleryLoading.visibility = View.GONE
                        val hiddenIds = localStateStore.getHiddenMessageIds(conversationId)
                        galleryContent = SharedMediaExtractor.extract(messages, hiddenIds)
                        updateTabCountsAndSubtitle()
                        renderActiveTab()
                    }
                }
            }
        }
    }

    override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        if (::binding.isInitialized) {
            applyTheme(resolvedTheme)
        }
    }

    private fun applyTheme(resolved: ResolvedTheme) {
        currentTheme = resolved
        val g = resolved.global
        val wallpaperCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wallpaperCfg.isCustom && wallpaperCfg.applyToHome

        binding.galleryRoot.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)
        AppBackgroundManager.applyBackground(
            imageView = binding.imgGalleryBackground,
            scrimView = binding.viewGalleryBackgroundScrim,
            config = wallpaperCfg,
            isDark = resolved.isDark,
            forHome = true,
            blurRadiusDp = resolved.glass.wallpaperBlurDp
        )

        val headerBg = if (hasWallpaper) {
            ColorUtils.setAlphaComponent(g.surface, if (resolved.isDark) 215 else 230)
        } else {
            g.surface
        }
        binding.layoutGalleryHeader.setBackgroundColor(headerBg)
        binding.toolbarGallery.setTitleTextColor(g.primaryText)
        binding.toolbarGallery.setSubtitleTextColor(g.secondaryText)
        binding.toolbarGallery.navigationIcon?.setTint(g.primaryText)
        binding.dividerGalleryHeader.setBackgroundColor(g.divider)

        binding.tabsGallery.setSelectedTabIndicatorColor(g.primary)
        binding.tabsGallery.setTabTextColors(g.secondaryText, g.primary)
        binding.tabsGallery.tabRippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.primary, 40))

        binding.cardGalleryEmptyIcon.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgGalleryEmptyIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textGalleryEmpty.setTextColor(g.secondaryText)

        mediaAdapter.updateTheme(resolved)
        linkAdapter.updateTheme(resolved)
        fileAdapter.updateTheme(resolved)
    }

    private fun updateTabCountsAndSubtitle() {
        val total = galleryContent.totalCount
        binding.toolbarGallery.subtitle = if (total == 1) {
            getString(R.string.gallery_subtitle_one_item)
        } else {
            getString(R.string.gallery_subtitle_items, total)
        }

        val mediaCount = galleryContent.mediaItems.size
        val linkCount = galleryContent.linkItems.size
        val fileCount = galleryContent.fileItems.size
        binding.tabsGallery.getTabAt(TAB_MEDIA)?.text =
            if (mediaCount > 0) "${getString(R.string.gallery_tab_media)} ($mediaCount)" else getString(R.string.gallery_tab_media)
        binding.tabsGallery.getTabAt(TAB_LINKS)?.text =
            if (linkCount > 0) "${getString(R.string.gallery_tab_links)} ($linkCount)" else getString(R.string.gallery_tab_links)
        binding.tabsGallery.getTabAt(TAB_FILES)?.text =
            if (fileCount > 0) "${getString(R.string.gallery_tab_files)} ($fileCount)" else getString(R.string.gallery_tab_files)
    }

    private fun renderActiveTab() {
        when (activeTab) {
            TAB_MEDIA -> {
                if (binding.recyclerGallery.layoutManager !is GridLayoutManager) {
                    binding.recyclerGallery.layoutManager = GridLayoutManager(this, 3)
                }
                if (binding.recyclerGallery.adapter !== mediaAdapter) {
                    binding.recyclerGallery.adapter = mediaAdapter
                }
                mediaAdapter.submitList(galleryContent.mediaItems)
                showEmptyStateIfNeeded(
                    isEmpty = galleryContent.mediaItems.isEmpty(),
                    iconRes = R.drawable.ic_image_24,
                    textRes = R.string.gallery_empty_media
                )
            }
            TAB_LINKS -> {
                if (binding.recyclerGallery.layoutManager !is LinearLayoutManager ||
                    binding.recyclerGallery.layoutManager is GridLayoutManager
                ) {
                    binding.recyclerGallery.layoutManager = LinearLayoutManager(this)
                }
                if (binding.recyclerGallery.adapter !== linkAdapter) {
                    binding.recyclerGallery.adapter = linkAdapter
                }
                linkAdapter.submitList(galleryContent.linkItems)
                showEmptyStateIfNeeded(
                    isEmpty = galleryContent.linkItems.isEmpty(),
                    iconRes = R.drawable.ic_link_24,
                    textRes = R.string.gallery_empty_links
                )
            }
            TAB_FILES -> {
                if (binding.recyclerGallery.layoutManager !is LinearLayoutManager ||
                    binding.recyclerGallery.layoutManager is GridLayoutManager
                ) {
                    binding.recyclerGallery.layoutManager = LinearLayoutManager(this)
                }
                if (binding.recyclerGallery.adapter !== fileAdapter) {
                    binding.recyclerGallery.adapter = fileAdapter
                }
                fileAdapter.submitList(galleryContent.fileItems)
                showEmptyStateIfNeeded(
                    isEmpty = galleryContent.fileItems.isEmpty(),
                    iconRes = R.drawable.ic_file_24,
                    textRes = R.string.gallery_empty_files
                )
            }
        }
    }

    private fun showEmptyStateIfNeeded(isEmpty: Boolean, iconRes: Int, textRes: Int) {
        if (isEmpty) {
            binding.imgGalleryEmptyIcon.setImageResource(iconRes)
            binding.textGalleryEmpty.setText(textRes)
            binding.layoutGalleryEmpty.visibility = View.VISIBLE
        } else {
            binding.layoutGalleryEmpty.visibility = View.GONE
        }
    }

    private fun showMediaPreview(message: Message) {
        activePreviewJob?.cancel()
        activePreviewMessage = message
        activePreviewFile = null
        activePreviewUri = null
        previewBackCallback.isEnabled = true

        val isVideo = message.type == "video"
        binding.layoutGalleryPreview.visibility = View.VISIBLE
        binding.layoutGalleryPreviewTopBar.visibility = View.VISIBLE
        binding.textGalleryPreviewTitle.text = message.content?.takeIf {
            it.isNotBlank() && !it.startsWith("📷") && !it.startsWith("📹")
        } ?: getString(if (isVideo) R.string.chat_video_preview else R.string.chat_photo_preview)

        binding.imgGalleryPreview.visibility = View.GONE
        binding.videoGalleryPreview.visibility = View.GONE
        binding.textGalleryPreviewError.visibility = View.GONE
        binding.progressGalleryPreview.visibility = View.VISIBLE

        val localPath = message.localFilePath
        if (!localPath.isNullOrBlank() && localPath.startsWith("content://")) {
            val uri = Uri.parse(localPath)
            if (PersistableUriManager.isUriAccessible(this, uri)) {
                activePreviewUri = uri
                renderPreviewFromUri(uri, isVideo)
                return
            }
        }

        val existingFile = when {
            !localPath.isNullOrBlank() -> File(localPath.removePrefix("file://")).takeIf { it.exists() && it.length() > 0 }
            else -> MediaDownloadManager.getCachedFile(
                context = this,
                messageId = message.id,
                remoteUrl = message.mediaUrl,
                type = message.type,
                originalName = message.content
            )?.takeIf { it.exists() && it.length() > 0 }
        }
        if (existingFile != null) {
            activePreviewFile = existingFile
            renderPreviewFromFile(existingFile, isVideo)
            return
        }

        val remoteUrl = message.mediaUrl
        if (remoteUrl.isNullOrBlank()) {
            binding.progressGalleryPreview.visibility = View.GONE
            binding.textGalleryPreviewError.visibility = View.VISIBLE
            binding.textGalleryPreviewError.text = getString(R.string.chat_media_unavailable)
            return
        }

        if (!isVideo && remoteUrl.startsWith("data:")) {
            val commaIdx = remoteUrl.indexOf(',')
            val bytes = if (commaIdx >= 0) {
                runCatching { Base64.decode(remoteUrl.substring(commaIdx + 1), Base64.DEFAULT) }.getOrNull()
            } else {
                null
            }
            if (bytes != null) {
                binding.progressGalleryPreview.visibility = View.GONE
                binding.imgGalleryPreview.visibility = View.VISIBLE
                binding.imgGalleryPreview.load(bytes) { crossfade(true) }
                return
            }
        }

        activePreviewJob = lifecycleScope.launch {
            val result = MediaDownloadManager.downloadToCache(
                context = this@SharedMediaGalleryActivity,
                messageId = message.id,
                remoteUrl = remoteUrl,
                type = message.type,
                originalName = message.content
            )
            val file = result.getOrNull()
            if (file != null && file.exists()) {
                activePreviewFile = file
                renderPreviewFromFile(file, isVideo)
            } else {
                binding.progressGalleryPreview.visibility = View.GONE
                binding.textGalleryPreviewError.visibility = View.VISIBLE
                binding.textGalleryPreviewError.text = getString(R.string.gallery_open_failed)
            }
        }
    }

    private fun renderPreviewFromUri(uri: Uri, isVideo: Boolean) {
        binding.progressGalleryPreview.visibility = View.GONE
        if (isVideo) {
            binding.videoGalleryPreview.visibility = View.VISIBLE
            val controller = MediaController(this)
            controller.setAnchorView(binding.videoGalleryPreview)
            binding.videoGalleryPreview.setMediaController(controller)
            binding.videoGalleryPreview.setVideoURI(uri)
            binding.videoGalleryPreview.setOnPreparedListener { binding.videoGalleryPreview.start() }
            binding.videoGalleryPreview.setOnErrorListener { _, _, _ ->
                binding.videoGalleryPreview.visibility = View.GONE
                binding.textGalleryPreviewError.visibility = View.VISIBLE
                binding.textGalleryPreviewError.text = getString(R.string.gallery_open_failed)
                true
            }
        } else {
            binding.imgGalleryPreview.visibility = View.VISIBLE
            binding.imgGalleryPreview.load(uri) { crossfade(true) }
        }
    }

    private fun renderPreviewFromFile(file: File, isVideo: Boolean) {
        val uri = try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        } catch (_: Exception) {
            Uri.fromFile(file)
        }
        renderPreviewFromUri(uri, isVideo)
    }

    private fun closeMediaPreview() {
        activePreviewJob?.cancel()
        activePreviewJob = null
        activePreviewMessage = null
        activePreviewFile = null
        activePreviewUri = null
        previewBackCallback.isEnabled = false
        runCatching { binding.videoGalleryPreview.stopPlayback() }
        binding.layoutGalleryPreview.visibility = View.GONE
    }

    private fun openSafeLink(url: String) {
        if (!WebSecurityManager.isSafePublicHttpUrl(url)) {
            Toast.makeText(this, R.string.gallery_open_failed, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            WebEngineManager.getInstance(this).openUrl(this, url, null)
        } catch (_: Exception) {
            WebSecurityManager.openExternalSafe(this, url)
        }
    }

    private fun copyLinkToClipboard(url: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.gallery_tab_links), url))
        Toast.makeText(this, R.string.gallery_link_copied, Toast.LENGTH_SHORT).show()
    }

    private fun openFileAttachment(message: Message) {
        val localPath = message.localFilePath
        if (!localPath.isNullOrBlank() && localPath.startsWith("content://")) {
            val uri = Uri.parse(localPath)
            if (PersistableUriManager.isUriAccessible(this, uri)) {
                PersistableUriManager.openDocument(this, uri, null, message.content.orEmpty())
                return
            }
        }

        val cached = MediaDownloadManager.getCachedFile(
            context = this,
            messageId = message.id,
            remoteUrl = message.mediaUrl,
            type = "file",
            originalName = message.content
        )
        if (cached != null && cached.exists() && cached.length() > 0) {
            openLocalFile(cached, message.content.orEmpty())
            return
        }

        val remoteUrl = message.mediaUrl
        if (remoteUrl.isNullOrBlank()) {
            Toast.makeText(this, R.string.chat_attachment_unavailable, Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(this, R.string.chat_downloading_attachment, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = MediaDownloadManager.downloadToCache(
                context = this@SharedMediaGalleryActivity,
                messageId = message.id,
                remoteUrl = remoteUrl,
                type = "file",
                originalName = message.content
            )
            val file = result.getOrNull()
            if (file != null && file.exists()) {
                openLocalFile(file, message.content.orEmpty())
            } else {
                Toast.makeText(this@SharedMediaGalleryActivity, R.string.gallery_open_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openLocalFile(file: File, displayName: String) {
        val uri = try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        } catch (_: Exception) {
            Uri.fromFile(file)
        }
        PersistableUriManager.openDocument(this, uri, null, displayName)
    }

    private fun shareMediaOrFile(
        message: Message,
        preResolvedFile: File? = null,
        preResolvedUri: Uri? = null
    ) {
        val uriToShare: Uri? = when {
            preResolvedUri != null -> preResolvedUri
            preResolvedFile != null && preResolvedFile.exists() ->
                runCatching { FileProvider.getUriForFile(this, "$packageName.fileprovider", preResolvedFile) }.getOrNull()
            !message.localFilePath.isNullOrBlank() && message.localFilePath.startsWith("content://") ->
                Uri.parse(message.localFilePath).takeIf { PersistableUriManager.isUriAccessible(this, it) }
            else -> MediaDownloadManager.getCachedFile(
                context = this,
                messageId = message.id,
                remoteUrl = message.mediaUrl,
                type = message.type,
                originalName = message.content
            )?.takeIf { it.exists() && it.length() > 0 }?.let { file ->
                runCatching { FileProvider.getUriForFile(this, "$packageName.fileprovider", file) }.getOrNull()
            }
        }

        val mime = when (message.type) {
            "image" -> "image/*"
            "video" -> "video/*"
            else -> "*/*"
        }

        if (uriToShare != null) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uriToShare)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                startActivity(Intent.createChooser(shareIntent, getString(R.string.gallery_share_cd)))
            }.onFailure {
                Toast.makeText(this, R.string.gallery_open_failed, Toast.LENGTH_SHORT).show()
            }
            return
        }

        val fallbackUrl = message.mediaUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        if (fallbackUrl != null) {
            val shareTextIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, fallbackUrl)
            }
            runCatching {
                startActivity(Intent.createChooser(shareTextIntent, getString(R.string.gallery_share_cd)))
            }.onFailure {
                Toast.makeText(this, R.string.gallery_open_failed, Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, R.string.chat_attachment_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        closeMediaPreview()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CONVERSATION_ID = "extra_gallery_conversation_id"
        const val EXTRA_CONTACT_NAME = "extra_gallery_contact_name"
        const val EXTRA_INITIAL_TAB = "extra_gallery_initial_tab"

        const val TAB_MEDIA = 0
        const val TAB_LINKS = 1
        const val TAB_FILES = 2

        @JvmStatic
        fun createIntent(
            context: Context,
            conversationId: String,
            contactName: String,
            initialTab: Int = TAB_MEDIA
        ): Intent {
            return Intent(context, SharedMediaGalleryActivity::class.java).apply {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_INITIAL_TAB, initialTab)
            }
        }
    }
}
