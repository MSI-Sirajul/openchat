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
import com.example.databinding.FragmentFriendsBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.ui.adapter.FriendAdapter
import kotlinx.coroutines.launch

class FriendsTabFragment : Fragment() {

    private var _binding: FragmentFriendsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()
    private lateinit var friendAdapter: FriendAdapter
    private var latestAccentColor: Int? = null
    private var isEmptyVisible: Boolean = false
    private var lastRenderedFriends: List<com.msi.openchat.data.model.Friendship>? = null
    private var lastRenderedFriendsSize: Int = -1
    private var lastRenderedQuery: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFriendsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val isDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

        friendAdapter = FriendAdapter(
            isDark = isDark,
            onAvatarClick = { friendProfile ->
                (activity as? MainActivity)?.navigateToProfile(friendProfile.id)
            },
            onAudioCallClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null && !friend.isDeleted) {
                    val name = friend.getResolvedName().ifBlank { getString(R.string.common_friend) }
                    com.msi.openchat.feature.calls.AudioCallActivity.startOutgoing(
                        context = requireContext(),
                        contactId = friend.id,
                        contactName = name
                    )
                }
            },
            onVideoCallClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null && !friend.isDeleted) {
                    val name = friend.getResolvedName().ifBlank { getString(R.string.common_friend) }
                    com.msi.openchat.feature.videocall.VideoCallActivity.startOutgoing(
                        context = requireContext(),
                        peerId = friend.id,
                        peerName = name
                    )
                }
            },
            onFriendClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null) {
                    val currentUid = ServiceLocator.sessionManager.getUserId().orEmpty()
                    val convId = if (currentUid < friend.id) {
                        "direct_${currentUid}_${friend.id}"
                    } else {
                        "direct_${friend.id}_${currentUid}"
                    }
                    val name = friend.getResolvedName().ifBlank { getString(R.string.common_friend) }
                    (activity as? MainActivity)?.navigateToChat(convId, name, friend.id)
                }
            }
        )

        binding.friendRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = friendAdapter
            com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = true)
        }

        binding.swipeRefreshFriends.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshFriends.isRefreshing = false
        }

        binding.fabAddFriend.setOnClickListener {
            (activity as? MainActivity)?.navigateToNewChat(
                com.msi.openchat.feature.chat.NewChatFragment.MODE_FRIENDS
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        HomeThemeAdapter.applyTabChrome(
                            resolved = resolved,
                            swipeRefresh = binding.swipeRefreshFriends,
                            fab = binding.fabAddFriend,
                            emptyCard = binding.cardEmptyFriends,
                            emptyIcon = binding.imgEmptyFriends,
                            emptyTitle = binding.textEmptyFriends
                        )
                        latestAccentColor = resolved.global.primary
                        syncEmptyStateLottie()
                        friendAdapter.updateTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val query = state.searchQuery.trim().lowercase()
                        if (lastRenderedFriends === state.friends &&
                            lastRenderedFriendsSize == state.friends.size &&
                            lastRenderedQuery == query
                        ) {
                            return@collect
                        }
                        lastRenderedFriends = state.friends
                        lastRenderedFriendsSize = state.friends.size
                        lastRenderedQuery = query

                        val filteredFriends = if (query.isBlank()) {
                            state.friends
                        } else {
                            state.friends.filter { friendship ->
                                val resolved = friendship.friendProfile?.getResolvedName().orEmpty().lowercase()
                                val displayName = friendship.friendProfile?.displayName.orEmpty().lowercase()
                                val name = friendship.friendProfile?.name.orEmpty().lowercase()
                                val user = friendship.friendProfile?.username.orEmpty().lowercase()
                                resolved.contains(query) || displayName.contains(query) || name.contains(query) || user.contains(query)
                            }
                        }

                        friendAdapter.submitList(filteredFriends)

                        val isEmpty = filteredFriends.isEmpty()
                        isEmptyVisible = isEmpty
                        val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
                        if (binding.layoutEmptyFriendsContainer.visibility != emptyVis) {
                            binding.layoutEmptyFriendsContainer.visibility = emptyVis
                            binding.textEmptyFriends.visibility = emptyVis
                        }
                        syncEmptyStateLottie()
                    }
                }
            }
        }
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieEmptyFriends,
            fallbackView = b.cardEmptyFriends,
            rawRes = R.raw.lottie_empty_friends,
            visible = isEmptyVisible,
            accentColor = latestAccentColor,
            playWhenVisible = isResumed
        )
    }

    override fun onResume() {
        super.onResume()
        if (isEmptyVisible) syncEmptyStateLottie()
    }

    override fun onPause() {
        super.onPause()
        com.msi.openchat.core.motion.AppMotion.pauseLottie(_binding?.lottieEmptyFriends)
    }

    override fun onDestroyView() {
        com.msi.openchat.core.motion.AppMotion.releaseLottie(_binding?.lottieEmptyFriends)
        _binding?.swipeRefreshFriends?.setOnRefreshListener(null)
        lastRenderedFriends = null
        lastRenderedFriendsSize = -1
        lastRenderedQuery = null
        super.onDestroyView()
        _binding = null
    }
}
