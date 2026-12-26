package com.msi.openchat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.privacy.DisappearingMessagesManager
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Message
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DisappearingMessagesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DisappearingMessagesManager.clearAllForTests(context)
        OpenChatDatabase.resetDatabase(context)
    }

    @After
    fun tearDown() {
        DisappearingMessagesManager.clearAllForTests(context)
        OpenChatDatabase.resetDatabase(context)
    }

    @Test
    fun `timer persistence normalization and label formatting work accurately`() {
        val convId = "direct_u1_u2"
        assertEquals(DisappearingMessagesManager.TIMER_OFF, DisappearingMessagesManager.getTimerSeconds(context, convId))

        DisappearingMessagesManager.setTimerSecondsLocal(context, convId, DisappearingMessagesManager.TIMER_24_HOURS)
        assertEquals(DisappearingMessagesManager.TIMER_24_HOURS, DisappearingMessagesManager.getTimerSeconds(context, convId))
        assertEquals("24h", DisappearingMessagesManager.formatShortLabel(DisappearingMessagesManager.TIMER_24_HOURS))
        assertEquals("7d", DisappearingMessagesManager.formatShortLabel(DisappearingMessagesManager.TIMER_7_DAYS))
        assertEquals("90d", DisappearingMessagesManager.formatShortLabel(DisappearingMessagesManager.TIMER_90_DAYS))
        assertEquals("", DisappearingMessagesManager.formatShortLabel(DisappearingMessagesManager.TIMER_OFF))

        // Unsupported duration falls back to OFF
        assertEquals(DisappearingMessagesManager.TIMER_OFF, DisappearingMessagesManager.normalizeTimerSeconds(12345L))

        DisappearingMessagesManager.setTimerSecondsLocal(context, convId, DisappearingMessagesManager.TIMER_OFF)
        assertEquals(DisappearingMessagesManager.TIMER_OFF, DisappearingMessagesManager.getTimerSeconds(context, convId))
    }

    @Test
    fun `computeExpiresAtMs and filterActive exclude expired messages cleanly`() {
        val baseMs = 1_700_000_000_000L
        assertEquals(0L, DisappearingMessagesManager.computeExpiresAtMs(0L, baseMs))
        assertEquals(
            baseMs + 86_400_000L,
            DisappearingMessagesManager.computeExpiresAtMs(DisappearingMessagesManager.TIMER_24_HOURS, baseMs)
        )

        val now = baseMs + 10_000L
        assertFalse(DisappearingMessagesManager.isExpired(0L, now))
        assertTrue(DisappearingMessagesManager.isExpired(now, now))
        assertTrue(DisappearingMessagesManager.isExpired(now - 1L, now))
        assertFalse(DisappearingMessagesManager.isExpired(now + 1_000L, now))

        val msgs = listOf(
            Message(id = "permanent", conversationId = "c1", senderId = "u1", content = "Keep"),
            Message(id = "expired", conversationId = "c1", senderId = "u1", content = "Gone", expiresAtMs = now - 500L),
            Message(id = "active", conversationId = "c1", senderId = "u1", content = "Later", expiresAtMs = now + 60_000L)
        )
        val active = DisappearingMessagesManager.filterActive(msgs, now)
        assertEquals(listOf("permanent", "active"), active.map { it.id })
    }

    @Test
    fun `JsonMessageDao deleteExpiredMessages removes only expired entries and preserves round-trip metadata`() = runBlocking {
        val db = OpenChatDatabase.getInstance(context, "u_test")
        val dao = db.messageDao()
        val now = 1_700_000_050_000L

        val permanent = MessageEntity(
            id = "m_perm",
            userId = "u_test",
            conversationId = "c_disappear",
            senderId = "u_test",
            content = "Forever",
            expiresAtMs = 0L,
            disappearingTimerSeconds = 0L,
            timestampMs = now - 10_000L
        )
        val expired = MessageEntity(
            id = "m_exp",
            userId = "u_test",
            conversationId = "c_disappear",
            senderId = "u_test",
            content = "Expired",
            expiresAtMs = now - 1_000L,
            disappearingTimerSeconds = DisappearingMessagesManager.TIMER_24_HOURS,
            timestampMs = now - 90_000_000L
        )
        val future = MessageEntity(
            id = "m_fut",
            userId = "u_test",
            conversationId = "c_disappear",
            senderId = "u_test",
            content = "Future",
            expiresAtMs = now + 86_400_000L,
            disappearingTimerSeconds = DisappearingMessagesManager.TIMER_24_HOURS,
            timestampMs = now - 1_000L
        )

        dao.insertMessages(listOf(permanent, expired, future))
        val deletedCount = dao.deleteExpiredMessages("c_disappear", now)
        assertEquals(1, deletedCount)

        val remaining = dao.getMessagesListForConversation("c_disappear")
        assertEquals(setOf("m_perm", "m_fut"), remaining.map { it.id }.toSet())

        val futureDomain = remaining.first { it.id == "m_fut" }.toDomain()
        assertEquals(now + 86_400_000L, futureDomain.expiresAtMs)
        assertEquals(DisappearingMessagesManager.TIMER_24_HOURS, futureDomain.disappearingTimerSeconds)

        val backToEntity = MessageEntity.fromDomain(futureDomain, userId = "u_test")
        assertEquals(futureDomain.expiresAtMs, backToEntity.expiresAtMs)
        assertEquals(futureDomain.disappearingTimerSeconds, backToEntity.disappearingTimerSeconds)
    }
}
