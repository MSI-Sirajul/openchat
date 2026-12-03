package com.msi.openchat.feature.home

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentVideoCallsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.ui.adapter.CallHistoryAdapter
import com.msi.openchat.feature.videocall.VideoCallActivity
import kotlinx.coroutines.launch

class VideoCallsTabFragment : Fragment() {

    private var _binding: FragmentVideoCallsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()
    private lateinit var callHistoryAdapter: CallHistoryAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVideoCallsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val isDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

        callHistoryAdapter = CallHistoryAdapter(isDark = isDark) { contactId, contactName, _ ->
            if (com.msi.openchat.core.di.ServiceLocator.userRepository.getCachedProfile(contactId)?.isDeleted == true) {
                Toast.makeText(requireContext(), getString(R.string.call_deleted_user_unavailable), Toast.LENGTH_SHORT).show()
                return@CallHistoryAdapter
            }
            VideoCallActivity.startOutgoing(
                context = requireContext(),
                peerId = contactId,
                peerName = contactName
            )
        }

        binding.videoCallRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = callHistoryAdapter
            setHasFixedSize(true)
        }

        binding.swipeRefreshVideoCalls.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshVideoCalls.isRefreshing = false
        }

        binding.fabStartVideoCall.setOnClickListener {
            showVideoCallFriendPicker()
        }

        binding.fabClearVideoCalls.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.video_calls_clear_confirm_title))
                .setMessage(getString(R.string.video_calls_clear_confirm_message))
                .setNegativeButton(getString(R.string.common_cancel), null)
                .setPositiveButton(getString(R.string.calls_clear_confirm_action)) { _, _ ->
                    viewModel.clearVideoCallHistory()
                }
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        HomeThemeAdapter.applyTabChrome(
                            resolved = resolved,
                            swipeRefresh = binding.swipeRefreshVideoCalls,
                            fab = binding.fabStartVideoCall,
                            emptyCard = binding.cardEmptyVideoCalls,
                            emptyIcon = binding.imgEmptyVideoCalls,
                            emptyTitle = binding.textEmptyVideoCalls
                        )
                        callHistoryAdapter.updateTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val query = state.searchQuery.trim().lowercase()
                        val videoCalls = state.callHistory.filter {
                            it.callType == "video" || it.id.startsWith("vid_")
                        }
                        val filteredVideoCalls = if (query.isBlank()) {
                            videoCalls
                        } else {
                            videoCalls.filter { call ->
                                val other = call.callerProfile ?: call.receiverProfile
                                val name = other?.getResolvedName().orEmpty().lowercase()
                                val username = other?.username.orEmpty().lowercase()
                                name.contains(query) || username.contains(query)
                            }
                        }

                        callHistoryAdapter.submitList(filteredVideoCalls)

                        val isEmpty = filteredVideoCalls.isEmpty()
                        binding.layoutEmptyVideoCallsContainer.visibility = if (isEmpty) View.VISIBLE else View.GONE
                        binding.textEmptyVideoCalls.visibility = if (isEmpty) View.VISIBLE else View.GONE
                        binding.fabClearVideoCalls.visibility = if (videoCalls.isEmpty()) View.GONE else View.VISIBLE
                    }
                }
            }
        }
    }

    private fun showVideoCallFriendPicker() {
        val friends = viewModel.uiState.value.friends
            .mapNotNull { it.friendProfile }
            .filter { !it.isDeleted }
        if (friends.isEmpty()) {
            Toast.makeText(requireContext(), getString(R.string.home_no_friends_to_call), Toast.LENGTH_SHORT).show()
            (activity as? MainActivity)?.navigateToAddFriends()
            return
        }

        val labels = friends.map { it.getResolvedName() }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.home_pick_contact_video_call))
            .setItems(labels) { _, index ->
                val selected = friends.getOrNull(index) ?: return@setItems
                VideoCallActivity.startOutgoing(
                    context = requireContext(),
                    peerId = selected.id,
                    peerName = selected.getResolvedName()
                )
            }
            .setNegativeButton(getString(R.string.common_cancel), null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
