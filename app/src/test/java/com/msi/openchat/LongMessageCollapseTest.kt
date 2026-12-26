package com.msi.openchat

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.interaction.MessageActionOverlayPopup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LongMessageCollapseTest {

    private fun newAdapter(): ChatMessageAdapter = ChatMessageAdapter(
        currentUserId = "me",
        isDark = true,
        onPlayVoice = {},
        onResolveUrl = { _, cb -> cb(null) }
    )

    private fun bindMessage(
        adapter: ChatMessageAdapter,
        message: Message
    ): Pair<FrameLayout, ChatMessageAdapter.ChatMessageViewHolder> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.setTheme(R.style.Theme_MyApplication)
        val parent = FrameLayout(context)
        adapter.submitList(listOf(message))
        val holder = adapter.onCreateViewHolder(parent, 0)
        holder.bind(
            message = message,
            showDateSeparator = false,
            isPlaying = false,
            progress = 0f
        )
        return parent to holder
    }

    @Test
    fun exceedsLineLimit_handlesExactBoundaryOfFiveLines() {
        assertFalse(ChatMessageAdapter.exceedsLineLimit("Single line message"))
        assertFalse(ChatMessageAdapter.exceedsLineLimit("L1\nL2\nL3\nL4\nL5"))
        assertFalse(ChatMessageAdapter.exceedsLineLimit("L1\nL2\nL3\nL4\nL5\n\n"))
        assertTrue(ChatMessageAdapter.exceedsLineLimit("L1\nL2\nL3\nL4\nL5\nL6"))
        assertTrue(ChatMessageAdapter.exceedsLineLimit("A\nB\nC\nD\nE\nF\nG"))
    }

    @Test
    fun shortMessage_staysUncollapsed_andHidesSeeMoreToggle() {
        val adapter = newAdapter()
        val msg = Message(
            id = "m_short",
            conversationId = "c1",
            senderId = "other",
            type = "text",
            content = "Line 1\nLine 2\nLine 3\nLine 4\nLine 5",
            createdAt = "2026-12-25T10:00:00Z"
        )
        val (_, holder) = bindMessage(adapter, msg)
        val body = holder.itemView.findViewById<TextView>(R.id.textMessageBody)
        val toggle = holder.itemView.findViewById<TextView>(R.id.textReadMoreToggle)

        assertEquals(View.GONE, toggle.visibility)
        assertEquals(Int.MAX_VALUE, body.maxLines)
        assertNull(body.ellipsize)
    }

    @Test
    fun longMultiLineMessage_collapsesToFiveLines_andExpandsAndCollapsesOnToggle() {
        val adapter = newAdapter()
        val msg = Message(
            id = "m_long",
            conversationId = "c1",
            senderId = "other",
            type = "text",
            content = (1..12).joinToString("\n") { "Paragraph line $it with some content." },
            createdAt = "2026-12-25T10:01:00Z"
        )
        val (_, holder) = bindMessage(adapter, msg)
        val body = holder.itemView.findViewById<TextView>(R.id.textMessageBody)
        val toggle = holder.itemView.findViewById<TextView>(R.id.textReadMoreToggle)

        // Initially collapsed to 5 lines with "See more"
        assertEquals(View.VISIBLE, toggle.visibility)
        assertEquals("See more", toggle.text.toString())
        assertEquals(ChatMessageAdapter.MAX_COLLAPSED_LINES, body.maxLines)
        assertEquals(TextUtils.TruncateAt.END, body.ellipsize)

        // Expand state
        adapter.setMessageExpanded(msg.id, true)
        holder.bind(
            message = msg,
            showDateSeparator = false,
            isPlaying = false,
            progress = 0f,
            isExpanded = adapter.isMessageExpanded(msg.id)
        )
        assertTrue(adapter.isMessageExpanded(msg.id))
        assertEquals(View.VISIBLE, toggle.visibility)
        assertEquals("Show less", toggle.text.toString())
        assertEquals(Int.MAX_VALUE, body.maxLines)
        assertNull(body.ellipsize)

        // Collapse back
        adapter.setMessageExpanded(msg.id, false)
        holder.bind(
            message = msg,
            showDateSeparator = false,
            isPlaying = false,
            progress = 0f,
            isExpanded = adapter.isMessageExpanded(msg.id)
        )
        assertFalse(adapter.isMessageExpanded(msg.id))
        assertEquals(View.VISIBLE, toggle.visibility)
        assertEquals("See more", toggle.text.toString())
        assertEquals(ChatMessageAdapter.MAX_COLLAPSED_LINES, body.maxLines)
    }

    @Test
    fun deletedAndVoiceMessages_alwaysHideSeeMoreToggleAfterRecycling() {
        val adapter = newAdapter()
        val longMsg = Message(
            id = "m_recycle",
            conversationId = "c1",
            senderId = "other",
            type = "text",
            content = (1..10).joinToString("\n") { "Long line $it" },
            createdAt = "2026-12-25T10:02:00Z"
        )
        val (_, holder) = bindMessage(adapter, longMsg)
        val toggle = holder.itemView.findViewById<TextView>(R.id.textReadMoreToggle)
        assertEquals(View.VISIBLE, toggle.visibility)

        val deletedMsg = longMsg.copy(isDeletedForEveryone = true)
        holder.bind(message = deletedMsg, showDateSeparator = false, isPlaying = false, progress = 0f)
        assertEquals(View.GONE, toggle.visibility)

        holder.bind(message = longMsg, showDateSeparator = false, isPlaying = false, progress = 0f)
        assertEquals(View.VISIBLE, toggle.visibility)

        val voiceMsg = longMsg.copy(id = "m_voice", type = "voice", content = "Voice message")
        holder.bind(message = voiceMsg, showDateSeparator = false, isPlaying = false, progress = 0f)
        assertEquals(View.GONE, toggle.visibility)
    }

    @Test
    fun resolveReadMoreColor_guaranteesReadableContrastOnDarkAndLightBubbles() {
        val darkGreenBg = Color.parseColor("#005C4B")
        val sameDarkAccent = Color.parseColor("#005C4B")
        val pickedDark = ChatMessageAdapter.resolveReadMoreColor(
            bubbleBgColor = darkGreenBg,
            bubbleTextColor = Color.WHITE,
            accentColor = sameDarkAccent
        )
        assertTrue(ColorUtils.calculateContrast(pickedDark, darkGreenBg) >= 3.2)

        val lightBg = Color.parseColor("#E7FFDB")
        val faintLightAccent = Color.parseColor("#D8F5C9")
        val pickedLight = ChatMessageAdapter.resolveReadMoreColor(
            bubbleBgColor = lightBg,
            bubbleTextColor = Color.BLACK,
            accentColor = faintLightAccent
        )
        assertTrue(ColorUtils.calculateContrast(pickedLight, lightBg) >= 3.2)
    }

    @Test
    fun overlayPopup_capsTallBubblePreview_andKeepsPillAndMenuInsideSafeBounds() {
        val screenH = 2400
        val safeTop = 120
        val safeBottom = 2280
        val safeHeight = safeBottom - safeTop
        val pillH = 120
        val menuH = 600
        val gap = 20
        val hugeBubbleH = 2000

        val cappedH = MessageActionOverlayPopup.computeCappedPreviewHeight(
            bubbleHeight = hugeBubbleH,
            safeHeight = safeHeight,
            pillHeight = pillH,
            naturalMenuHeight = menuH,
            gapPx = gap,
            minPreviewHeight = 260,
            displayMode = MessageActionOverlayPopup.DisplayMode.BOTH
        )
        assertTrue("Tall bubble must be capped below safeHeight", cappedH < hugeBubbleH)
        assertTrue("Tall bubble cap should leave room for pill and menu", cappedH <= (safeHeight * 0.46f).toInt() + 1)

        val placement = MessageActionOverlayPopup.computeMenuPlacement(
            screenHeight = screenH,
            safeTop = safeTop,
            safeBottom = safeBottom,
            bubbleTop = 40, // scrolled partially past toolbar
            bubbleBottom = 40 + cappedH,
            pillHeight = pillH,
            naturalMenuHeight = menuH,
            gapPx = gap,
            displayMode = MessageActionOverlayPopup.DisplayMode.BOTH
        )

        assertTrue("Reaction pill must stay below safeTop", placement.pillTop >= safeTop)
        assertTrue(
            "Reaction pill must finish strictly above preview bubble",
            placement.pillTop + pillH <= placement.adjustedBubbleTop - gap
        )
        assertTrue(
            "Action menu must start strictly below preview bubble",
            placement.menuTop >= placement.adjustedBubbleTop + cappedH + gap
        )
        assertTrue(
            "Action menu must fit inside safeBottom",
            placement.menuTop + placement.menuHeight <= safeBottom
        )
    }
}
