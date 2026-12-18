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
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentChatsBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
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
    private var forceRecomputeChats: Boolean = true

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
                    (activity as? MainActivity)?.navigateToChat(conv.id, name, otherId)
                }
            }
        )

        binding.chatRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = conversationAdapter
            com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = true)
        }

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

    private fun renderChatList(state: HomeUiState) {
        val ctx = context ?: return
        val query = state.searchQuery.trim().lowercase()
        val listChanged = forceRecomputeChats ||
            lastRenderedConversations !== state.conversations ||
            lastRenderedConversationsSize != state.conversations.size ||
            lastRenderedQuery != query

        if (listChanged) {
            forceRecomputeChats = false
            lastRenderedConversations = state.conversations
            lastRenderedConversationsSize = state.conversations.size
            lastRenderedQuery = query

            val nonHiddenChats = state.conversations.filterNot { conv ->
                ChatPrivacyManager.isHidden(ctx, conv.id)
            }
            val hiddenCount = state.conversations.count { conv ->
                ChatPrivacyManager.isHidden(ctx, conv.id)
            }.coerceAtLeast(ChatPrivacyManager.getHiddenCount(ctx))

            val showHiddenRow = hiddenCount > 0 && query.isBlank()
            val hiddenVis = if (showHiddenRow) View.VISIBLE else View.GONE
            if (binding.rowHiddenChatsEntry.visibility != hiddenVis) {
                binding.rowHiddenChatsEntry.visibility = hiddenVis
                binding.dividerHiddenChatsEntry.visibility = hiddenVis
            }
            if (showHiddenRow) {
                binding.textHiddenChatsEntrySubtitle.text =
                    getString(R.string.privacy_hidden_chats_entry_subtitle, hiddenCount)
            }

            val filteredChats = if (query.isBlank()) {
                nonHiddenChats
            } else {
                nonHiddenChats.filter { conv ->
                    val resolved = conv.otherUser?.getResolvedName().orEmpty().lowercase()
                    val displayName = conv.otherUser?.displayName.orEmpty().lowercase()
                    val name = conv.otherUser?.name.orEmpty().lowercase()
                    val user = conv.otherUser?.username.orEmpty().lowercase()
                    val redactSnippet = ChatPrivacyManager.shouldRedactPreview(ctx, conv.id)
                    val text = if (redactSnippet) "" else conv.lastMessageText.orEmpty().lowercase()
                    resolved.contains(query) ||
                        displayName.contains(query) ||
                        name.contains(query) ||
                        user.contains(query) ||
                        text.contains(query)
                }
            }

            conversationAdapter.submitList(filteredChats)

            val isEmpty = filteredChats.isEmpty()
            isEmptyVisible = isEmpty
            val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
            if (binding.layoutEmptyChatsContainer.visibility != emptyVis) {
                binding.layoutEmptyChatsContainer.visibility = emptyVis
                binding.textEmptyChats.visibility = emptyVis
            }
            syncEmptyStateLottie()
        }

        if (lastRenderedSelection != state.selectedConversationIds) {
            lastRenderedSelection = state.selectedConversationIds
            conversationAdapter.submitSelection(state.selectedConversationIds)
            val isNotSelecting = state.selectedConversationIds.isEmpty()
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
        AppMotion.releaseLottie(_binding?.lottieEmptyChats)
        AppMotion.releaseLottie(_binding?.lottieFloatingAi)
        _binding?.swipeRefreshChats?.setOnRefreshListener(null)
        _binding?.swipeRefreshChats?.setOnChildScrollUpCallback(null)
        super.onDestroyView()
        _binding = null
    }
}
