package com.msi.openchat.feature.home

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentHomeBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.ui.adapter.CallHistoryAdapter
import com.msi.openchat.core.ui.adapter.ConversationAdapter
import com.msi.openchat.core.ui.adapter.FriendAdapter
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()

    private lateinit var conversationAdapter: ConversationAdapter
    private lateinit var callHistoryAdapter: CallHistoryAdapter
    private lateinit var friendAdapter: FriendAdapter

    private val selectionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            viewModel.clearSelection()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)
        (activity as? com.example.MainActivity)?.syncStatusBarColor()
        setupInsets()
        setupTabs()
        setupRecyclerViews()
        setupActions()
        observeState()
        observeCurrentUserProfile()
    }

    override fun onResume() {
        super.onResume()
        (activity as? com.example.MainActivity)?.syncStatusBarColor()
        refreshHomeProfileAvatar()
    }

    private fun setupInsets() {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNavHome) { navView, insets ->
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            navView.setPadding(navView.paddingLeft, navView.paddingTop, navView.paddingRight, navBars.bottom)
            insets
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.fabHomeAction) { fab, insets ->
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val params = fab.layoutParams as? androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams
            if (params != null) {
                val density = resources.displayMetrics.density
                params.bottomMargin = (84 * density).toInt() + navBars.bottom
                fab.layoutParams = params
            }
            insets
        }
    }

    private var isUpdatingTabs = false
    private var currentTabIndex = 0

    private fun setupTabs() {
        // Apply initial tab visibility without animation
        applyTabVisibility(currentTabIndex)

        // Material 3 Bottom Navigation View with animation on tab change
        binding.bottomNavHome.setOnItemSelectedListener { item ->
            if (isUpdatingTabs) return@setOnItemSelectedListener true
            val targetTabIndex = when (item.itemId) {
                R.id.nav_chats -> 0
                R.id.nav_calls -> 1
                R.id.nav_friends -> 2
                else -> 0
            }
            if (targetTabIndex == currentTabIndex) return@setOnItemSelectedListener true
            val oldIndex = currentTabIndex
            currentTabIndex = targetTabIndex
            viewModel.selectTab(targetTabIndex)
            animateTabTransition(oldIndex, targetTabIndex)
            true
        }
    }

    private fun animateTabTransition(oldIndex: Int, newIndex: Int) {
        val outgoingView = getTabView(oldIndex)
        val incomingView = getTabView(newIndex)
        val movingRight = newIndex > oldIndex
        val slideOffset = 60f

        // Animate outgoing tab view (slide out + fade)
        outgoingView.animate()
            .alpha(0f)
            .translationX(if (movingRight) -slideOffset else slideOffset)
            .setDuration(180)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                outgoingView.visibility = View.GONE
                outgoingView.translationX = 0f
                outgoingView.alpha = 1f
            }
            .start()

        // Prepare incoming tab view and animate in (slide in + fade)
        incomingView.visibility = View.VISIBLE
        incomingView.alpha = 0f
        incomingView.translationX = if (movingRight) slideOffset else -slideOffset
        incomingView.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        // Animated FAB icon transition
        animateFabTransition(newIndex)
    }

    private fun getTabView(index: Int): View {
        return when (index) {
            0 -> binding.viewTabChats
            1 -> binding.viewTabCalls
            2 -> binding.viewTabFriends
            else -> binding.viewTabChats
        }
    }

    private fun animateFabTransition(tabIndex: Int) {
        binding.fabHomeAction.animate()
            .scaleX(0.6f)
            .scaleY(0.6f)
            .alpha(0f)
            .setDuration(110)
            .withEndAction {
                when (tabIndex) {
                    0 -> {
                        binding.fabHomeAction.setImageResource(R.drawable.ic_chat_24)
                        binding.fabHomeAction.contentDescription = getString(R.string.home_fab_new_chat)
                    }
                    1 -> {
                        binding.fabHomeAction.setImageResource(R.drawable.ic_call_24)
                        binding.fabHomeAction.contentDescription = getString(R.string.home_fab_new_call)
                    }
                    2 -> {
                        binding.fabHomeAction.setImageResource(R.drawable.ic_person_add_24)
                        binding.fabHomeAction.contentDescription = getString(R.string.friends_add_button)
                    }
                }
                binding.fabHomeAction.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.2f))
                    .start()
            }
            .start()
    }

    private fun applyTabVisibility(tabIndex: Int) {
        binding.viewTabChats.visibility = if (tabIndex == 0) View.VISIBLE else View.GONE
        binding.viewTabCalls.visibility = if (tabIndex == 1) View.VISIBLE else View.GONE
        binding.viewTabFriends.visibility = if (tabIndex == 2) View.VISIBLE else View.GONE

        when (tabIndex) {
            0 -> {
                binding.fabHomeAction.setImageResource(R.drawable.ic_chat_24)
                binding.fabHomeAction.contentDescription = getString(R.string.home_fab_new_chat)
                binding.fabHomeAction.visibility = View.VISIBLE
            }
            1 -> {
                binding.fabHomeAction.setImageResource(R.drawable.ic_call_24)
                binding.fabHomeAction.contentDescription = getString(R.string.home_fab_new_call)
                binding.fabHomeAction.visibility = View.VISIBLE
            }
            2 -> {
                binding.fabHomeAction.setImageResource(R.drawable.ic_person_add_24)
                binding.fabHomeAction.contentDescription = getString(R.string.friends_add_button)
                binding.fabHomeAction.visibility = View.VISIBLE
            }
        }
    }

    private fun setupRecyclerViews() {
        val isDark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

        // 1. Conversations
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
                    val name = other?.displayName?.ifBlank { other.username ?: getString(R.string.common_user) }
                        ?: getString(R.string.home_conversation_fallback)
                    val otherId = other?.id ?: if (conv.participant1Id == currentUid) conv.participant2Id else conv.participant1Id
                    (activity as? MainActivity)?.navigateToChat(conv.id, name, otherId)
                }
            }
        )
        binding.recyclerConversations.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = conversationAdapter
            setHasFixedSize(true)
        }

        // 2. Call History (strictly route audio vs video callbacks)
        callHistoryAdapter = CallHistoryAdapter(isDark = isDark) { contactId, contactName, callType ->
            if (callType == "video") {
                com.msi.openchat.feature.videocall.OutgoingVideoCallActivity.start(
                    context = requireContext(),
                    peerId = contactId,
                    peerName = contactName
                )
            } else {
                com.msi.openchat.feature.calls.OutgoingAudioCallActivity.start(
                    context = requireContext(),
                    contactId = contactId,
                    contactName = contactName
                )
            }
        }
        binding.recyclerCalls.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = callHistoryAdapter
            setHasFixedSize(true)
        }

        // 3. Friends
        friendAdapter = FriendAdapter(
            isDark = isDark,
            onAvatarClick = { friendProfile ->
                (activity as? MainActivity)?.navigateToProfile(friendProfile.id)
            },
            onFriendClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null) {
                    val currentUid = com.msi.openchat.core.di.ServiceLocator.sessionManager.getUserId().orEmpty()
                    val convId = if (currentUid < friend.id) "direct_${currentUid}_${friend.id}" else "direct_${friend.id}_${currentUid}"
                    val name = friend.displayName.ifBlank { friend.username ?: getString(R.string.common_friend) }
                    (activity as? MainActivity)?.navigateToChat(convId, name, friend.id)
                }
            }
        )
        binding.recyclerFriends.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = friendAdapter
            setHasFixedSize(true)
        }

        // Pull to refresh
        binding.swipeRefreshChats.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshChats.isRefreshing = false
        }
        binding.swipeRefreshCalls.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshCalls.isRefreshing = false
        }
        binding.swipeRefreshFriends.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshFriends.isRefreshing = false
        }
    }

    private fun setupActions() {
        binding.btnHomeProfile.setOnClickListener {
            val currentUid = com.msi.openchat.core.di.ServiceLocator.sessionManager.getUserId().orEmpty()
            (activity as? MainActivity)?.navigateToProfile(currentUid)
        }

        binding.btnHomeOpenchatAi.setOnClickListener {
            (activity as? MainActivity)?.navigateToOpenChatAi()
        }

        binding.btnHomeSearch.setOnClickListener {
            val isCurrentlyVisible = binding.layoutSearchBox.visibility == View.VISIBLE
            binding.layoutSearchBox.visibility = if (isCurrentlyVisible) View.GONE else View.VISIBLE
            if (!isCurrentlyVisible) {
                binding.etSearchFilter.requestFocus()
            } else {
                binding.etSearchFilter.setText("")
                viewModel.setSearchQuery("")
            }
        }

        binding.etSearchFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.setSearchQuery(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnHomeFriendRequests.setOnClickListener {
            (activity as? MainActivity)?.navigateToFriendRequests()
        }

        binding.btnHomeSettings.setOnClickListener {
            (activity as? MainActivity)?.navigateToSettings()
        }

        binding.btnSelectionClose.setOnClickListener {
            viewModel.clearSelection()
        }

        binding.btnSelectionDelete.setOnClickListener {
            showDeleteConversationsConfirmDialog()
        }

        binding.fabHomeAction.setOnClickListener {
            val tab = viewModel.uiState.value.selectedTab
            when (tab) {
                0 -> (activity as? MainActivity)?.navigateToNewChat()
                1 -> (activity as? MainActivity)?.navigateToNewChat()
                2 -> (activity as? MainActivity)?.navigateToAddFriends()
            }
        }
    }

    private fun showDeleteConversationsConfirmDialog() {
        val selectedCount = viewModel.uiState.value.selectedConversationIds.size
        if (selectedCount <= 0) return

        val title = if (selectedCount == 1) {
            getString(R.string.home_delete_conv_confirm_title)
        } else {
            getString(R.string.home_delete_convs_confirm_title, selectedCount)
        }
        val message = if (selectedCount == 1) {
            getString(R.string.home_delete_conv_confirm_message)
        } else {
            getString(R.string.home_delete_convs_confirm_message, selectedCount)
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.common_delete)) { _, _ ->
                viewModel.deleteSelectedConversations()
            }
            .show()
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    com.msi.openchat.core.di.ServiceLocator.sessionManager.openChatAiEnabled.collect { enabled ->
                        binding.btnHomeOpenchatAi.visibility = if (enabled) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                    val query = state.searchQuery.trim().lowercase()

                    // Filtered Conversations
                    val filteredChats = if (query.isBlank()) {
                        state.conversations
                    } else {
                        state.conversations.filter {
                            val name = it.otherUser?.displayName.orEmpty().lowercase()
                            val user = it.otherUser?.username.orEmpty().lowercase()
                            val text = it.lastMessageText.orEmpty().lowercase()
                            name.contains(query) || user.contains(query) || text.contains(query)
                        }
                    }
                    conversationAdapter.submitList(filteredChats)
                    binding.layoutEmptyChatsContainer.visibility = if (filteredChats.isEmpty()) View.VISIBLE else View.GONE
                    binding.textEmptyChats.visibility = if (filteredChats.isEmpty()) View.VISIBLE else View.GONE

                    // Filtered Calls
                    val filteredCalls = if (query.isBlank()) {
                        state.callHistory
                    } else {
                        state.callHistory.filter {
                            val otherName = (it.callerProfile?.displayName ?: it.receiverProfile?.displayName).orEmpty()
                            otherName.lowercase().contains(query)
                        }
                    }
                    callHistoryAdapter.submitList(filteredCalls)
                    binding.layoutEmptyCallsContainer.visibility = if (filteredCalls.isEmpty()) View.VISIBLE else View.GONE
                    binding.textEmptyCalls.visibility = if (filteredCalls.isEmpty()) View.VISIBLE else View.GONE

                    // Filtered Friends
                    val filteredFriends = if (query.isBlank()) {
                        state.friends
                    } else {
                        state.friends.filter {
                            val name = it.friendProfile?.displayName.orEmpty().lowercase()
                            val user = it.friendProfile?.username.orEmpty().lowercase()
                            name.contains(query) || user.contains(query)
                        }
                    }
                    friendAdapter.submitList(filteredFriends)
                    binding.layoutEmptyFriendsContainer.visibility = if (filteredFriends.isEmpty()) View.VISIBLE else View.GONE
                    binding.textEmptyFriends.visibility = if (filteredFriends.isEmpty()) View.VISIBLE else View.GONE

                    // Contextual selection toolbar rendering
                    val selectedCount = state.selectedConversationIds.size
                    val isSelecting = selectedCount > 0 && state.selectedTab == 0
                    selectionBackCallback.isEnabled = isSelecting
                    binding.layoutHomeToolbarNormal.visibility = if (isSelecting) View.GONE else View.VISIBLE
                    binding.layoutHomeToolbarSelection.visibility = if (isSelecting) View.VISIBLE else View.GONE
                    binding.textSelectionCount.text = getString(R.string.home_selection_count, selectedCount)
                    binding.btnSelectionDelete.isEnabled = !state.isDeletingConversations
                    conversationAdapter.submitSelection(state.selectedConversationIds)

                    // Pending Requests Badge
                    if (state.pendingRequestCount > 0) {
                        binding.badgeRequestCount.text = state.pendingRequestCount.toString()
                        binding.badgeRequestCount.visibility = View.VISIBLE
                    } else {
                        binding.badgeRequestCount.visibility = View.GONE
                    }

                    state.actionMessage?.let { msg ->
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                        viewModel.clearActionMessage()
                    }
                    state.errorMessage?.let { err ->
                        Toast.makeText(requireContext(), err, Toast.LENGTH_LONG).show()
                        viewModel.clearErrorMessage()
                    }
                    }
                }
            }
        }
    }

    private fun observeCurrentUserProfile() {
        val currentUid = com.msi.openchat.core.di.ServiceLocator.sessionManager.getUserId()
        if (currentUid.isNullOrBlank()) return

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.msi.openchat.core.di.ServiceLocator.userRepository.observeUserProfile(currentUid).collect { profile ->
                    if (profile != null) {
                        val name = profile.displayName.ifBlank { profile.username ?: getString(R.string.common_avatar_placeholder_letter) }
                        com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                            imageView = binding.imgHomeProfileAvatar,
                            letterTextView = binding.textHomeProfileAvatar,
                            avatarUrl = profile.avatarUrl ?: profile.avatar,
                            displayName = name
                        )
                    }
                }
            }
        }
    }

    private fun refreshHomeProfileAvatar() {
        val currentUid = com.msi.openchat.core.di.ServiceLocator.sessionManager.getUserId()
        if (!currentUid.isNullOrBlank()) {
            val cached = com.msi.openchat.core.di.ServiceLocator.userRepository.getCachedProfile(currentUid)
            if (cached != null) {
                val name = cached.displayName.ifBlank { cached.username ?: getString(R.string.common_avatar_placeholder_letter) }
                com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                    imageView = binding.imgHomeProfileAvatar,
                    letterTextView = binding.textHomeProfileAvatar,
                    avatarUrl = cached.avatarUrl ?: cached.avatar,
                    displayName = name
                )
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        fun newInstance(): HomeFragment = HomeFragment()
    }
}
