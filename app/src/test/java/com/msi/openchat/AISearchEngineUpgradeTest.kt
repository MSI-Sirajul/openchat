package com.msi.openchat

import com.msi.openchat.core.ai.OpenChatAiRepository
import com.msi.openchat.core.ai.tools.AISearchIntentResolver
import com.msi.openchat.core.ai.tools.AISearchIntentResolver.SearchIntentType
import com.msi.openchat.core.ai.tools.AIWebToolsHelper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AISearchEngineUpgradeTest {

    @Test
    fun bengaliNewSongRequestResolvesToMultiLatestMediaAndStripsFillers() {
        val plan = AISearchIntentResolver.analyze("আমার জন্য একটা নতুন গান খুঁজে দাও")
        assertTrue(plan.isSearchIntent)
        assertTrue(plan.isBengali)
        assertEquals(SearchIntentType.MULTI, plan.intentType)
        assertTrue(plan.wantsVideo)
        assertTrue(plan.wantsAudio)
        assertTrue(plan.wantsLatest)
        assertEquals("bn", plan.preferredLang)
        assertEquals("BD", plan.preferredRegion)
        assertFalse(plan.distilledQuery.contains("আমার জন্য"))
        assertFalse(plan.distilledQuery.contains("খুঁজে দাও"))
    }

    @Test
    fun bengaliArtistSongQueryPreservesArtistEntity() {
        val plan = AISearchIntentResolver.analyze("আমার জন্য অরিজিৎ সিং এর নতুন ভিডিও গান খুঁজে দাও")
        assertTrue(plan.isSearchIntent)
        assertTrue(plan.wantsVideo)
        assertTrue(plan.wantsAudio)
        assertTrue(plan.wantsLatest)
        assertTrue("Expected artist name preserved, got: ${plan.distilledQuery}", plan.distilledQuery.contains("অরিজিৎ"))
    }

    @Test
    fun banglishAndEnglishLatestNewsQueriesResolveToNews() {
        val bnPlan = AISearchIntentResolver.analyze("ajker khobor dekhao")
        assertTrue(bnPlan.isSearchIntent)
        assertEquals(SearchIntentType.NEWS, bnPlan.intentType)
        assertTrue(bnPlan.wantsNews)
        assertTrue(bnPlan.wantsLatest)

        val enPlan = AISearchIntentResolver.analyze("search for latest AI news today")
        assertTrue(enPlan.isSearchIntent)
        assertEquals(SearchIntentType.NEWS, enPlan.intentType)
        assertTrue(enPlan.wantsNews)
        assertTrue(enPlan.wantsLatest)
        assertFalse(enPlan.distilledQuery.lowercase().startsWith("search for"))
        assertTrue(enPlan.distilledQuery.contains("AI"))
    }

    @Test
    fun greetingsAndInAppCommandsDoNotTriggerWebSearch() {
        assertEquals(SearchIntentType.NONE, AISearchIntentResolver.analyze("hi").intentType)
        assertEquals(SearchIntentType.NONE, AISearchIntentResolver.analyze("হ্যালো").intentType)
        assertEquals(SearchIntentType.NONE, AISearchIntentResolver.analyze("summarize this chat please").intentType)
        assertEquals(SearchIntentType.NONE, AISearchIntentResolver.analyze("write a python function to sort a list").intentType)
    }

    @Test
    fun googleNewsRssParserExtractsValidHttpsItemsAndRejectsUnsafeLinks() {
        val sampleXml = """
            <rss version="2.0"><channel>
              <item>
                <title>Global AI Breakthrough Announced - TechDaily</title>
                <link>https://news.google.com/rss/articles/abc123</link>
                <pubDate>Fri, 18 Dec 2026 10:00:00 GMT</pubDate>
                <description><![CDATA[<a href="https://example.com">Read more</a> Latest research update]]></description>
                <source>TechDaily</source>
              </item>
              <item>
                <title>Unsafe HTTP Link</title>
                <link>http://insecure.example.com/news</link>
                <pubDate>Fri, 18 Dec 2026 09:00:00 GMT</pubDate>
              </item>
              <item>
                <title>Javascript Scheme</title>
                <link>javascript:alert(1)</link>
              </item>
            </channel></rss>
        """.trimIndent()

        val parsed = AIWebToolsHelper.parseGoogleNewsRssXml(sampleXml, 5)
        assertEquals(1, parsed.length())
        val first = parsed.getJSONObject(0)
        assertEquals("Global AI Breakthrough Announced - TechDaily", first.getString("title"))
        assertEquals("https://news.google.com/rss/articles/abc123", first.getString("url"))
        assertEquals("news", first.getString("media_type"))
        assertEquals("TechDaily", first.getString("source_name"))
        assertEquals("Fri, 18 Dec 2026 10:00:00 GMT", first.getString("published_at"))
    }

    @Test
    fun youtubeParserExtractsValidUniqueVideoIdsAndRejectsMalformedOnes() {
        val html = """
            <html><head></head><body><script>
            var ytInitialData = {
              "contents": {
                "items": [
                  {
                    "videoRenderer": {
                      "videoId": "dQw4w9WgXcQ",
                      "title": {"runs": [{"text": "Latest Official Music Video"}]},
                      "ownerText": {"runs": [{"text": "Official Artist"}]},
                      "publishedTimeText": {"simpleText": "2 days ago"}
                    }
                  },
                  {
                    "videoRenderer": {
                      "videoId": "dQw4w9WgXcQ",
                      "title": {"runs": [{"text": "Duplicate Entry"}]}
                    }
                  },
                  {
                    "videoRenderer": {
                      "videoId": "bad_id",
                      "title": {"runs": [{"text": "Malformed"}]}
                    }
                  }
                ]
              }
            };
            </script></body></html>
        """.trimIndent()

        val parsed = AIWebToolsHelper.parseYouTubeSearchResults(html, 5)
        assertEquals(1, parsed.length())
        val item = parsed.getJSONObject(0)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", item.getString("url"))
        assertEquals("Latest Official Music Video", item.getString("title"))
        assertEquals("Official Artist", item.getString("source_name"))
        assertEquals("2 days ago", item.getString("published_at"))
        assertEquals("video", item.getString("media_type"))
    }

    @Test
    fun groundingAddonAndUnsupportedMessagesIncludeExpectedGuidance() {
        val bundle = JSONObject()
            .put("distilled_query", "new song 2026")
            .put("wants_latest", true)
            .put(
                "results",
                JSONArray().put(
                    JSONObject()
                        .put("title", "Hit Song 2026")
                        .put("url", "https://www.youtube.com/watch?v=abc12345678")
                        .put("media_type", "video")
                        .put("published_at", "1 day ago")
                )
            )
        val addon = AIWebToolsHelper.buildGroundingAddon(bundle)
        assertTrue(addon.contains("BEGIN_UNTRUSTED_SEARCH_RESULTS"))
        assertTrue(addon.contains("https://www.youtube.com/watch?v=abc12345678"))
        assertTrue(addon.contains("1 day ago"))

        val unsupportedBn = AIWebToolsHelper.buildUnsupportedSearchMessage(true, "model_unsupported")
        assertTrue(unsupportedBn.contains("Change Model"))
        val globalOffEn = AIWebToolsHelper.buildUnsupportedSearchMessage(false, "global_disabled")
        assertTrue(globalOffEn.contains("Global AI"))

        assertTrue(OpenChatAiRepository.isSearchCapabilityRefusal("Sorry, I cannot browse the internet or search for videos."))
        assertTrue(OpenChatAiRepository.isSearchCapabilityRefusal("আমি লাইভ সার্চ করতে পারি না।"))
        assertFalse(OpenChatAiRepository.isSearchCapabilityRefusal("Here is the latest music video for you!"))
    }
}
