package com.msi.openchat.feature.home

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentChatsBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.notification.ConversationMuteManager
import com.msi.openchat.core.privacy.ChatPrivacyManager
import com.msi.openchat.core.privacy.PrivacyPinManager
import com.msi.openchat.core.privacy.PrivacyRepository
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.ui.adapter.ConversationAdapter
import com.msi.openchat.feature.privacy.PrivacyAuthActivity
import com.msi.openchat.feature.privacy.ProtectedChatsActivity
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.launch

class ChatsTabFragment : Fragment() {

    private var _binding: FragmentChatsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()
    private lateinit var conversationAdapter: ConversationAdapter
    private var latestUiState: HomeUiState? = null
    private var latestAccentColor: Int? = null
    private var latestAiIconColor: Int? = null
    private var isEmptyVisible: Boolean = false
    private var isOpenChatAiEnabled: Boolean = true
    private var lastRenderedConversations: List<com.msi.openchat.data.model.Conversation>? = null
    private var lastRenderedConversationsSize: Int = -1
    private var lastRenderedQuery: String? = null
    private var lastRenderedSelection: Set<String>? = null
    private var lastRenderedTypingIds: Set<String>? = null
    private var lastRenderedFilter: ChatListFilter? = null
    private var lastRenderedLocalRevision: Int = -1
    private var isSwipeDragging: Boolean = false
    private var forceRecomputeChats: Boolean = true
    private var swipeController: ConversationSwipeController? = null

    private val openHiddenChatLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val convId = data.getStringExtra(ProtectedChatsActivity.RESULT_OPEN_CONVERSATION_ID)
                ?.trim().orEmpty()
            val otherId = data.getStringExtra(ProtectedChatsActivity.RESULT_OPEN_OTHER_USER_ID).orEmpty()
            val otherName = data.getStringExtra(ProtectedChatsActivity.RESULT_OPEN_OTHER_USER_NAME)
                ?.takeIf { it.isNotBlank() }
                ?: getString(R.string.home_conversation_fallback)
            if (convId.isNotEmpty()) {
                ChatPrivacyManager.markUnlocked(convId)
                (activity as? MainActivity)?.navigateToChat(convId, otherName, otherId)
            }
        }
    }

    private val hiddenChatsAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && isAdded) {
            openHiddenChatLauncher.launch(
                ProtectedChatsActivity.createIntent(requireContext(), ProtectedChatsActivity.TAB_HIDDEN)
            )
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChatsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val isDark = ServiceLocator.themeManager.isDarkMode(requireContext())

        conversationAdapter = ConversationAdapter(
            isDark = isDark,
            onConversationLongClick = { conv ->
                if (viewModel.uiState.value.selectedConversationIds.contains(conv.id)) {
                    viewModel.toggleConversationSelection(conv.id)
                } else {
                    viewModel.enterSelectionMode(conv.id)
                }
            },
            onConversationClick = { conv ->
                if (viewModel.uiState.value.selectedConversationIds.isNotEmpty()) {
                    viewModel.toggleConversationSelection(conv.id)
                } else {
                    val currentUid = ServiceLocator.sessionManager.getUserId().orEmpty()
                    val other = conv.otherUser
                    val name = other?.getResolvedName()
                        ?: getString(R.string.home_conversation_fallback)
                    val otherId = other?.id
                        ?: if (conv.participant1Id == currentUid) conv.participant2Id else conv.participant1Id
                    viewModel.clearManualUnread(conv.id)
                    (activity as? MainActivity)?.navigateToChat(conv.id, name, otherId)
                }
            }
        )

        binding.chatRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = conversationAdapter
            com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = true)
        }

        val controller = ConversationSwipeController(
            context = requireContext(),
            getItemAt = { pos ->
                if (pos in 0 until conversationAdapter.currentList.size) {
                    conversationAdapter.currentList[pos]
                } else {
                    null
                }
            },
            isPinned = { id ->
                context?.let {
                    ConversationLocalStateStore.forUser(it, ServiceLocator.sessionManager.getUserId()).isPinned(id)
                } ?: false
            },
            isMuted = { id ->
                context?.let { ConversationMuteManager.isMuted(it, id) } ?: false
            },
            isSwipeEnabled = {
                viewModel.uiState.value.selectedConversationIds.isEmpty()
            },
            onSwipePin = { conv ->
                viewModel.togglePinConversation(conv.id)
            },
            onSwipeMute = { conv ->
                viewModel.toggleMuteConversation(conv.id)
            },
            onDragStateChanged = { dragging ->
                isSwipeDragging = dragging
                val allowRefresh = !dragging && viewModel.uiState.value.selectedConversationIds.isEmpty()
                if (_binding != null && binding.swipeRefreshChats.isEnabled != allowRefresh) {
                    binding.swipeRefreshChats.isEnabled = allowRefresh
                }
            }
        )
        swipeController = controller
        ItemTouchHelper(controller).attachToRecyclerView(binding.chatRecyclerView)

        setupFilterChips()

        binding.rowHiddenChatsEntry.setOnClickListener {
            val ctx = requireContext()
            val cfg = PrivacyRepository.getInstance(ctx).config
            if (cfg.authenticateProtectedSections && PrivacyPinManager.hasPinConfigured(ctx)) {
                hiddenChatsAuthLauncher.launch(
                    PrivacyAuthActivity.createVerifyIntent(
                        ctx,
                        getString(R.string.privacy_auth_hidden_subtitle),
                        "hidden_chats",
                        null
                    )
                )
            } else {
                openHiddenChatLauncher.launch(
                    ProtectedChatsActivity.createIntent(ctx, ProtectedChatsActivity.TAB_HIDDEN)
                )
            }
        }

        binding.swipeRefreshChats.apply {
            setColorSchemeResources(R.color.oc_blue, R.color.oc_blue_dark)
            setProgressBackgroundColorSchemeResource(R.color.oc_surface)
            setOnChildScrollUpCallback { _, _ ->
                _binding?.chatRecyclerView?.canScrollVertically(-1) == true
            }
            setOnRefreshListener {
                viewModel.refreshConversations()
            }
        }

        binding.btnFloatingAi.setOnClickListener {
            (activity as? MainActivity)?.navigateToOpenChatAi()
        }

        binding.fabNewMessage.setOnClickListener {
            (activity as? MainActivity)?.navigateToNewChat()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.sessionManager.openChatAiEnabled.collect { enabled ->
                        isOpenChatAiEnabled = enabled
                        syncFloatingAiLottie()
                    }
                }
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        HomeThemeAdapter.applyTabChrome(
                            resolved = resolved,
                            swipeRefresh = binding.swipeRefreshChats,
                            fab = binding.fabNewMessage,
                            emptyCard = binding.cardEmptyChats,
                            emptyIcon = binding.imgEmptyChats,
                            emptyTitle = binding.textEmptyChats
                        )
                        val g = resolved.global
                        val h = resolved.home
                        binding.textHiddenChatsEntryTitle.setTextColor(g.primaryText)
                        binding.textHiddenChatsEntrySubtitle.setTextColor(g.secondaryText)
                        binding.imgHiddenChatsEntryIcon.imageTintList = ColorStateList.valueOf(g.primary)
                        binding.imgHiddenChatsEntryArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
                        binding.dividerHiddenChatsEntry.setBackgroundColor(g.divider)
                        val floatingAiBg = ColorUtils.blendARGB(
                            g.surface,
                            g.primary,
                            if (resolved.isDark) 0.16f else 0.08f
                        )
                        GlassEffectStyler.styleSurface(
                            view = binding.btnFloatingAi,
                            resolved = resolved,
                            customBg = floatingAiBg,
                            customBorder = ColorUtils.setAlphaComponent(g.primary, 135),
                            cornerRadiusDp = 16f,
                            strokeWidthDp = 1.25f
                        )
                        binding.imgFloatingAiFallback.imageTintList = ColorStateList.valueOf(h.toolbarAiIcon)
                        latestAccentColor = g.primary
                        latestAiIconColor = h.toolbarAiIcon
                        HomeThemeAdapter.applyFilterChip(binding.chipFilterAll, resolved)
                        HomeThemeAdapter.applyFilterChip(binding.chipFilterUnread, resolved)
                        HomeThemeAdapter.applyFilterChip(binding.chipFilterPinned, resolved)
                        HomeThemeAdapter.applyFilterChip(binding.chipFilterMuted, resolved)
                        swipeController?.updateTheme(resolved)
                        syncEmptyStateLottie()
                        syncFloatingAiLottie()
                        conversationAdapter.updateTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        latestUiState = state
                        renderChatList(state)
                    }
                }
            }
        }
    }

    private fun setupFilterChips() {
        binding.chipFilterAll.setOnClickListener {
            viewModel.setChatFilter(ChatListFilter.ALL)
            syncFilterChipSelection(ChatListFilter.ALL)
        }
        binding.chipFilterUnread.setOnClickListener {
            viewModel.setChatFilter(ChatListFilter.UNREAD)
            syncFilterChipSelection(ChatListFilter.UNREAD)
        }
        binding.chipFilterPinned.setOnClickListener {
            viewModel.setChatFilter(ChatListFilter.PINNED)
            syncFilterChipSelection(ChatListFilter.PINNED)
        }
        binding.chipFilterMuted.setOnClickListener {
            viewModel.setChatFilter(ChatListFilter.MUTED)
            syncFilterChipSelection(ChatListFilter.MUTED)
        }
    }

    private fun syncFilterChipSelection(active: ChatListFilter) {
        val b = _binding ?: return
        b.chipFilterAll.isChecked = active == ChatListFilter.ALL
        b.chipFilterUnread.isChecked = active == ChatListFilter.UNREAD
        b.chipFilterPinned.isChecked = active == ChatListFilter.PINNED
        b.chipFilterMuted.isChecked = active == ChatListFilter.MUTED
    }

    private fun renderChatList(state: HomeUiState) {
        val ctx = context ?: return
        val query = state.searchQuery.trim().lowercase()
        val listChanged = forceRecomputeChats ||
            lastRenderedConversations !== state.conversations ||
            lastRenderedConversationsSize != state.conversations.size ||
            lastRenderedQuery != query ||
            lastRenderedFilter != state.chatFilter ||
            lastRenderedLocalRevision != state.localStateRevision

        if (listChanged) {
            forceRecomputeChats = false
            lastRenderedConversations = state.conversations
            lastRenderedConversationsSize = state.conversations.size
            lastRenderedQuery = query
            lastRenderedFilter = state.chatFilter
            lastRenderedLocalRevision = state.localStateRevision

            val stateStore = ConversationLocalStateStore.forUser(ctx, ServiceLocator.sessionManager.getUserId())
            val pinnedMap = stateStore.getPinnedMap()
            val manualUnreadIds = stateStore.getMarkedUnreadIds()
            val nowMs = System.currentTimeMillis()

            val nonHiddenChats = state.conversations.filterNot { conv ->
                ChatPrivacyManager.isHidden(ctx, conv.id)
            }
            val mutedIds = nonHiddenChats
                .filter { ConversationMuteManager.isMutedAt(ctx, it.id, nowMs) }
                .map { it.id }
                .toSet()

            val unreadCount = nonHiddenChats.count { it.unreadCount > 0 || manualUnreadIds.contains(it.id) }
            val pinnedCount = nonHiddenChats.count { pinnedMap.containsKey(it.id) }
            val mutedCount = mutedIds.size

            syncFilterChipSelection(state.chatFilter)
            binding.chipFilterUnread.text = if (unreadCount > 0) {
                getString(R.string.home_filter_unread_count, unreadCount)
            } else {
                getString(R.string.home_filter_unread)
            }
            binding.chipFilterPinned.text = if (pinnedCount > 0) {
                getString(R.string.home_filter_pinned_count, pinnedCount)
            } else {
                getString(R.string.home_filter_pinned)
            }
            binding.chipFilterMuted.text = if (mutedCount > 0) {
                getString(R.string.home_filter_muted_count, mutedCount)
            } else {
                getString(R.string.home_filter_muted)
            }

            val hiddenCount = state.conversations.count { conv ->
                ChatPrivacyManager.isHidden(ctx, conv.id)
            }.coerceAtLeast(ChatPrivacyManager.getHiddenCount(ctx))

            val showHiddenRow = hiddenCount > 0 && query.isBlank() && state.chatFilter == ChatListFilter.ALL
            val hiddenVis = if (showHiddenRow) View.VISIBLE else View.GONE
            if (binding.rowHiddenChatsEntry.visibility != hiddenVis) {
                binding.rowHiddenChatsEntry.visibility = hiddenVis
                binding.dividerHiddenChatsEntry.visibility = hiddenVis
            }
            if (showHiddenRow) {
                binding.textHiddenChatsEntrySubtitle.text =
                    getString(R.string.privacy_hidden_chats_entry_subtitle, hiddenCount)
            }

            val filteredChats = ConversationLocalStateStore.filterAndSortConversations(
                conversations = nonHiddenChats,
                pinnedMap = pinnedMap,
                markedUnreadIds = manualUnreadIds,
                mutedIds = mutedIds,
                filter = state.chatFilter,
                searchQuery = query,
                isPreviewRedacted = { convId -> ChatPrivacyManager.shouldRedactPreview(ctx, convId) }
            )

            conversationAdapter.submitLocalFlags(pinnedMap.keys, manualUnreadIds)
            conversationAdapter.submitList(filteredChats)

            val isEmpty = filteredChats.isEmpty()
            isEmptyVisible = isEmpty
            val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
            if (binding.layoutEmptyChatsContainer.visibility != emptyVis) {
                binding.layoutEmptyChatsContainer.visibility = emptyVis
                binding.textEmptyChats.visibility = emptyVis
            }
            if (isEmpty) {
                binding.textEmptyChats.text = when {
                    query.isNotBlank() -> getString(R.string.home_empty_filter_search)
                    state.chatFilter == ChatListFilter.UNREAD -> getString(R.string.home_empty_filter_unread)
                    state.chatFilter == ChatListFilter.PINNED -> getString(R.string.home_empty_filter_pinned)
                    state.chatFilter == ChatListFilter.MUTED -> getString(R.string.home_empty_filter_muted)
                    else -> getString(R.string.home_empty_chats)
                }
            }
            syncEmptyStateLottie()
        }

        if (lastRenderedSelection != state.selectedConversationIds) {
            lastRenderedSelection = state.selectedConversationIds
            conversationAdapter.submitSelection(state.selectedConversationIds)
            val isNotSelecting = state.selectedConversationIds.isEmpty() && !isSwipeDragging
            if (binding.swipeRefreshChats.isEnabled != isNotSelecting) {
                binding.swipeRefreshChats.isEnabled = isNotSelecting
            }
            syncFloatingAiLottie()
        }

        if (lastRenderedTypingIds != state.typingConversationIds) {
            lastRenderedTypingIds = state.typingConversationIds
            conversationAdapter.submitTypingIds(state.typingConversationIds)
        }

        if (binding.swipeRefreshChats.isRefreshing != state.isRefreshingChats) {
            binding.swipeRefreshChats.isRefreshing = state.isRefreshingChats
        }
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieEmptyChats,
            fallbackView = b.cardEmptyChats,
            rawRes = R.raw.lottie_empty_chats,
            visible = isEmptyVisible,
            accentColor = latestAccentColor,
            playWhenVisible = isResumed
        )
    }

    private fun syncFloatingAiLottie() {
        val b = _binding ?: return
        val showAi = isOpenChatAiEnabled && (latestUiState?.selectedConversationIds?.isEmpty() != false)
        val aiVis = if (showAi) View.VISIBLE else View.GONE
        if (b.btnFloatingAi.visibility != aiVis) {
            b.btnFloatingAi.visibility = aiVis
        }
        AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieFloatingAi,
            fallbackView = b.imgFloatingAiFallback,
            rawRes = R.raw.lottie_ai_sparkle,
            visible = showAi,
            accentColor = latestAiIconColor ?: latestAccentColor,
            playWhenVisible = isResumed
        )
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null && ::conversationAdapter.isInitialized) {
            forceRecomputeChats = true
            latestUiState?.let { renderChatList(it) }
            context?.let { conversationAdapter.refreshMetadataIfChanged(it) }
            syncEmptyStateLottie()
            syncFloatingAiLottie()
        }
    }

    override fun onPause() {
        super.onPause()
        AppMotion.pauseLottie(_binding?.lottieEmptyChats)
        AppMotion.pauseLottie(_binding?.lottieFloatingAi)
    }

    override fun onDestroyView() {
        swipeController = null
        AppMotion.releaseLottie(_binding?.lottieEmptyChats)
        AppMotion.releaseLottie(_binding?.lottieFloatingAi)
        _binding?.swipeRefreshChats?.setOnRefreshListener(null)
        _binding?.swipeRefreshChats?.setOnChildScrollUpCallback(null)
        super.onDestroyView()
        _binding = null
    }
}
