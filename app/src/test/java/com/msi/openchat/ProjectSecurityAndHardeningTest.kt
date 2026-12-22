package com.msi.openchat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.ai.provider.AIHttpClient
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.IncomingEvent
import com.msi.openchat.core.web.BrowserSettingsManager
import com.msi.openchat.core.web.LinkPreviewEngine
import com.msi.openchat.core.web.WebSecurityManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProjectSecurityAndHardeningTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun trailingDotAndExpandedLoopbackHostsAreBlocked() {
        val blockedHosts = listOf(
            "localhost.",
            "localhost..",
            "sub.localhost.",
            "metadata.google.internal.",
            "service.internal.",
            "printer.local.",
            "router.home.arpa.",
            "0:0:0:0:0:0:0:1",
            "[::1]"
        )
        blockedHosts.forEach { host ->
            assertTrue("WebSecurityManager should block $host", WebSecurityManager.isBlockedHost(host))
            assertTrue("AIHttpClient should block $host", AIHttpClient.isDisallowedHost(host))
        }
    }

    @Test
    fun invalidPortsAreRejectedByEndpointValidator() {
        val resTooHigh = AIHttpClient.validateAndNormalizeHttpsEndpoint("https://api.example.com:70000")
        assertFalse(resTooHigh.valid)
        val resZero = AIHttpClient.validateAndNormalizeHttpsEndpoint("https://api.example.com:0")
        assertFalse(resZero.valid)
        val resValid = AIHttpClient.validateAndNormalizeHttpsEndpoint("https://api.example.com.:443/v1/")
        assertTrue(resValid.valid)
        assertEquals("https://api.example.com:443/v1", resValid.normalizedBaseUrl)
    }

    @Test
    fun downloadGuardRejectsTrailingDotBlockedExtensionsAndEmptyUrls() {
        assertFalse(WebSecurityManager.isSafeDownload(null, "file.pdf"))
        assertFalse(WebSecurityManager.isSafeDownload("", "file.pdf"))
        assertFalse(WebSecurityManager.isSafeDownload("https://example.com/app.apk", "installer.apk. "))
        assertFalse(WebSecurityManager.isSafeDownload("https://example.com/tool", "payload.exe..."))
        assertTrue(WebSecurityManager.isSafeDownload("https://example.com/report.pdf", "report.pdf"))
    }

    @Test
    fun customSearchTemplateIsRevalidatedOnRead() {
        val prefs = context.getSharedPreferences("openchat_browser_settings", Context.MODE_PRIVATE)
        prefs.edit().putString("custom_search_template", "javascript:alert(%s)").commit()
        val settings = BrowserSettingsManager(context)
        assertEquals("", settings.customSearchTemplate)

        prefs.edit().putString("custom_search_template", "https://localhost./search?q=%s").commit()
        assertEquals("", settings.customSearchTemplate)

        prefs.edit().putString("custom_search_template", "https://duckduckgo.com/?q=%s").commit()
        assertEquals("https://duckduckgo.com/?q=%s", settings.customSearchTemplate)
    }

    @Test
    fun linkPreviewFromJsonRejectsUnsafeUrlsAndStripsUnsafeAssets() {
        val unsafeMain = JSONObject()
            .put("status", "READY")
            .put("url", "javascript:alert(1)")
            .put("domain", "evil.example")
            .put("title", "Bad")
            .put("mediaKind", "WEBSITE")
            .toString()
        assertNull(LinkPreviewEngine.LinkPreviewResult.fromJson(unsafeMain))

        val mixedAssets = JSONObject()
            .put("status", "READY")
            .put("url", "https://example.com/article")
            .put("domain", "example.com")
            .put("title", "Good")
            .put("imageUrl", "http://127.0.0.1/secret.png")
            .put("faviconUrl", "file:///etc/passwd")
            .put("mediaKind", "WEBSITE")
            .toString()
        val parsed = LinkPreviewEngine.LinkPreviewResult.fromJson(mixedAssets)
        assertNotNull(parsed)
        assertNull(parsed!!.imageUrl)
        assertNull(parsed.faviconUrl)
    }

    @Test
    fun unknownIncomingEventIsRejectedSafely() {
        val unknown = IncomingEvent.fromRawMap(
            data = mapOf("type" to "some_unrecognized_event", "event_id" to "unk_1"),
            source = IncomingEvent.SOURCE_FCM
        )
        assertEquals(IncomingEvent.Type.UNKNOWN, unknown.type)
        val result = BackendManager.dispatchIncomingEvent(
            context = context,
            event = unknown,
            authenticatedUidOverride = "user_123"
        )
        assertEquals(IncomingEvent.DispatchResult.IGNORED_INVALID_PAYLOAD, result)
    }
}
