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
            setHasFixedSize(true)
        }

        binding.swipeRefreshFriends.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshFriends.isRefreshing = false
        }

        binding.fabAddFriend.setOnClickListener {
            (activity as? MainActivity)?.navigateToAddFriends()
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
                        friendAdapter.updateTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val query = state.searchQuery.trim().lowercase()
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
                        binding.layoutEmptyFriendsContainer.visibility = if (isEmpty) View.VISIBLE else View.GONE
                        binding.textEmptyFriends.visibility = if (isEmpty) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
