package com.msi.openchat

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.msi.openchat.core.web.AIWebIntegration
import com.msi.openchat.core.web.BrowserSettingsManager
import com.msi.openchat.core.web.ChromiumEngineHelper
import com.msi.openchat.core.web.LinkPreviewEngine
import com.msi.openchat.core.web.MediaPreviewEngine
import com.msi.openchat.core.web.WebCacheManager
import com.msi.openchat.core.web.WebLibraryManager
import com.msi.openchat.core.web.WebSearchManager
import com.msi.openchat.core.web.WebSecurityManager
import com.msi.openchat.feature.browser.BrowserActivity
import com.msi.openchat.feature.browser.BrowserLibraryActivity
import com.msi.openchat.feature.browser.BrowserTabManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UniversalWebEngineTest {

    @Test
    fun webSecurityManager_blocksUnsafeSchemesAndPrivateHosts() {
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("javascript:alert(1)"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("file:///etc/passwd"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("content://com.example/secret"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("data:text/html,<script>alert(1)</script>"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("https://localhost/admin"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("https://127.0.0.1/status"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("https://10.0.0.5/internal"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("https://192.168.1.1/router"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(WebSecurityManager.isSafePublicHttpUrl("https://user:pass@example.com"))
        assertTrue(WebSecurityManager.isSafePublicHttpsUrl("https://example.com/article"))
    }

    @Test
    fun webSecurityManager_sanitizesDownloadsAndBlocksExecutables() {
        assertFalse(WebSecurityManager.isSafeDownload("https://example.com/app.apk", "app.apk"))
        assertFalse(WebSecurityManager.isSafeDownload("https://example.com/lib.dex", "lib.dex"))
        assertFalse(WebSecurityManager.isSafeDownload("https://example.com/native.so", "native.so"))
        assertFalse(WebSecurityManager.isSafeDownload("http://example.com/doc.pdf", "doc.pdf"))
        assertTrue(WebSecurityManager.isSafeDownload("https://example.com/doc.pdf", "doc.pdf"))
        assertEquals("report_2026.pdf", WebSecurityManager.sanitizeDownloadFilename("../../report:2026.pdf?token=1", "file"))
    }

    @Test
    fun browserSettingsAndAddressBarResolution_workProperly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = BrowserSettingsManager(ctx)
        settings.resetDefaults()
        assertEquals(BrowserSettingsManager.SearchEngine.GOOGLE, settings.searchEngine)
        assertEquals("https://www.google.com/", settings.homepageUrl)
        assertTrue(settings.isHardwareAccelerationEnabled)
        assertFalse(settings.isCustomTabsPreferred)
        assertTrue(WebSecurityManager.resolveAddressBarInput("kotlin android", settings).startsWith("https://www.google.com/search?q="))

        settings.searchEngine = BrowserSettingsManager.SearchEngine.BRAVE
        assertEquals(BrowserSettingsManager.SearchEngine.BRAVE, settings.searchEngine)
        assertTrue(WebSecurityManager.resolveAddressBarInput("kotlin android", settings).startsWith("https://search.brave.com/"))
        assertEquals("https://openai.com", WebSecurityManager.resolveAddressBarInput("http://openai.com", settings))
        assertEquals("https://github.com/android", WebSecurityManager.resolveAddressBarInput("github.com/android", settings))
        assertTrue(WebSecurityManager.resolveAddressBarInput("javascript:alert(1)", settings).startsWith("https://search.brave.com/"))

        settings.isCustomTabsPreferred = true
        assertTrue(settings.isCustomTabsPreferred)
        settings.isHardwareAccelerationEnabled = false
        assertFalse(settings.isHardwareAccelerationEnabled)
    }

    @Test
    fun linkPreviewEngine_autoDetectsBareDomainsAndRejectsUnsafeTokens() {
        val urls = LinkPreviewEngine.extractUrls(
            "Check example.com, www.openai.com, github.com/android/webkit and https://kotlinlang.org/docs " +
                "but ignore user@mail.com, notes.txt, report.pdf, Main.java, localhost, and 127.0.0.1"
        )
        assertTrue(urls.contains("https://example.com"))
        assertTrue(urls.contains("https://www.openai.com"))
        assertTrue(urls.contains("https://github.com/android/webkit"))
        assertTrue(urls.contains("https://kotlinlang.org/docs"))
        assertFalse(urls.any { it.contains("mail.com") })
        assertFalse(urls.any { it.contains("notes.txt") })
        assertFalse(urls.any { it.contains("report.pdf") })
        assertFalse(urls.any { it.contains("Main.java") })
        assertFalse(urls.any { it.contains("localhost") })
        assertFalse(urls.any { it.contains("127.0.0.1") })

        val info = ChromiumEngineHelper.inspectEngine(ApplicationProvider.getApplicationContext())
        assertTrue(info.toDisplaySummary().contains("Chromium"))
    }

    @Test
    fun webLibraryManager_persistsBookmarksHistoryDownloadsAndPermissions() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val lib = WebLibraryManager(ctx)
        lib.clearBookmarks()
        lib.clearHistory()
        lib.clearDownloads()
        lib.clearAllSitePermissions()

        assertTrue(lib.toggleBookmark("https://example.org", "Example"))
        assertTrue(lib.isBookmarked("https://example.org"))
        assertEquals(1, lib.bookmarks.size)

        lib.recordHistory("https://example.org", "Example", false)
        lib.recordHistory("https://private.example.org", "Private", true)
        assertEquals(1, lib.history.size)
        assertEquals("https://example.org", lib.history[0].url)

        lib.recordDownload(
            WebLibraryManager.DownloadEntry(
                42L,
                "guide.pdf",
                "https://example.org/guide.pdf",
                "application/pdf",
                2048L,
                1000L,
                "Completed"
            )
        )
        assertEquals(1, lib.downloads.size)

        lib.setPermissionAllowed("https://example.org", WebLibraryManager.PERM_CAMERA, true)
        assertTrue(lib.isPermissionAllowed("https://example.org", WebLibraryManager.PERM_CAMERA))
        assertFalse(lib.isPermissionAllowed("https://example.org", WebLibraryManager.PERM_MICROPHONE))
    }

    @Test
    fun browserTabManager_handlesMultiTabAndIncognitoAndBounds() {
        val tm = BrowserTabManager()
        val t1 = tm.createTab("https://example.com", "Example", false, false)
        val t2 = tm.createTab("https://mozilla.org", "Mozilla", true, false)
        assertEquals(2, tm.tabCount)
        assertEquals(t2.id, tm.activeTab?.id)
        assertTrue(t2.isIncognito)

        tm.switchToTab(t1.id)
        assertEquals(t1.id, tm.activeTab?.id)

        val dup = tm.duplicateTab(t1.id)
        assertNotNull(dup)
        assertEquals(3, tm.tabCount)

        tm.closeTab(t2.id)
        assertEquals(2, tm.tabCount)
        tm.closeAllTabs()
        assertEquals(0, tm.tabCount)
        assertNull(tm.activeTab)
    }

    @Test
    fun linkPreviewAndMediaPreviewEngines_classifyAndParseMetadata() {
        val yt = MediaPreviewEngine.classify("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertNotNull(yt)
        assertEquals(MediaPreviewEngine.MediaKind.YOUTUBE, yt!!.kind)
        assertEquals("dQw4w9WgXcQ", yt.youtubeId)

        assertEquals(MediaPreviewEngine.MediaKind.IMAGE, MediaPreviewEngine.classify("https://example.com/pic.webp")?.kind)
        assertEquals(MediaPreviewEngine.MediaKind.VIDEO, MediaPreviewEngine.classify("https://example.com/clip.mp4")?.kind)
        assertEquals(MediaPreviewEngine.MediaKind.AUDIO, MediaPreviewEngine.classify("https://example.com/song.mp3")?.kind)
        assertEquals(MediaPreviewEngine.MediaKind.WEBSITE, MediaPreviewEngine.classify("https://example.com/post")?.kind)

        val html = """
            <html><head>
              <meta property="og:title" content="OpenChat Docs &amp; Guides" />
              <meta property="og:description" content="Explore OpenChat features." />
              <meta property="og:image" content="/banner.png" />
              <link rel="icon" href="/icon.png" />
            </head></html>
        """.trimIndent()
        val parsed = LinkPreviewEngine.parseHtmlMetadata(
            "https://example.com/docs",
            html,
            MediaPreviewEngine.MediaKind.WEBSITE,
            null
        )
        assertEquals(LinkPreviewEngine.PreviewStatus.READY, parsed.status)
        assertEquals("OpenChat Docs & Guides", parsed.title)
        assertEquals("https://example.com/banner.png", parsed.imageUrl)
        assertEquals("https://example.com/icon.png", parsed.faviconUrl)

        val cache = WebCacheManager(ApplicationProvider.getApplicationContext())
        cache.put("link_preview", "https://example.com/docs", parsed.toJson())
        val restored = LinkPreviewEngine.LinkPreviewResult.fromJson(cache.get("link_preview", "https://example.com/docs"))
        assertNotNull(restored)
        assertEquals("OpenChat Docs & Guides", restored!!.title)
    }

    @Test
    fun aiWebIntegrationAndSearchSourceExtraction_workCorrectly() {
        assertEquals("Searching…", AIWebIntegration.formatStageLabel(AIWebIntegration.AIActivityStage.SEARCHING, "Searching…"))
        assertTrue(AIWebIntegration.AIActivityStage.FETCHING.isActive)
        assertFalse(AIWebIntegration.AIActivityStage.IDLE.isActive)

        val bundle = JSONObject().put(
            "web",
            JSONArray().put(
                JSONObject()
                    .put("title", "Kotlin Coroutines")
                    .put("url", "https://kotlinlang.org/docs/coroutines-overview.html")
                    .put("snippet", "Async programming")
            ).put(
                JSONObject()
                    .put("title", "Unsafe Local")
                    .put("url", "https://127.0.0.1/secret")
            )
        )
        val sm = WebSearchManager(WebCacheManager(null))
        val items = sm.extractSourcesFromBundle(bundle)
        assertEquals(1, items.size)
        assertEquals("kotlinlang.org", items[0].domain)
    }

    @Test
    fun browserAndLibraryActivities_inflateAndSwitchTabsCleanly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val browserIntent = Intent(ctx, BrowserActivity::class.java)
            .putExtra(BrowserActivity.EXTRA_URL, "https://example.com")
        val browserController = Robolectric.buildActivity(BrowserActivity::class.java, browserIntent).create().start().resume()
        val browserAct = browserController.get()
        assertNotNull(browserAct.findViewById(R.id.layout_browser_top_bar))
        assertNotNull(browserAct.findViewById(R.id.layout_browser_bottom_bar))
        browserController.pause().stop().destroy()

        val libIntent = Intent(ctx, BrowserLibraryActivity::class.java)
            .putExtra(BrowserLibraryActivity.EXTRA_INITIAL_TAB, BrowserLibraryActivity.TAB_SETTINGS)
        val libController = Robolectric.buildActivity(BrowserLibraryActivity::class.java, libIntent).create().start().resume()
        val libAct = libController.get()
        assertNotNull(libAct.findViewById(R.id.chip_group_library_tabs))
        libAct.selectTab(BrowserLibraryActivity.TAB_HISTORY)
        libAct.selectTab(BrowserLibraryActivity.TAB_DOWNLOADS)
        libAct.selectTab(BrowserLibraryActivity.TAB_PERMISSIONS)
        libAct.selectTab(BrowserLibraryActivity.TAB_BOOKMARKS)
        libController.pause().stop().destroy()
    }
}
