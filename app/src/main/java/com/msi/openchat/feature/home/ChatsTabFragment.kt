package com.msi.openchat.feature.home

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.ui.adapter.ConversationAdapter
import kotlinx.coroutines.launch

class ChatsTabFragment : Fragment() {

    private var _binding: FragmentChatsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()
    private lateinit var conversationAdapter: ConversationAdapter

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
            setHasFixedSize(true)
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

        binding.fabNewMessage.setOnClickListener {
            (activity as? MainActivity)?.navigateToNewChat()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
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
                        conversationAdapter.updateTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val query = state.searchQuery.trim().lowercase()
                        val filteredChats = if (query.isBlank()) {
                            state.conversations
                        } else {
                            state.conversations.filter { conv ->
                                val resolved = conv.otherUser?.getResolvedName().orEmpty().lowercase()
                                val displayName = conv.otherUser?.displayName.orEmpty().lowercase()
                                val name = conv.otherUser?.name.orEmpty().lowercase()
                                val user = conv.otherUser?.username.orEmpty().lowercase()
                                val text = conv.lastMessageText.orEmpty().lowercase()
                                resolved.contains(query) ||
                                    displayName.contains(query) ||
                                    name.contains(query) ||
                                    user.contains(query) ||
                                    text.contains(query)
                            }
                        }

                        conversationAdapter.submitList(filteredChats)
                        conversationAdapter.submitSelection(state.selectedConversationIds)

                        val isEmpty = filteredChats.isEmpty()
                        binding.layoutEmptyChatsContainer.visibility = if (isEmpty) View.VISIBLE else View.GONE
                        binding.textEmptyChats.visibility = if (isEmpty) View.VISIBLE else View.GONE

                        binding.swipeRefreshChats.isEnabled = state.selectedConversationIds.isEmpty()
                        if (binding.swipeRefreshChats.isRefreshing != state.isRefreshingChats) {
                            binding.swipeRefreshChats.isRefreshing = state.isRefreshingChats
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::conversationAdapter.isInitialized) {
            conversationAdapter.notifyDataSetChanged()
        }
    }

    override fun onDestroyView() {
        _binding?.swipeRefreshChats?.setOnRefreshListener(null)
        _binding?.swipeRefreshChats?.setOnChildScrollUpCallback(null)
        super.onDestroyView()
        _binding = null
    }
}
