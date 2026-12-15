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
import com.example.databinding.FragmentCallsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.ui.adapter.CallHistoryAdapter
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import kotlinx.coroutines.launch

class CallsTabFragment : Fragment() {

    private var _binding: FragmentCallsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()
    private lateinit var callHistoryAdapter: CallHistoryAdapter
    private var latestAccentColor: Int? = null
    private var isEmptyVisible: Boolean = false
    private var lastRenderedCallHistory: List<com.msi.openchat.data.model.CallSession>? = null
    private var lastRenderedCallHistorySize: Int = -1
    private var lastRenderedQuery: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val isDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

        callHistoryAdapter = CallHistoryAdapter(isDark = isDark) { contactId, contactName, callType ->
            if (com.msi.openchat.core.di.ServiceLocator.userRepository.getCachedProfile(contactId)?.isDeleted == true) {
                Toast.makeText(requireContext(), getString(R.string.call_deleted_user_unavailable), Toast.LENGTH_SHORT).show()
                return@CallHistoryAdapter
            }
            if (callType == "video") {
                VideoCallActivity.startOutgoing(
                    context = requireContext(),
                    peerId = contactId,
                    peerName = contactName
                )
            } else {
                AudioCallActivity.startOutgoing(
                    context = requireContext(),
                    contactId = contactId,
                    contactName = contactName
                )
            }
        }

        binding.callRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = callHistoryAdapter
            com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = true)
        }

        binding.swipeRefreshCalls.setOnRefreshListener {
            viewModel.loadData()
            binding.swipeRefreshCalls.isRefreshing = false
        }

        binding.fabAddCall.setOnClickListener {
            showVoiceCallFriendPicker()
        }

        binding.fabClearCalls.setOnClickListener {
            val dlg = MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.calls_clear_confirm_title))
                .setMessage(getString(R.string.calls_clear_confirm_message))
                .setNegativeButton(getString(R.string.common_cancel), null)
                .setPositiveButton(getString(R.string.calls_clear_confirm_action)) { _, _ ->
                    viewModel.clearAudioCallHistory()
                }
                .show()
            com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        HomeThemeAdapter.applyTabChrome(
                            resolved = resolved,
                            swipeRefresh = binding.swipeRefreshCalls,
                            fab = binding.fabAddCall,
                            emptyCard = binding.cardEmptyCalls,
                            emptyIcon = binding.imgEmptyCalls,
                            emptyTitle = binding.textEmptyCalls
                        )
                        latestAccentColor = resolved.global.primary
                        syncEmptyStateLottie()
                        callHistoryAdapter.updateTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val query = state.searchQuery.trim().lowercase()
                        if (lastRenderedCallHistory === state.callHistory &&
                            lastRenderedCallHistorySize == state.callHistory.size &&
                            lastRenderedQuery == query
                        ) {
                            return@collect
                        }
                        lastRenderedCallHistory = state.callHistory
                        lastRenderedCallHistorySize = state.callHistory.size
                        lastRenderedQuery = query

                        val voiceCalls = state.callHistory.filter {
                            it.callType != "video" && !it.id.startsWith("vid_")
                        }
                        val filteredCalls = if (query.isBlank()) {
                            voiceCalls
                        } else {
                            voiceCalls.filter { call ->
                                val other = call.callerProfile ?: call.receiverProfile
                                val name = other?.getResolvedName().orEmpty().lowercase()
                                val username = other?.username.orEmpty().lowercase()
                                name.contains(query) || username.contains(query)
                            }
                        }

                        callHistoryAdapter.submitList(filteredCalls)

                        val isEmpty = filteredCalls.isEmpty()
                        isEmptyVisible = isEmpty
                        val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
                        if (binding.layoutEmptyCallsContainer.visibility != emptyVis) {
                            binding.layoutEmptyCallsContainer.visibility = emptyVis
                            binding.textEmptyCalls.visibility = emptyVis
                        }
                        val clearVis = if (voiceCalls.isEmpty()) View.GONE else View.VISIBLE
                        if (binding.fabClearCalls.visibility != clearVis) {
                            binding.fabClearCalls.visibility = clearVis
                        }
                        syncEmptyStateLottie()
                    }
                }
            }
        }
    }

    private fun showVoiceCallFriendPicker() {
        val friends = viewModel.uiState.value.friends
            .mapNotNull { it.friendProfile }
            .filter { !it.isDeleted }
        if (friends.isEmpty()) {
            Toast.makeText(requireContext(), getString(R.string.home_no_friends_to_call), Toast.LENGTH_SHORT).show()
            (activity as? MainActivity)?.navigateToAddFriends()
            return
        }

        val labels = friends.map { it.getResolvedName() }.toTypedArray()
        val dlg = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.home_pick_contact_voice_call))
            .setItems(labels) { _, index ->
                val selected = friends.getOrNull(index) ?: return@setItems
                AudioCallActivity.startOutgoing(
                    context = requireContext(),
                    contactId = selected.id,
                    contactName = selected.getResolvedName()
                )
            }
            .setNegativeButton(getString(R.string.common_cancel), null)
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieEmptyCalls,
            fallbackView = b.cardEmptyCalls,
            rawRes = R.raw.lottie_call_wave,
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
        com.msi.openchat.core.motion.AppMotion.pauseLottie(_binding?.lottieEmptyCalls)
    }

    override fun onDestroyView() {
        com.msi.openchat.core.motion.AppMotion.releaseLottie(_binding?.lottieEmptyCalls)
        _binding?.swipeRefreshCalls?.setOnRefreshListener(null)
        lastRenderedCallHistory = null
        lastRenderedCallHistorySize = -1
        lastRenderedQuery = null
        super.onDestroyView()
        _binding = null
    }
}
