package com.msi.openchat

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.ItemChatConversationBinding
import com.msi.openchat.core.emoji.EmojiCategoryId
import com.msi.openchat.core.emoji.EmojiDatasetParser
import com.msi.openchat.core.emoji.EmojiPickerItem
import com.msi.openchat.core.emoji.EmojiRepository
import com.msi.openchat.core.ui.adapter.ConversationAdapter
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.chat.interaction.MessageActionOverlayPopup
import com.msi.openchat.feature.chat.interaction.ReactionCatalog
import com.msi.openchat.feature.emoji.EmojiCategoryTabAdapter
import com.msi.openchat.feature.emoji.EmojiPickerSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
class ChatUiAndInteractionsPolishTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        themedContext = ContextThemeWrapper(
            context,
            com.google.android.material.R.style.Theme_Material3_DayNight_NoActionBar
        )
    }

    @Test
    fun messageActionMenu_keepsBubbleCenteredWithZeroOverlap_andFlipsOrderForBottomMessages() {
        val screenH = 2400
        val safeTop = 120
        val safeBottom = 2280
        val pillH = 120
        val menuH = 600
        val gap = 20

        // Upper/middle message: [Reaction Pill] -> gap -> [Bubble] -> gap -> [Action Menu]
        val midBubbleH = 140
        val mid = MessageActionOverlayPopup.computeMenuPlacement(
            screenHeight = screenH,
            safeTop = safeTop,
            safeBottom = safeBottom,
            bubbleTop = 900,
            bubbleBottom = 900 + midBubbleH,
            pillHeight = pillH,
            naturalMenuHeight = menuH,
            gapPx = gap,
            displayMode = MessageActionOverlayPopup.DisplayMode.BOTH
        )
        assertFalse("Middle message menu should stay below bubble", mid.menuPlacedAbove)
        assertFalse("Middle message pill should stay above bubble", mid.pillPlacedBelow)
        assertEquals(900, mid.adjustedBubbleTop)
        assertTrue(
            "Reaction pill must finish strictly above bubble",
            mid.pillTop + pillH <= mid.adjustedBubbleTop - gap
        )
        assertTrue(
            "Action menu must start strictly below bubble",
            mid.menuTop >= mid.adjustedBubbleTop + midBubbleH + gap
        )
        assertEquals(menuH, mid.menuHeight)

        // Bottom message (very close to composer/bottom edge):
        // Exact opposite order: [Action Menu] -> gap -> [Bubble] -> gap -> [Reaction Pill]
        val bottomBubbleH = 150
        val bottom = MessageActionOverlayPopup.computeMenuPlacement(
            screenHeight = screenH,
            safeTop = safeTop,
            safeBottom = safeBottom,
            bubbleTop = 2100,
            bubbleBottom = 2100 + bottomBubbleH,
            pillHeight = pillH,
            naturalMenuHeight = menuH,
            gapPx = gap,
            displayMode = MessageActionOverlayPopup.DisplayMode.BOTH
        )
        assertTrue("Bottom message menu must flip ABOVE bubble", bottom.menuPlacedAbove)
        assertTrue("Bottom message reaction pill must flip BELOW bubble", bottom.pillPlacedBelow)
        assertTrue(
            "Action menu must finish strictly above bubble",
            bottom.menuTop + bottom.menuHeight <= bottom.adjustedBubbleTop - gap
        )
        assertTrue(
            "Reaction pill must start strictly below bubble",
            bottom.pillTop >= bottom.adjustedBubbleTop + bottomBubbleH + gap
        )
        assertTrue("Reaction pill must stay inside safeBottom", bottom.pillTop + pillH <= safeBottom)
        assertTrue("Action menu must stay below safeTop", bottom.menuTop >= safeTop)

        // EMOJI_ONLY mode: no menu, zero overlap with bubble
        val emojiOnly = MessageActionOverlayPopup.computeMenuPlacement(
            screenHeight = screenH,
            safeTop = safeTop,
            safeBottom = safeBottom,
            bubbleTop = 1000,
            bubbleBottom = 1140,
            pillHeight = pillH,
            naturalMenuHeight = menuH,
            gapPx = gap,
            displayMode = MessageActionOverlayPopup.DisplayMode.EMOJI_ONLY
        )
        assertEquals(0, emojiOnly.menuHeight)
        assertTrue(emojiOnly.pillTop + pillH <= emojiOnly.adjustedBubbleTop - gap)

        // MENU_ONLY mode: no pill, zero overlap with bubble
        val menuOnly = MessageActionOverlayPopup.computeMenuPlacement(
            screenHeight = screenH,
            safeTop = safeTop,
            safeBottom = safeBottom,
            bubbleTop = 1000,
            bubbleBottom = 1140,
            pillHeight = pillH,
            naturalMenuHeight = menuH,
            gapPx = gap,
            displayMode = MessageActionOverlayPopup.DisplayMode.MENU_ONLY
        )
        assertEquals(0, menuOnly.pillTop)
        assertTrue(menuOnly.menuTop >= menuOnly.adjustedBubbleTop + 140 + gap)
    }

    @Test
    fun emojiPicker_flatMinimalMode_omitsHeaders_andTabAdapterUpdatesSelectionImmediately() {
        val stream = listOf(
            File("src/main/assets/emoji-test.txt"),
            File("app/src/main/assets/emoji-test.txt"),
            File("../app/src/main/assets/emoji-test.txt")
        ).first { it.exists() }.inputStream()
        val dataset = stream.use { EmojiDatasetParser.parse(it) }

        val repo = EmojiRepository(context = context, prefsName = "emoji_flat_${UUID.randomUUID()}")
        repo.clearRecentEmojis()
        repo.recordRecentEmoji("❤️")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val picker = EmojiPickerSheet(
            context = themedContext,
            scope = scope,
            repository = repo,
            mode = EmojiPickerSheet.Mode.COMPOSER,
            onEmojiSelected = {}
        )
        val (flatItems, anchors) = picker.buildFullCatalogItems(
            dataset = dataset,
            includeSkinToneVariants = false,
            includeHeaders = false
        )
        assertTrue(flatItems.isNotEmpty())
        assertTrue(
            "Flat mode must contain zero CategoryHeader or SubcategoryHeader rows",
            flatItems.all { it is EmojiPickerItem.EmojiCell }
        )
        assertTrue(anchors.containsKey(EmojiCategoryId.RECENT))
        EmojiCategoryId.unicodeOrder.forEach { catId ->
            assertTrue("Missing anchor for $catId", anchors.containsKey(catId))
        }

        // Verify minimal flat XML layout defaults
        val root = LayoutInflater.from(themedContext).inflate(R.layout.sheet_emoji_picker, null)
        assertEquals(View.GONE, root.findViewById<View>(R.id.layoutEmojiSearchRow).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.viewEmojiDragHandle).visibility)

        // Verify tab highlight switches immediately on click/set
        val tabs = ReactionCatalog.tabOrder.map {
            EmojiCategoryTabAdapter.TabItem(it, it.id, EmojiCategoryTabAdapter.iconFor(it))
        }
        val tabAdapter = EmojiCategoryTabAdapter(tabs, 0xFF0000FF.toInt(), 0xFF888888.toInt()) { _, _ -> }
        assertEquals(EmojiCategoryId.RECENT, tabAdapter.getSelectedCategoryId())
        tabAdapter.setSelectedCategory(EmojiCategoryId.FLAGS)
        assertEquals(EmojiCategoryId.FLAGS, tabAdapter.getSelectedCategoryId())
        assertEquals(tabs.indexOfFirst { it.id == EmojiCategoryId.FLAGS }, tabAdapter.getSelectedPosition())
    }

    @Test
    fun fragmentChatLayout_hasInlineEmojiPanelAfterComposer_andUnclippedSmallTypingDots() {
        val chatRoot = LayoutInflater.from(themedContext).inflate(R.layout.fragment_chat, null)
        val column = chatRoot.findViewById<LinearLayout>(R.id.layout_chat_root_column)
        val inputIdx = column.indexOfChild(chatRoot.findViewById(R.id.layout_input_bar))
        val emojiIdx = column.indexOfChild(chatRoot.findViewById(R.id.container_inline_emoji_panel))
        assertTrue("Inline emoji panel must be placed right after composer input bar", emojiIdx == inputIdx + 1)

        val typingBubble = chatRoot.findViewById<ViewGroup>(R.id.layout_typing_indicator)
        val typingDots = chatRoot.findViewById<ViewGroup>(R.id.layout_typing_dots)
        assertFalse(typingBubble.clipChildren)
        assertFalse(typingBubble.clipToPadding)
        assertFalse(typingDots.clipChildren)
        assertFalse(typingDots.clipToPadding)

        val density = themedContext.resources.displayMetrics.density
        val dot1 = chatRoot.findViewById<View>(R.id.dot_typing_1)
        assertEquals((5 * density).toInt(), dot1.layoutParams.width)
        assertEquals((5 * density).toInt(), dot1.layoutParams.height)
    }

    @Test
    fun conversationAdapter_showsTypingAndExactDefaultPreviewTexts() {
        val friend = Profile(id = "bob", displayName = "Bob")

        val newFriendConv = Conversation(
            id = "direct_alice_bob_new",
            participant1Id = "alice",
            participant2Id = "bob",
            lastMessageText = null,
            otherUser = friend,
            isClearedConversation = false
        )
        assertEquals(
            "Say hi to your friend",
            ConversationAdapter.resolvePreviewText(themedContext, newFriendConv)
        )

        val legacyStartedConv = newFriendConv.copy(lastMessageText = "Started conversation")
        assertEquals(
            "Say hi to your friend",
            ConversationAdapter.resolvePreviewText(themedContext, legacyStartedConv)
        )

        val clearedConv = newFriendConv.copy(
            id = "direct_alice_bob_cleared",
            lastMessageText = "",
            isClearedConversation = true
        )
        assertEquals(
            "Start with new conversation",
            ConversationAdapter.resolvePreviewText(themedContext, clearedConv)
        )

        val activeConv = newFriendConv.copy(lastMessageText = "Hey there!")
        assertEquals("Hey there!", ConversationAdapter.resolvePreviewText(themedContext, activeConv))

        // Verify ViewHolder shows "Typing..." when peer is typing
        val binding = ItemChatConversationBinding.inflate(
            LayoutInflater.from(themedContext),
            FrameLayout(themedContext),
            false
        )
        val holder = ConversationAdapter.ConversationViewHolder(
            binding = binding,
            selectableBgResId = 0,
            onConversationLongClick = {},
            onConversationClick = {}
        )
        holder.bind(activeConv.copy(isPeerTyping = true), isSelected = false)
        assertEquals("Typing...", binding.chatLastMessage.text.toString())
        holder.bind(activeConv.copy(isPeerTyping = false), isSelected = false)
        assertEquals("Hey there!", binding.chatLastMessage.text.toString())
    }

    @Test
    fun messageInteractionOverlay_hasBlurBackdropAndBorderlessBubblePreview() {
        val root = LayoutInflater.from(themedContext).inflate(R.layout.popup_message_interaction, null)
        assertNotNull(root.findViewById<View>(R.id.imgOverlayBlurredBackdrop))
        assertNotNull(root.findViewById<View>(R.id.viewBubbleSpotlightScrim))
        assertNotNull(root.findViewById<View>(R.id.imgBubblePreview))

        val rect = RectF(100f, 400f, 620f, 540f)
        val scrim = MessageActionOverlayPopup.BubbleSpotlightScrimView(
            context = themedContext,
            scrimColor = Color.argb(0x7A, 0, 0, 0),
            targetScreenRect = rect,
            cornerRadiusPx = 36f
        )
        assertEquals(rect, scrim.targetScreenRect)
        assertEquals(36f, scrim.cornerRadiusPx, 0.01f)
    }

    @Test
    fun chatMessageItem_hasHiddenQuickTapActionsWith48dpTargets_andAdapterAutoHidesAfter4s() {
        val root = LayoutInflater.from(themedContext).inflate(R.layout.item_chat_message, null)
        val row = root.findViewById<FrameLayout>(R.id.layoutBubbleRow)
        val qa = root.findViewById<LinearLayout>(R.id.layoutBubbleQuickActions)
        val emojiBtn = root.findViewById<View>(R.id.btnQuickTapEmoji)
        val moreBtn = root.findViewById<View>(R.id.btnQuickTapMore)
        assertNotNull(row)
        assertNotNull(qa)
        assertEquals(View.GONE, qa.visibility)

        val minTouchPx = (48 * themedContext.resources.displayMetrics.density).toInt()
        assertEquals(minTouchPx, emojiBtn.layoutParams.width)
        assertEquals(minTouchPx, emojiBtn.layoutParams.height)
        assertEquals(minTouchPx, moreBtn.layoutParams.width)
        assertEquals(minTouchPx, moreBtn.layoutParams.height)

        val adapter = com.msi.openchat.core.ui.adapter.ChatMessageAdapter(
            currentUserId = "u1",
            onPlayVoice = {},
            onResolveUrl = { _, _ -> }
        )
        assertNull(adapter.getQuickActionsMessageId())
        adapter.toggleQuickActions("m1")
        assertEquals("m1", adapter.getQuickActionsMessageId())
        adapter.toggleQuickActions("m2")
        assertEquals("m2", adapter.getQuickActionsMessageId())
        adapter.toggleQuickActions("m2")
        assertNull(adapter.getQuickActionsMessageId())

        adapter.toggleQuickActions("m3")
        assertEquals("m3", adapter.getQuickActionsMessageId())
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(java.time.Duration.ofMillis(com.msi.openchat.core.ui.adapter.ChatMessageAdapter.QUICK_ACTIONS_AUTO_HIDE_MS + 50L))
        assertNull("Quick actions must auto-hide after 4 seconds", adapter.getQuickActionsMessageId())
    }

    @Test
    fun emojiPicker_bottomBar_hasCloseArrowAfterSearch_andKeyboardBeforeBackspace() {
        val root = LayoutInflater.from(themedContext).inflate(R.layout.sheet_emoji_picker, null)
        val bar = root.findViewById<LinearLayout>(R.id.layoutEmojiBottomBar)
        val searchIdx = bar.indexOfChild(root.findViewById(R.id.btnEmojiBottomSearch))
        val closeDown = root.findViewById<View>(R.id.btnEmojiCloseDown)
        val closeDownIdx = bar.indexOfChild(closeDown)
        val keyboard = root.findViewById<View>(R.id.btnEmojiKeyboard)
        val keyboardIdx = bar.indexOfChild(keyboard)
        val backspaceIdx = bar.indexOfChild(root.findViewById(R.id.btnEmojiBackspace))
        val closeBtn = root.findViewById<View>(R.id.btnEmojiClose)

        assertTrue("Search icon must exist", searchIdx >= 0)
        assertEquals("Down arrow must sit directly after search icon", searchIdx + 1, closeDownIdx)
        assertTrue("Keyboard icon must exist", keyboardIdx >= 0)
        assertEquals("Keyboard icon must sit directly before backspace", backspaceIdx - 1, keyboardIdx)
        assertEquals(View.VISIBLE, closeDown.visibility)
        assertEquals(View.GONE, closeBtn.visibility)

        val minTouchPx = (48 * themedContext.resources.displayMetrics.density).toInt()
        assertEquals(minTouchPx, closeDown.layoutParams.width)
        assertEquals(minTouchPx, closeDown.layoutParams.height)
        assertEquals(minTouchPx, keyboard.layoutParams.width)
        assertEquals(minTouchPx, keyboard.layoutParams.height)
    }

    @Test
    fun fragmentChatLayout_movesEmojiIntoInputPillLeftCorner_andRemovesAiButton() {
        val chatRoot = LayoutInflater.from(themedContext).inflate(R.layout.fragment_chat, null)
        val inputPill = chatRoot.findViewById<LinearLayout>(R.id.layout_composer_input_pill)
        assertNotNull(inputPill)

        val emojiBtn = inputPill.findViewById<View>(R.id.btn_chat_emoji)
        val messageInput = inputPill.findViewById<View>(R.id.et_message_input)
        assertNotNull("Emoji button must be inside input pill", emojiBtn)
        assertNotNull("Message input must be inside input pill", messageInput)
        assertEquals("Emoji button must be at left corner of input pill", 0, inputPill.indexOfChild(emojiBtn))
        assertEquals("Message input must follow emoji button", 1, inputPill.indexOfChild(messageInput))
        assertNull("Message input must use pill background instead of its own", messageInput.background)

        val aiId = context.resources.getIdentifier("btn_chat_ai", "id", context.packageName)
        assertEquals("btn_chat_ai should be completely removed from fragment_chat.xml", 0, aiId)
    }
}
