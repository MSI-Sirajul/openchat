package com.msi.openchat.feature.friends

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentFriendRequestsBinding
import com.google.android.material.tabs.TabLayout
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.adapter.FriendRequestAdapter
import kotlinx.coroutines.launch

class FriendRequestsFragment : Fragment() {

    private var _binding: FragmentFriendRequestsBinding? = null
    private val binding get() = _binding!!

    private val friendRequestsViewModel: FriendRequestsViewModel by viewModels()
    private var activeAdapter: FriendRequestAdapter? = null
    private var activeAdapterIsReceived: Boolean? = null
    private var latestAccentColor: Int? = null
    private var isEmptyVisible: Boolean = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFriendRequestsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupInsets()
        binding.toolbarFriendRequests.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        binding.recyclerFriendRequests.layoutManager = LinearLayoutManager(requireContext())
        com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(binding.recyclerFriendRequests, hasFixedSize = true)

        binding.tabsFriendRequests.addTab(binding.tabsFriendRequests.newTab().setText(getString(R.string.friends_tab_received)))
        binding.tabsFriendRequests.addTab(binding.tabsFriendRequests.newTab().setText(getString(R.string.friends_tab_sent)))

        binding.tabsFriendRequests.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                friendRequestsViewModel.selectTab(tab?.position ?: 0)
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        observeViewModel()
    }

    private fun setupInsets() {
        val tbLeft = binding.toolbarFriendRequests.paddingLeft
        val tbTop = binding.toolbarFriendRequests.paddingTop
        val tbRight = binding.toolbarFriendRequests.paddingRight
        val tbBottom = binding.toolbarFriendRequests.paddingBottom

        val listLeft = binding.recyclerFriendRequests.paddingLeft
        val listTop = binding.recyclerFriendRequests.paddingTop
        val listRight = binding.recyclerFriendRequests.paddingRight
        val listBottom = binding.recyclerFriendRequests.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.toolbarFriendRequests.setPadding(tbLeft, tbTop + topBars.top, tbRight, tbBottom)
            binding.recyclerFriendRequests.setPadding(listLeft, listTop, listRight, listBottom + navBars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        if (_binding != null) applyTheme(resolved)
                    }
                }
                launch {
                    friendRequestsViewModel.uiState.collect { state ->
                        val progVis = if (state.isLoading) View.VISIBLE else View.GONE
                        if (binding.progressFriendRequests.visibility != progVis) {
                            binding.progressFriendRequests.visibility = progVis
                        }

                        if (binding.tabsFriendRequests.selectedTabPosition != state.selectedTab) {
                            binding.tabsFriendRequests.getTabAt(state.selectedTab)?.select()
                        }

                        val isReceived = state.selectedTab == 0
                        val currentList = if (isReceived) state.receivedRequests else state.sentRequests

                        val adapter = if (activeAdapter != null && activeAdapterIsReceived == isReceived) {
                            activeAdapter!!
                        } else {
                            FriendRequestAdapter(
                                isReceivedTab = isReceived,
                                onAccept = { req ->
                                    friendRequestsViewModel.acceptRequest(req) { convId, name ->
                                        (activity as? MainActivity)?.navigateToChat(
                                            conversationId = convId,
                                            contactName = name,
                                            contactId = req.senderId
                                        )
                                    }
                                },
                                onDecline = { req -> friendRequestsViewModel.declineRequest(req.id) },
                                onCancel = { req -> friendRequestsViewModel.cancelRequest(req.id) }
                            ).also {
                                it.updateTheme(ServiceLocator.themeRuntime.resolvedTheme.value)
                                activeAdapter = it
                                activeAdapterIsReceived = isReceived
                                binding.recyclerFriendRequests.adapter = it
                            }
                        }
                        adapter.submitList(currentList)

                        val isEmpty = !state.isLoading && currentList.isEmpty()
                        isEmptyVisible = isEmpty
                        val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
                        if (binding.layoutEmptyRequests.visibility != emptyVis) {
                            binding.layoutEmptyRequests.visibility = emptyVis
                            binding.textEmptyRequests.visibility = emptyVis
                        }
                        syncEmptyStateLottie()

                        state.message?.let { msg ->
                            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                            friendRequestsViewModel.clearMessage()
                        }
                    }
                }
            }
        }
    }

    private fun applyTheme(resolved: ResolvedTheme) {
        val g = resolved.global
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom
        val barBg = if (hasWallpaper) {
            ColorUtils.setAlphaComponent(g.surface, AppBackgroundManager.computeBarAlpha(wpCfg))
        } else {
            g.surface
        }

        binding.root.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)
        binding.toolbarFriendRequests.setBackgroundColor(barBg)
        binding.toolbarFriendRequests.setTitleTextColor(g.primaryText)
        binding.toolbarFriendRequests.setNavigationIconTint(g.primaryText)
        binding.tabsFriendRequests.setBackgroundColor(barBg)
        binding.tabsFriendRequests.setSelectedTabIndicatorColor(g.primary)
        binding.tabsFriendRequests.setTabTextColors(g.secondaryText, g.primary)
        binding.textEmptyRequests.setTextColor(g.secondaryText)
        com.msi.openchat.core.theme.GlassEffectStyler.styleSurface(
            view = binding.cardEmptyRequests,
            resolved = resolved,
            customBg = g.surfaceVariant,
            cornerRadiusDp = 36f,
            strokeWidthDp = 0f
        )
        activeAdapter?.updateTheme(resolved)
        latestAccentColor = g.primary
        syncEmptyStateLottie()
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieEmptyRequests,
            fallbackView = b.cardEmptyRequests,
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
        com.msi.openchat.core.motion.AppMotion.pauseLottie(_binding?.lottieEmptyRequests)
    }

    override fun onDestroyView() {
        com.msi.openchat.core.motion.AppMotion.releaseLottie(_binding?.lottieEmptyRequests)
        activeAdapter = null
        activeAdapterIsReceived = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        fun newInstance(): FriendRequestsFragment = FriendRequestsFragment()
    }
}
