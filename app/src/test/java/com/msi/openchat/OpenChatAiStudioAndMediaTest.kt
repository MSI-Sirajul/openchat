package com.msi.openchat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.ai.provider.AIProviderType
import com.msi.openchat.core.ai.security.AICredentialManager
import com.msi.openchat.feature.ai.media.AiMediaExtractor
import com.msi.openchat.feature.ai.settings.OpenChatAISettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenChatAiStudioAndMediaTest {

    @Test
    fun settingsSections_followExactOneToTwelveOrder() {
        val expected = listOf(
            OpenChatAISettingsSection.DASHBOARD,
            OpenChatAISettingsSection.GLOBAL_AI,
            OpenChatAISettingsSection.PERSONAL_AI,
            OpenChatAISettingsSection.PROVIDERS,
            OpenChatAISettingsSection.MODEL_DISCOVERY,
            OpenChatAISettingsSection.MODEL_SELECTION,
            OpenChatAISettingsSection.CUSTOM_ENDPOINT,
            OpenChatAISettingsSection.PERMISSIONS,
            OpenChatAISettingsSection.THEME_CONTROL,
            OpenChatAISettingsSection.AUTOMATION,
            OpenChatAISettingsSection.MEMORY_CONTEXT,
            OpenChatAISettingsSection.USAGE_DIAGNOSTICS,
            OpenChatAISettingsSection.CAPABILITIES
        )
        assertEquals(expected, OpenChatAISettingsSection.values().toList())
    }

    @Test
    fun providers_includeAllTenBuiltInsAndKeepKeysIsolated() {
        val types = AIProviderType.values().toList()
        assertEquals(10, types.size)
        assertTrue(types.contains(AIProviderType.GEMINI))
        assertTrue(types.contains(AIProviderType.OPENROUTER))
        assertTrue(types.contains(AIProviderType.OPENAI))
        assertTrue(types.contains(AIProviderType.DEEPSEEK))
        assertTrue(types.contains(AIProviderType.CLAUDE))
        assertTrue(types.contains(AIProviderType.GROQ))
        assertTrue(types.contains(AIProviderType.MISTRAL))
        assertTrue(types.contains(AIProviderType.XAI))
        assertTrue(types.contains(AIProviderType.COHERE))
        assertTrue(types.contains(AIProviderType.CUSTOM_OPENAI))

        com.msi.openchat.core.privacy.LocalCryptoManager.setTestMasterKeyOverride(
            com.msi.openchat.core.privacy.LocalCryptoManager.generateEphemeralTestAesKey()
        )
        try {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val creds = AICredentialManager(ctx)
            val userId = "test_isolation_user"
            assertTrue(creds.saveUserApiKey(userId, AIProviderType.OPENAI, "sk-openai-11112222"))
            assertTrue(creds.saveUserApiKey(userId, AIProviderType.DEEPSEEK, "sk-deep-99998888"))

            // Clearing one provider must never delete another provider's saved key
            creds.clearUserApiKey(userId, AIProviderType.OPENAI)

            assertFalse(creds.inspectCredential(userId, AIProviderType.OPENAI).configured)
            val deepSeekInspection = creds.inspectCredential(userId, AIProviderType.DEEPSEEK)
            assertTrue(deepSeekInspection.configured)
            assertEquals("sk-d••••8888", deepSeekInspection.maskedPreview)
        } finally {
            com.msi.openchat.core.privacy.LocalCryptoManager.setTestMasterKeyOverride(null)
        }
    }

    @Test
    fun maskChars_handlesShortMediumAndLongKeysSafely() {
        assertEquals("Not Configured", AICredentialManager.maskChars(null))
        assertEquals("Not Configured", AICredentialManager.maskChars(CharArray(0)))
        assertEquals("••••", AICredentialManager.maskChars("abcd".toCharArray()))
        assertEquals("ab••••ef", AICredentialManager.maskChars("abcdef".toCharArray()))
        assertEquals("sk-a••••9f2c", AICredentialManager.maskChars("sk-abc1234569f2c".toCharArray()))
    }

    @Test
    fun mediaExtractor_classifiesSafeHttpsMediaAndBlocksUnsafeUrls() {
        val markdown = """
            Watch [Demo Video](https://www.youtube.com/watch?v=dQw4w9WgXcQ)
            Clip: https://cdn.example.com/clip.mp4
            Audio: https://audio-ssl.itunes.apple.com/track.m4a
            Pic: ![Logo](https://upload.wikimedia.org/wikipedia/commons/a/a9/Example.jpg)
            Docs: https://developer.android.com/docs
            Bad1: http://example.com/insecure.mp4
            Bad2: javascript:alert(1)
            Bad3: file:///etc/passwd
            Bad4: https://localhost/admin
            Bad5: https://127.0.0.1/secret.mp3
            Bad6: https://192.168.1.10/cam.mp4
            Bad7: https://169.254.169.254/latest/meta-data
        """.trimIndent()

        // First check direct URL safety guard
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("http://example.com/insecure.mp4"))
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("javascript:alert(1)"))
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("file:///etc/passwd"))
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("https://localhost/admin"))
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("https://127.0.0.1/secret.mp3"))
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("https://192.168.1.10/cam.mp4"))
        assertFalse(AiMediaExtractor.isSafePublicHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertTrue(AiMediaExtractor.isSafePublicHttpsUrl("https://developer.android.com/docs"))

        val extracted = AiMediaExtractor.extract(markdown)
        assertEquals(AiMediaExtractor.MAX_CARDS_PER_MESSAGE, extracted.size)
        assertTrue(extracted[0] is AiMediaExtractor.AiMediaItem.YouTubeVideo)
        assertEquals("dQw4w9WgXcQ", (extracted[0] as AiMediaExtractor.AiMediaItem.YouTubeVideo).videoId)
        assertTrue(extracted[1] is AiMediaExtractor.AiMediaItem.DirectImage)
        assertTrue(extracted[2] is AiMediaExtractor.AiMediaItem.DirectVideo)
        assertTrue(extracted[3] is AiMediaExtractor.AiMediaItem.DirectAudio)

        val webOnly = AiMediaExtractor.extract("See [Android Docs](https://developer.android.com/docs)")
        assertEquals(1, webOnly.size)
        val link = webOnly[0] as AiMediaExtractor.AiMediaItem.WebLink
        assertEquals("developer.android.com", link.domain)
        assertEquals("Android Docs", link.title)
    }
}
