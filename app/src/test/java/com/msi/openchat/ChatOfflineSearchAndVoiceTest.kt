package com.msi.openchat

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.ActivityMainBinding
import com.example.databinding.FragmentChatBinding
import com.example.databinding.FragmentHomeBinding
import com.example.databinding.ItemChatMessageBinding
import com.msi.openchat.core.motion.OpenChatMotionEngine
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.voice.AudioPlayerHelper
import com.msi.openchat.feature.voice.AudioRecorderHelper
import com.msi.openchat.feature.voice.LiveWaveformView
import com.msi.openchat.feature.voice.VoiceWaveformView
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatOfflineSearchAndVoiceTest {

    private fun themedContext(): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        return ContextThemeWrapper(base, R.style.Theme_MyApplication)
    }

    @Test
    fun voiceWaveformView_generatesDeterministicBarsAndClampsProgress() {
        val ctx = themedContext()
        val viewA = VoiceWaveformView(ctx).apply { setWaveformSeed("msg-voice-42") }
        val viewB = VoiceWaveformView(ctx).apply { setWaveformSeed("msg-voice-42") }
        val viewC = VoiceWaveformView(ctx).apply { setWaveformSeed("msg-voice-99") }

        assertArrayEquals(viewA.getBarHeightsSnapshot(), viewB.getBarHeightsSnapshot(), 0.0001f)
        val differs = viewA.getBarHeightsSnapshot().zip(viewC.getBarHeightsSnapshot()).any { (a, b) -> a != b }
        assertTrue("Different message IDs should produce distinct waveform shapes", differs)

        viewA.progress = -0.4f
        assertEquals(0f, viewA.progress, 0.0001f)
        viewA.progress = 1.6f
        assertEquals(1f, viewA.progress, 0.0001f)
        viewA.progress = 0.55f
        assertEquals(0.55f, viewA.progress, 0.0001f)
    }

    @Test
    fun liveWaveformView_pushesClampsAndResetsSamples() {
        val ctx = themedContext()
        val wave = LiveWaveformView(ctx)
        assertEquals(0, wave.sampleCount())
        wave.pushAmplitude(-0.2f)
        wave.pushAmplitude(0.65f)
        wave.pushAmplitude(1.8f)
        assertEquals(3, wave.sampleCount())
        val snap = wave.getSamplesSnapshot()
        assertEquals(0f, snap[0], 0.0001f)
        assertEquals(0.65f, snap[1], 0.0001f)
        assertEquals(1f, snap[2], 0.0001f)
        wave.reset()
        assertEquals(0, wave.sampleCount())
    }

    @Test
    fun audioRecorderHelper_defaultsToIdleStateAndZeroAmplitude() {
        val helper = AudioRecorderHelper(themedContext())
        assertEquals(AudioRecorderHelper.RecordingState.IDLE, helper.recordingState.value)
        assertEquals(0f, helper.amplitudeFlow.value, 0.0001f)
    }

    @Test
    fun audioPlayerHelper_cyclesPlaybackSpeedsAndNormalizes() {
        val helper = AudioPlayerHelper()
        assertEquals(1.0f, helper.playbackSpeed.value, 0.001f)
        assertEquals(1.5f, helper.cyclePlaybackSpeed(), 0.001f)
        assertEquals(2.0f, helper.cyclePlaybackSpeed(), 0.001f)
        assertEquals(1.0f, helper.cyclePlaybackSpeed(), 0.001f)

        helper.setPlaybackSpeed(1.48f)
        assertEquals(1.5f, helper.playbackSpeed.value, 0.001f)
        helper.stopAudio()
    }

    @Test
    fun globalBannerIsSingleSourceOfTruthAndChatHasVoiceAndSearchControls() {
        val inflater = LayoutInflater.from(themedContext())

        val mainBinding = ActivityMainBinding.inflate(inflater)
        assertNotNull(mainBinding.layoutNetworkBanner)
        assertNotNull(mainBinding.progressNetworkBanner)
        assertNotNull(mainBinding.textNetworkBanner)
        assertEquals(View.GONE, mainBinding.layoutNetworkBanner.visibility)

        val homeBinding = FragmentHomeBinding.inflate(inflater)
        assertNull(homeBinding.root.findViewById<View>(resourcesId("layout_home_network_banner")))

        val chatBinding = FragmentChatBinding.inflate(inflater)
        assertNull(chatBinding.root.findViewById<View>(resourcesId("layout_chat_network_banner")))
        assertNotNull(chatBinding.layoutChatSearchBar)
        assertEquals(View.GONE, chatBinding.layoutChatSearchBar.visibility)
        assertNotNull(chatBinding.etChatSearch)
        assertNotNull(chatBinding.btnChatSearchPrev)
        assertNotNull(chatBinding.btnChatSearchNext)
        assertNotNull(chatBinding.btnChatSearchClose)
        assertNotNull(chatBinding.layoutJumpToBottom)
        assertEquals(View.GONE, chatBinding.layoutJumpToBottom.visibility)
        assertNotNull(chatBinding.btnJumpToBottom)
        assertNotNull(chatBinding.badgeJumpUnreadCount)
        assertNotNull(chatBinding.waveformLiveRecording)
        assertNotNull(chatBinding.textSlideToCancel)
        assertNotNull(chatBinding.layoutRecordingLockPill)
        assertEquals(View.GONE, chatBinding.layoutRecordingLockPill.visibility)
    }

    private fun resourcesId(name: String): Int {
        val ctx = themedContext()
        return ctx.resources.getIdentifier(name, "id", ctx.packageName)
    }

    @Test
    fun unifiedReactionPill_removesOwnEmojiAndInspectsOthersEmoji() {
        val ctx = themedContext()
        val parent = FrameLayout(ctx)
        var removedEmoji: String? = null
        var inspectedEmoji: String? = null

        val adapter = ChatMessageAdapter(
            currentUserId = "me",
            onPlayVoice = {},
            onResolveUrl = { _, cb -> cb(null) },
            onReactionChipClick = { _, emoji -> removedEmoji = emoji },
            onReactionPillInspect = { _, _, emoji -> inspectedEmoji = emoji }
        )

        val msg = Message(
            id = "m-react",
            conversationId = "c1",
            senderId = "peer",
            type = "text",
            content = "Hello!",
            reactions = mapOf(
                "❤️" to mapOf("me" to true, "peer" to true),
                "😂" to mapOf("peer2" to true)
            ),
            createdAt = "2026-12-19T10:05:00Z"
        )
        adapter.submitList(listOf(msg))

        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0)
        val binding = ItemChatMessageBinding.bind(holder.itemView)

        assertEquals(View.VISIBLE, binding.layoutReactionsRow.visibility)
        assertNotNull("Unified pill container must have pill background", binding.layoutReactionsRow.background)
        assertEquals(2, binding.layoutReactionsRow.childCount)

        // Find each emoji chip inside the single unified pill
        val chips = (0 until binding.layoutReactionsRow.childCount)
            .map { binding.layoutReactionsRow.getChildAt(it) as TextView }
        val heartChip = chips.first { it.text.contains("❤️") }
        val laughChip = chips.first { it.text.contains("😂") }
        assertTrue("Grouped emoji count should render", heartChip.text.contains("2"))
        assertNull("Other-only emoji chip should be flat/borderless", laughChip.background)

        // Own reaction -> removes
        heartChip.performClick()
        assertEquals("❤️", removedEmoji)
        assertNull(inspectedEmoji)

        // Other-only reaction -> inspects (shows who reacted) instead of auto-reacting
        removedEmoji = null
        laughChip.performClick()
        assertEquals("😂", inspectedEmoji)
        assertNull(removedEmoji)
    }

    @Test
    fun openChatMotionEngine_swapsIconSafelyWhenDetached() {
        val iv = ImageView(themedContext())
        OpenChatMotionEngine.animateIconSwap(iv, R.drawable.ic_send_24)
        assertEquals(R.drawable.ic_send_24, iv.getTag(R.id.tag_motion_icon_res))
        OpenChatMotionEngine.animateIconSwap(iv, R.drawable.ic_mic_24)
        assertEquals(R.drawable.ic_mic_24, iv.getTag(R.id.tag_motion_icon_res))
    }

    @Test
    fun chatMessageAdapter_bindsUnreadDividerRetryAndVoiceSpeedControls() {
        val ctx = themedContext()
        val parent = FrameLayout(ctx)
        var retriedMessageId: String? = null
        var speedToggled = false

        val adapter = ChatMessageAdapter(
            currentUserId = "me",
            onPlayVoice = {},
            onResolveUrl = { _, cb -> cb(null) },
            onRetryMessage = { msg -> retriedMessageId = msg.id },
            onToggleVoiceSpeed = { speedToggled = true }
        )

        val failedOutgoing = Message(
            id = "m-failed",
            conversationId = "c1",
            senderId = "me",
            type = "text",
            content = "Unsent message",
            status = "failed",
            outboxStatus = "failed",
            createdAt = "2026-12-19T10:00:00Z"
        )
        val incomingUnread = Message(
            id = "m-unread",
            conversationId = "c1",
            senderId = "peer",
            type = "audio",
            content = "Voice note",
            mediaDurationSeconds = 12,
            status = "delivered",
            outboxStatus = "sent",
            createdAt = "2026-12-19T10:01:00Z"
        )

        adapter.updateUnreadDivider(firstUnreadId = "m-unread", count = 3)
        adapter.updatePlaybackState(playingId = "m-unread", progress = 0.5f, speed = 1.5f)
        adapter.submitList(listOf(failedOutgoing, incomingUnread))

        val failedHolder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(failedHolder, 0)
        val failedBinding = ItemChatMessageBinding.bind(failedHolder.itemView)
        assertEquals(View.GONE, failedBinding.textUnreadDivider.visibility)
        assertEquals(View.VISIBLE, failedBinding.btnRetryFailedMessage.visibility)
        failedBinding.btnRetryFailedMessage.performClick()
        assertEquals("m-failed", retriedMessageId)

        val voiceHolder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(voiceHolder, 1)
        val voiceBinding = ItemChatMessageBinding.bind(voiceHolder.itemView)
        assertEquals(View.VISIBLE, voiceBinding.textUnreadDivider.visibility)
        assertTrue(voiceBinding.textUnreadDivider.text.toString().contains("3 unread"))
        assertEquals(View.GONE, voiceBinding.btnRetryFailedMessage.visibility)
        assertEquals(View.VISIBLE, voiceBinding.layoutVoiceNote.visibility)
        assertEquals(0.5f, voiceBinding.waveformVoice.progress, 0.001f)
        assertEquals("1.5x", (voiceBinding.textVoiceSpeed as TextView).text.toString())
        voiceBinding.btnVoiceSpeed.performClick()
        assertTrue(speedToggled)
    }
}
