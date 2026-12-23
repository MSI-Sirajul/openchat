package com.msi.openchat

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.calls.CallEventFormatter
import com.msi.openchat.feature.calls.CallEventFormatter.CallEventState
import com.msi.openchat.feature.chat.interaction.MessageAction
import com.msi.openchat.feature.chat.interaction.MessageInteractionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePillAndChatCallHistoryTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun classifyState_distinguishesAllCallStatesWithoutConflation() {
        val me = "user_me"
        val peer = "user_peer"

        val nowMs = System.currentTimeMillis()
        val recentStart = (nowMs - 65_000L).toString()
        val outgoingRinging = CallSession(id = "aud_1", callerId = me, receiverId = peer, callType = "audio", status = "calling", startedAt = recentStart)
        val incomingRinging = CallSession(id = "aud_2", callerId = peer, receiverId = me, callType = "audio", status = "ringing", startedAt = recentStart)
        val ongoing = CallSession(id = "vid_3", callerId = me, receiverId = peer, callType = "video", status = "connected", startedAt = recentStart, connectedAt = (nowMs - 60_000L).toString())
        val completed = CallSession(id = "aud_4", callerId = me, receiverId = peer, callType = "audio", status = "ended", connectedAt = "1700000001000", durationSeconds = 135)
        val missed = CallSession(id = "vid_5", callerId = peer, receiverId = me, callType = "video", status = "missed")
        val missedFromEndedReason = CallSession(id = "aud_6", callerId = peer, receiverId = me, callType = "audio", status = "ended", endReason = "No answer")
        val declined = CallSession(id = "aud_7", callerId = peer, receiverId = me, callType = "audio", status = "declined")
        val busy = CallSession(id = "vid_8", callerId = me, receiverId = peer, callType = "video", status = "busy")
        val cancelled = CallSession(id = "aud_9", callerId = me, receiverId = peer, callType = "audio", status = "ended", endReason = "Call cancelled by caller")
        val failed = CallSession(id = "vid_10", callerId = me, receiverId = peer, callType = "video", status = "failed")

        assertEquals(CallEventState.ACTIVE_OUTGOING, CallEventFormatter.classifyState(outgoingRinging, me))
        assertEquals(CallEventState.ACTIVE_INCOMING, CallEventFormatter.classifyState(incomingRinging, me))
        assertEquals(CallEventState.ONGOING, CallEventFormatter.classifyState(ongoing, me))
        assertEquals(CallEventState.COMPLETED, CallEventFormatter.classifyState(completed, me))
        assertEquals(CallEventState.MISSED, CallEventFormatter.classifyState(missed, me))
        assertEquals(CallEventState.MISSED, CallEventFormatter.classifyState(missedFromEndedReason, me))
        assertEquals(CallEventState.DECLINED, CallEventFormatter.classifyState(declined, me))
        assertEquals(CallEventState.BUSY, CallEventFormatter.classifyState(busy, me))
        assertEquals(CallEventState.CANCELLED, CallEventFormatter.classifyState(cancelled, me))
        assertEquals(CallEventState.FAILED, CallEventFormatter.classifyState(failed, me))

        assertTrue(CallEventFormatter.isActive(outgoingRinging, me))
        assertTrue(CallEventFormatter.isActive(incomingRinging, me))
        assertTrue(CallEventFormatter.isActive(ongoing, me))
        assertFalse(CallEventFormatter.isActive(completed, me))
        assertFalse(CallEventFormatter.isActive(missed, me))
        assertFalse(CallEventFormatter.isActive(declined, me))
        assertFalse(CallEventFormatter.isActive(busy, me))
        assertFalse(CallEventFormatter.isActive(cancelled, me))
    }

    @Test
    fun formatDurationAndDeterministicMapping_preventsDuplicateIds() {
        assertEquals("45s", CallEventFormatter.formatDurationCompact(45))
        assertEquals("2m 15s", CallEventFormatter.formatDurationCompact(135))
        assertEquals("1h 04m 10s", CallEventFormatter.formatDurationCompact(3850))

        val session = CallSession(
            id = "aud_abc123",
            callerId = "u1",
            receiverId = "u2",
            callType = "audio",
            status = "ended",
            startedAt = "1700000000000",
            connectedAt = "1700000005000",
            durationSeconds = 95
        )
        val msg1 = CallEventFormatter.toCallMessage(session, "direct_u1_u2")
        val msg2 = CallEventFormatter.toCallMessage(session.copy(durationSeconds = 120), "direct_u1_u2")

        assertEquals("call_aud_abc123", msg1.id)
        assertEquals(msg1.id, msg2.id)
        assertEquals(CallEventFormatter.MESSAGE_TYPE_CALL_EVENT, msg1.type)
        assertEquals("u1", msg1.senderId)
        assertEquals(1700000000000L, msg1.serverTimestampMs)
        assertFalse(ChatMessageAdapter.DiffCallback.areContentsTheSame(msg1, msg2))
        assertTrue(ChatMessageAdapter.DiffCallback.areItemsTheSame(msg1, msg2))
    }

    @Test
    fun messageInteractionPolicy_exposesOnlyCallActionsForCallEvents() {
        val call = CallSession(id = "vid_77", callerId = "u1", receiverId = "u2", callType = "video", status = "missed")
        val callMsg = CallEventFormatter.toCallMessage(call, "direct_u1_u2")

        assertFalse(MessageInteractionPolicy.canReact(callMsg))
        assertFalse(MessageInteractionPolicy.canReply(callMsg))
        assertFalse(MessageInteractionPolicy.canForward(callMsg))
        assertFalse(MessageInteractionPolicy.canEdit(callMsg, "u1"))
        assertFalse(MessageInteractionPolicy.canDeleteForEveryone(callMsg, "u1"))
        assertFalse(MessageInteractionPolicy.canTranslate(callMsg))
        assertFalse(MessageInteractionPolicy.canSpeak(callMsg))
        assertTrue(MessageInteractionPolicy.canCopy(callMsg))

        val expected = listOf(
            MessageAction.CALL_BACK,
            MessageAction.VIDEO_CALL,
            MessageAction.CALL_DETAILS,
            MessageAction.COPY,
            MessageAction.DELETE_FOR_ME
        )
        assertEquals(expected, MessageInteractionPolicy.primaryActions(callMsg, "u1", isStarred = false))
        assertEquals(expected, MessageInteractionPolicy.completeActions(callMsg, "u1", isStarred = false))
    }

    @Test
    fun chatMessageAdapter_bindsActiveAndMissedCallEventsAndRecyclesCleanly() {
        val me = "u1"
        val peer = "u2"
        val nowMs = System.currentTimeMillis()
        val ongoing = CallEventFormatter.toCallMessage(
            CallSession(
                id = "vid_live",
                callerId = me,
                receiverId = peer,
                callType = "video",
                status = "connected",
                startedAt = (nowMs - 70_000L).toString(),
                connectedAt = (nowMs - 65_000L).toString(),
                durationSeconds = 65
            ),
            "direct_u1_u2"
        )
        val missed = CallEventFormatter.toCallMessage(
            CallSession(
                id = "aud_missed",
                callerId = peer,
                receiverId = me,
                callType = "audio",
                status = "missed",
                startedAt = "1700000100000"
            ),
            "direct_u1_u2"
        )
        val textMsg = Message(
            id = "msg_1",
            conversationId = "direct_u1_u2",
            senderId = me,
            type = "text",
            content = "Hey there!",
            createdAt = "2026-12-19T12:00:00Z"
        )

        val adapter = ChatMessageAdapter(
            currentUserId = me,
            onPlayVoice = {},
            onResolveUrl = { _, _ -> }
        )
        adapter.submitList(listOf(ongoing, missed, textMsg))

        val parent = FrameLayout(context)
        val holder = adapter.onCreateViewHolder(parent, 0)

        // Bind ongoing video call
        adapter.onBindViewHolder(holder, 0)
        val callRow = holder.itemView.findViewById<View>(R.id.layoutCallEvent)
        val titleTv = holder.itemView.findViewById<TextView>(R.id.textCallEventTitle)
        val subTv = holder.itemView.findViewById<TextView>(R.id.textCallEventSubtitle)
        val liveDot = holder.itemView.findViewById<View>(R.id.viewCallEventLiveDot)
        val actionHint = holder.itemView.findViewById<ImageView>(R.id.imageCallEventActionHint)
        val bodyTv = holder.itemView.findViewById<TextView>(R.id.textMessageBody)
        val statusIcon = holder.itemView.findViewById<View>(R.id.imageMessageStatus)

        assertNotNull(callRow)
        assertEquals(View.VISIBLE, callRow.visibility)
        assertEquals(View.GONE, bodyTv.visibility)
        assertEquals(View.GONE, statusIcon.visibility)
        assertEquals(View.VISIBLE, liveDot.visibility)
        assertEquals(View.VISIBLE, actionHint.visibility)
        assertTrue(titleTv.text.toString().contains("Ongoing", ignoreCase = true))
        assertTrue(subTv.text.toString().contains("1m 5s"))

        // Bind missed audio call
        adapter.onBindViewHolder(holder, 1)
        assertEquals(View.VISIBLE, callRow.visibility)
        assertEquals(View.GONE, liveDot.visibility)
        assertEquals(View.GONE, actionHint.visibility)
        assertTrue(titleTv.text.toString().contains("Missed", ignoreCase = true))
        assertEquals(context.getString(R.string.chat_call_status_missed), subTv.text.toString())

        // Recycle into normal text message -> call row MUST be hidden
        adapter.onBindViewHolder(holder, 2)
        assertEquals(View.GONE, callRow.visibility)
        assertEquals(View.VISIBLE, bodyTv.visibility)
        assertEquals("Hey there!", bodyTv.text.toString())
    }

    @Test
    fun staleGhostCall_isNeverClassifiedAsActiveOrRinging() {
        val me = "user_me"
        val peer = "user_peer"
        val nowMs = 1_700_000_200_000L
        val twoMinutesAgo = (nowMs - 120_000L).toString()
        val tenSecondsAgo = (nowMs - 10_000L).toString()

        val staleOutgoing = CallSession(
            id = "aud_stale_out",
            callerId = me,
            receiverId = peer,
            callType = "audio",
            status = "calling",
            startedAt = twoMinutesAgo
        )
        val staleIncoming = CallSession(
            id = "vid_stale_in",
            callerId = peer,
            receiverId = me,
            callType = "video",
            status = "ringing",
            startedAt = twoMinutesAgo
        )
        val freshOutgoing = CallSession(
            id = "aud_fresh_out",
            callerId = me,
            receiverId = peer,
            callType = "audio",
            status = "calling",
            startedAt = tenSecondsAgo
        )
        val staleOngoing = CallSession(
            id = "vid_stale_conn",
            callerId = me,
            receiverId = peer,
            callType = "video",
            status = "connected",
            startedAt = (nowMs - 5 * 60 * 60 * 1000L).toString()
        )

        assertEquals(
            CallEventState.CANCELLED,
            CallEventFormatter.classifyState(staleOutgoing, me, nowMs, isCurrentlyLive = false)
        )
        assertFalse(CallEventFormatter.isActive(staleOutgoing, me, nowMs, isCurrentlyLive = false))

        assertEquals(
            CallEventState.MISSED,
            CallEventFormatter.classifyState(staleIncoming, me, nowMs, isCurrentlyLive = false)
        )
        assertFalse(CallEventFormatter.isActive(staleIncoming, me, nowMs, isCurrentlyLive = false))

        assertEquals(
            CallEventState.ACTIVE_OUTGOING,
            CallEventFormatter.classifyState(freshOutgoing, me, nowMs, isCurrentlyLive = false)
        )
        assertTrue(CallEventFormatter.isActive(freshOutgoing, me, nowMs, isCurrentlyLive = false))

        assertFalse(CallEventFormatter.isActive(staleOngoing, me, nowMs, isCurrentlyLive = false))
    }
}
