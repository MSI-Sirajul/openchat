package com.msi.openchat

import android.content.Context
import android.view.LayoutInflater
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.msi.openchat.core.emoji.EmojiCategoryId
import com.msi.openchat.core.emoji.EmojiDatasetParser
import com.msi.openchat.core.emoji.EmojiPickerItem
import com.msi.openchat.core.emoji.EmojiRepository
import com.msi.openchat.core.emoji.EmojiStatus
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.interaction.ReactionCatalog
import com.msi.openchat.feature.chat.interaction.ReactionManager
import com.msi.openchat.feature.emoji.EmojiCategoryTabAdapter
import com.msi.openchat.feature.emoji.EmojiGridAdapter
import com.msi.openchat.feature.emoji.EmojiPickerSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmojiAndReactionSystemTest {

    private lateinit var context: Context
    private lateinit var repository: EmojiRepository
    private lateinit var prefsName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefsName = "emoji_test_prefs_${UUID.randomUUID()}"
        repository = EmojiRepository(context = context, prefsName = prefsName)
    }

    private fun openEmojiTestStream() =
        listOf(
            File("src/main/assets/emoji-test.txt"),
            File("app/src/main/assets/emoji-test.txt"),
            File("../app/src/main/assets/emoji-test.txt")
        ).firstOrNull { it.exists() && it.isFile }?.inputStream()
            ?: context.assets.open("emoji-test.txt")

    @Test
    fun parser_readsFullUnicode18DatasetWithAllGroupsVariantsAndSequences() {
        val dataset = openEmojiTestStream().use { EmojiDatasetParser.parse(it) }

        // 1. Official Unicode Emoji 18.0 header
        assertEquals("18.0", dataset.unicodeVersion)

        // 2. All 10 official Unicode groups exist
        val groupIds = dataset.categories.map { it.id }.toSet()
        assertEquals(EmojiCategoryId.unicodeOrder.toSet(), groupIds)

        // 3. Complete fully-qualified + component set loaded (3963 + 9 = 3972)
        assertTrue("Expected >= 3900 emojis, got ${dataset.allEntries.size}", dataset.allEntries.size >= 3900)
        assertTrue("Expected component entries", dataset.allEntries.any { it.status == EmojiStatus.COMPONENT })

        // 4. Unicode 18.0 new emoji present (🫫 cracking face)
        val cracking = dataset.entryByEmoji["\uD83E\uDEEB"]
        assertNotNull("Expected Unicode 18.0 cracking face", cracking)
        assertEquals("E18.0", cracking!!.version)
        assertTrue(cracking.name.contains("cracking face", ignoreCase = true))

        // 5. Flags, families, professions, gender variations, ZWJ sequences present
        assertTrue("Flags missing", dataset.allEntries.any { it.isFlag && it.subgroup == "country-flag" })
        assertTrue("Subdivision flags missing", dataset.allEntries.any { it.isFlag && it.subgroup == "subdivision-flag" })
        assertTrue("Family combinations missing", dataset.allEntries.any { it.subgroup == "family" })
        assertTrue("Professions missing", dataset.allEntries.any { it.subgroup == "person-role" })
        assertTrue("Gender variations missing", dataset.allEntries.any { it.isGenderVariant })
        assertTrue("ZWJ sequences missing", dataset.allEntries.any { it.isZwjSequence })

        // 6. Skin-tone variations linked cleanly to base emoji (e.g. waving hand 👋 -> 5 variants)
        val waveVariants = dataset.skinToneVariantsByBase["👋"]
        assertNotNull("Expected skin-tone variants for 👋", waveVariants)
        assertEquals(5, waveVariants!!.size)
        assertTrue(waveVariants.all { it.isSkinToneVariant && it.baseEmoji == "👋" })
    }

    @Test
    fun repository_supportsMultiTokenSearchSkinTonesCanonicalizationAndRecentHistory() = runBlocking {
        val dataset = openEmojiTestStream().use { EmojiDatasetParser.parse(it) }

        // Multi-token search across categories, flags, families, professions, and skin tones
        val crackingResults = repository.searchInDataset(dataset, "cracking face")
        assertTrue(crackingResults.any { it.emoji == "\uD83E\uDEEB" })

        val familyResults = repository.searchInDataset(dataset, "family")
        assertTrue(familyResults.isNotEmpty())

        val flagResults = repository.searchInDataset(dataset, "bangladesh")
        assertTrue(flagResults.any { it.isFlag })

        val doctorResults = repository.searchInDataset(dataset, "health worker")
        assertTrue(doctorResults.isNotEmpty())

        val skinResults = repository.searchInDataset(dataset, "waving dark skin")
        assertTrue(skinResults.any { it.isSkinToneVariant && it.baseEmoji == "👋" })

        // Canonicalization maps minimally-qualified / unqualified heart -> fully-qualified ❤️
        assertEquals("❤️", repository.canonicalize("❤", dataset))

        // Recently used: MRU order, deduplication, persistence, and max cap
        repository.clearRecentEmojis()
        repository.recordRecentEmoji("😂")
        repository.recordRecentEmoji("🔥")
        repository.recordRecentEmoji("🎉")
        repository.recordRecentEmoji("😂") // move back to front
        assertEquals(listOf("😂", "🎉", "🔥"), repository.getRecentEmojis())

        val reloaded = EmojiRepository(context = context, prefsName = prefsName)
        assertEquals(listOf("😂", "🎉", "🔥"), reloaded.getRecentEmojis())

        for (i in 1..60) {
            repository.recordRecentEmoji("e_$i")
        }
        assertEquals(EmojiRepository.MAX_RECENT_EMOJIS, repository.getRecentEmojis().size)
        assertEquals("e_60", repository.getRecentEmojis().first())
    }

    @Test
    fun reactionManager_strictlyEnforcesOneUserOneReactionPerMessage() {
        // 1. User A adds ❤️
        val r1 = ReactionManager.applyOneReactionPerUser(emptyMap(), "❤️", "alice")
        assertEquals(ReactionManager.ReactionAction.ADDED, r1.action)
        assertEquals("❤️", r1.activeEmoji)
        assertEquals(mapOf("❤️" to mapOf("alice" to true)), r1.reactions)

        // 2. User A selects 🔥 -> completely replaces ❤️ (NEVER duplicates!)
        val r2 = ReactionManager.applyOneReactionPerUser(r1.reactions, "🔥", "alice")
        assertEquals(ReactionManager.ReactionAction.REPLACED, r2.action)
        assertEquals("❤️", r2.previousEmoji)
        assertEquals("🔥", r2.activeEmoji)
        assertFalse("Old emoji bucket must be removed", r2.reactions.containsKey("❤️"))
        assertEquals(mapOf("🔥" to mapOf("alice" to true)), r2.reactions)

        // 3. User B reacts ❤️ independently; User C reacts 🔥 independently
        val r3 = ReactionManager.applyOneReactionPerUser(r2.reactions, "❤️", "bob").reactions
        val r4 = ReactionManager.applyOneReactionPerUser(r3, "🔥", "charlie").reactions
        assertEquals(2, r4["🔥"]?.size)
        assertEquals(1, r4["❤️"]?.size)

        // 4. User A switches from 🔥 to ❤️ (joins Bob; Charlie keeps 🔥)
        val r5 = ReactionManager.applyOneReactionPerUser(r4, "❤️", "alice")
        assertEquals(ReactionManager.ReactionAction.REPLACED, r5.action)
        assertEquals(2, r5.reactions["❤️"]?.size)
        assertEquals(1, r5.reactions["🔥"]?.size)
        assertEquals(setOf("alice", "bob"), r5.reactions["❤️"]?.keys)
        assertEquals(setOf("charlie"), r5.reactions["🔥"]?.keys)

        // 5. User A selects ❤️ again -> removes User A's reaction completely
        val r6 = ReactionManager.applyOneReactionPerUser(r5.reactions, "❤️", "alice")
        assertEquals(ReactionManager.ReactionAction.REMOVED, r6.action)
        assertNull(r6.activeEmoji)
        assertEquals(1, r6.reactions["❤️"]?.size)
        assertEquals(setOf("bob"), r6.reactions["❤️"]?.keys)

        // 6. Legacy duplicate reaction map is automatically deduplicated to 1 reaction per user
        val corruptedLegacy = mapOf(
            "❤️" to mapOf("alice" to true, "bob" to true),
            "😂" to mapOf("alice" to true),
            "👍" to mapOf("alice" to true)
        )
        val msg = Message(
            id = "m1",
            conversationId = "direct_alice_bob",
            senderId = "bob",
            type = "text",
            content = "Hello",
            reactions = corruptedLegacy
        )
        assertEquals(2, msg.totalReactions())
        assertEquals(1, msg.userReactedEmojis("alice").size)
        val chips = ReactionManager.buildReactionChips(corruptedLegacy, "alice")
        assertEquals(2, chips.sumOf { it.count })
        assertEquals(1, chips.count { it.reactedByCurrentUser })
    }

    @Test
    fun reactionCatalog_andXmlEmojiPicker_workEndToEnd() {
        val dataset = openEmojiTestStream().use { EmojiDatasetParser.parse(it) }
        assertTrue(ReactionCatalog.tabOrder.contains(EmojiCategoryId.RECENT))
        assertTrue(ReactionCatalog.tabOrder.containsAll(EmojiCategoryId.unicodeOrder))
        assertEquals(6, ReactionCatalog.quickEmojis.size)

        // Verify native XML layout inflates cleanly with RecyclerViews (no Compose / WebView)
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(
            context,
            com.google.android.material.R.style.Theme_Material3_DayNight_NoActionBar
        )
        val sheetView = LayoutInflater.from(themedContext).inflate(R.layout.sheet_emoji_picker, null)
        assertNotNull(sheetView.findViewById<RecyclerView>(R.id.recyclerEmojiCategoryTabs))
        assertNotNull(sheetView.findViewById<RecyclerView>(R.id.recyclerEmojiGrid))

        // Verify grid items include Recent + all 10 categories + active reaction highlight
        repository.clearRecentEmojis()
        repository.recordRecentEmoji("❤️")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val picker = EmojiPickerSheet(
            context = context,
            scope = scope,
            repository = repository,
            mode = EmojiPickerSheet.Mode.REACTION,
            selectedReactionEmoji = "❤️",
            onEmojiSelected = {}
        )
        val (baseItems, anchors) = picker.buildFullCatalogItems(dataset, includeSkinToneVariants = false)
        assertTrue(anchors.containsKey(EmojiCategoryId.RECENT))
        EmojiCategoryId.unicodeOrder.forEach { catId ->
            assertTrue("Missing anchor for $catId", anchors.containsKey(catId))
        }
        assertTrue(baseItems.any { it is EmojiPickerItem.EmojiCell && it.isSelectedReaction && it.entry.emoji == "❤️" })

        val (allToneItems, _) = picker.buildFullCatalogItems(dataset, includeSkinToneVariants = true)
        assertTrue(
            "All-tones mode must expose significantly more emoji cells",
            allToneItems.count { it is EmojiPickerItem.EmojiCell } > baseItems.count { it is EmojiPickerItem.EmojiCell }
        )

        // Verify tab icons exist for every category
        ReactionCatalog.tabOrder.forEach { catId ->
            assertTrue(EmojiCategoryTabAdapter.iconFor(catId) != 0)
        }

        // Verify full-span header lookup
        val adapter = EmojiGridAdapter(0, 0, 0, {}, { _, _ -> false })
        adapter.submitList(baseItems.take(20))
        assertTrue(adapter.isFullSpan(0))
        val firstEmojiIdx = baseItems.take(20).indexOfFirst { it is EmojiPickerItem.EmojiCell }
        assertTrue(firstEmojiIdx > 0)
        assertFalse(adapter.isFullSpan(firstEmojiIdx))
    }
}
