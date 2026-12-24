package com.msi.openchat

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.tabs.TabLayout
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.Message
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.chat.media.SharedMediaExtractor
import com.msi.openchat.feature.chat.media.SharedMediaGalleryActivity
import com.msi.openchat.feature.home.ChatListFilter
import com.msi.openchat.feature.home.ConversationLocalStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class HomeFiltersAndMediaGalleryTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        ConversationLocalStateStore.resetCacheForTests()
        context.getSharedPreferences("openchat_conv_local_state_user_test", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun makeConv(
        id: String,
        name: String,
        lastText: String,
        lastAt: String,
        unread: Int = 0
    ): Conversation = Conversation(
        id = id,
        participant1Id = "me",
        participant2Id = "peer_$id",
        lastMessageText = lastText,
        lastMessageAt = lastAt,
        unreadCount = unread,
        otherUser = Profile(id = "peer_$id", displayName = name, name = name)
    )

    @Test
    fun `pin and manual unread state persist and toggle per user`() {
        val store = ConversationLocalStateStore.forUser(context, "user_test")
        assertFalse(store.isPinned("c1"))
        assertTrue(store.togglePinned("c1", timestampMs = 100L))
        assertTrue(store.isPinned("c1"))
        assertEquals(100L, store.getPinnedMap()["c1"])

        store.setPinned("c2", true, timestampMs = 200L)
        assertEquals(setOf("c1", "c2"), store.getPinnedIds())

        store.setPinnedBatch(listOf("c1", "c2"), pinned = false)
        assertTrue(store.getPinnedIds().isEmpty())

        store.setMarkedUnread("c3", true)
        assertTrue(store.isMarkedUnread("c3"))
        store.setMarkedUnread("c3", false)
        assertFalse(store.isMarkedUnread("c3"))
    }

    @Test
    fun `filterAndSortConversations pins newest first and respects filters and redaction`() {
        val c1 = makeConv("c1", "Alice", "secret project", "2026-12-23T10:00:00Z", unread = 0)
        val c2 = makeConv("c2", "Bob", "hello there", "2026-12-23T11:00:00Z", unread = 2)
        val c3 = makeConv("c3", "Charlie", "meeting notes", "2026-12-23T09:00:00Z", unread = 0)
        val c4 = makeConv("c4", "Dana", "muted update", "2026-12-23T12:00:00Z", unread = 0)
        val all = listOf(c1, c2, c3, c4)

        val pinnedMap = mapOf("c1" to 1000L, "c3" to 2000L)
        val manualUnread = setOf("c4")
        val mutedIds = setOf("c4")

        val allSorted = ConversationLocalStateStore.filterAndSortConversations(
            conversations = all,
            pinnedMap = pinnedMap,
            markedUnreadIds = manualUnread,
            mutedIds = mutedIds,
            filter = ChatListFilter.ALL,
            searchQuery = ""
        )
        assertEquals(listOf("c3", "c1", "c4", "c2"), allSorted.map { it.id })

        val unreadOnly = ConversationLocalStateStore.filterAndSortConversations(
            conversations = all,
            pinnedMap = pinnedMap,
            markedUnreadIds = manualUnread,
            mutedIds = mutedIds,
            filter = ChatListFilter.UNREAD,
            searchQuery = ""
        )
        assertEquals(setOf("c2", "c4"), unreadOnly.map { it.id }.toSet())

        val pinnedOnly = ConversationLocalStateStore.filterAndSortConversations(
            conversations = all,
            pinnedMap = pinnedMap,
            markedUnreadIds = manualUnread,
            mutedIds = mutedIds,
            filter = ChatListFilter.PINNED,
            searchQuery = ""
        )
        assertEquals(listOf("c3", "c1"), pinnedOnly.map { it.id })

        val mutedOnly = ConversationLocalStateStore.filterAndSortConversations(
            conversations = all,
            pinnedMap = pinnedMap,
            markedUnreadIds = manualUnread,
            mutedIds = mutedIds,
            filter = ChatListFilter.MUTED,
            searchQuery = ""
        )
        assertEquals(listOf("c4"), mutedOnly.map { it.id })

        val redactedSearch = ConversationLocalStateStore.filterAndSortConversations(
            conversations = all,
            pinnedMap = emptyMap(),
            markedUnreadIds = emptySet(),
            mutedIds = emptySet(),
            filter = ChatListFilter.ALL,
            searchQuery = "secret",
            isPreviewRedacted = { it == "c1" }
        )
        assertTrue(redactedSearch.isEmpty())
    }

    @Test
    fun `SharedMediaExtractor categorizes media links files and excludes hidden or deleted`() {
        val messages = listOf(
            Message(
                id = "m_img",
                conversationId = "conv_1",
                senderId = "u1",
                type = "image",
                mediaUrl = "https://example.com/photo.jpg",
                serverTimestampMs = 1000L
            ),
            Message(
                id = "m_vid",
                conversationId = "conv_1",
                senderId = "u1",
                type = "video",
                mediaUrl = "https://example.com/clip.mp4",
                mediaDurationSeconds = 75,
                serverTimestampMs = 2000L
            ),
            Message(
                id = "m_link",
                conversationId = "conv_1",
                senderId = "u2",
                type = "text",
                content = "Check https://developer.android.com/guide and skip http://127.0.0.1/admin",
                serverTimestampMs = 3000L
            ),
            Message(
                id = "m_file",
                conversationId = "conv_1",
                senderId = "u1",
                type = "file",
                content = "report_q4.pdf",
                mediaUrl = "https://example.com/report_q4.pdf",
                mediaFileSize = 2_621_440L,
                serverTimestampMs = 4000L
            ),
            Message(
                id = "m_deleted",
                conversationId = "conv_1",
                senderId = "u1",
                type = "image",
                mediaUrl = "https://example.com/deleted.jpg",
                isDeletedForEveryone = true,
                serverTimestampMs = 5000L
            ),
            Message(
                id = "m_hidden",
                conversationId = "conv_1",
                senderId = "u1",
                type = "file",
                content = "hidden.docx",
                mediaUrl = "https://example.com/hidden.docx",
                serverTimestampMs = 6000L
            )
        )

        val content = SharedMediaExtractor.extract(messages, hiddenMessageIds = setOf("m_hidden"))
        assertEquals(listOf("m_vid", "m_img"), content.mediaItems.map { it.id })
        assertEquals(listOf("https://developer.android.com/guide"), content.linkItems.map { it.url })
        assertEquals("developer.android.com", content.linkItems.first().domain)
        assertEquals(listOf("m_file"), content.fileItems.map { it.id })
        assertEquals(4, content.totalCount)

        assertEquals("PDF", SharedMediaExtractor.formatFileExtension("report_q4.pdf"))
        assertEquals("FILE", SharedMediaExtractor.formatFileExtension("noextension"))
        assertEquals("2.5 MB", SharedMediaExtractor.formatFileSize(2_621_440L))
        assertEquals("1:15", SharedMediaExtractor.formatDuration(75))
    }

    @Test
    fun `SharedMediaGalleryActivity renders all three tabs cleanly`() {
        val intent = SharedMediaGalleryActivity.createIntent(
            context = context,
            conversationId = "conv_gallery_test",
            contactName = "Alex"
        )
        val controller = Robolectric.buildActivity(SharedMediaGalleryActivity::class.java, intent)
        val activity = controller.create().start().resume().get()
        val tabs = activity.findViewById<TabLayout>(com.example.R.id.tabsGallery)
        assertEquals(3, tabs.tabCount)
        tabs.getTabAt(SharedMediaGalleryActivity.TAB_LINKS)?.select()
        tabs.getTabAt(SharedMediaGalleryActivity.TAB_FILES)?.select()
        tabs.getTabAt(SharedMediaGalleryActivity.TAB_MEDIA)?.select()
        controller.pause().stop().destroy()
    }
}
