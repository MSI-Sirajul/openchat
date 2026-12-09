package com.msi.openchat.feature.home

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentHomeBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarView
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.ui.AvatarHelper
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()

    private var isSyncingTabSelection = false

    private val selectionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            viewModel.clearSelection()
        }
    }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            super.onPageSelected(position)
            val menuId = menuIdForTab(position)
            if (!isSyncingTabSelection && binding.homeBottomNavigation.selectedItemId != menuId) {
                isSyncingTabSelection = true
                binding.homeBottomNavigation.selectedItemId = menuId
                isSyncingTabSelection = false
            }
            if (viewModel.uiState.value.selectedTab != position) {
                viewModel.selectTab(position)
            }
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
        (activity as? MainActivity)?.syncStatusBarColor()
        setupInsets()
        setupPagerAndBottomNav()
        setupActions()
        observeState()
        observeCurrentUserProfile()
    }

    override fun onResume() {
        super.onResume()
        (activity as? MainActivity)?.syncStatusBarColor()
        refreshHomeProfileAvatar()
    }

    private fun setupInsets() {
        val appBarBaseTop = binding.appBarHome.paddingTop
        val appBarBaseLeft = binding.appBarHome.paddingLeft
        val appBarBaseRight = binding.appBarHome.paddingRight
        val appBarBaseBottom = binding.appBarHome.paddingBottom

        val navBaseTop = binding.homeBottomNavigation.paddingTop
        val navBaseLeft = binding.homeBottomNavigation.paddingLeft
        val navBaseRight = binding.homeBottomNavigation.paddingRight
        val navBaseBottom = binding.homeBottomNavigation.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.homeRoot) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.appBarHome.setPadding(
                appBarBaseLeft,
                appBarBaseTop + topBars.top,
                appBarBaseRight,
                appBarBaseBottom
            )
            binding.homeBottomNavigation.setPadding(
                navBaseLeft,
                navBaseTop,
                navBaseRight,
                navBaseBottom + navBars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.homeRoot)
    }

    private fun setupPagerAndBottomNav() {
        val pagerAdapter = HomePagerAdapter(this)
        binding.homePager.adapter = pagerAdapter
        binding.homePager.offscreenPageLimit = 1
        com.msi.openchat.core.motion.AppMotion.attachSmoothPagerTransformer(binding.homePager)
        binding.homePager.registerOnPageChangeCallback(pageChangeCallback)

        binding.homeBottomNavigation.setOnItemSelectedListener { item ->
            if (isSyncingTabSelection) return@setOnItemSelectedListener true
            val targetTabIndex = tabIndexForMenu(item.itemId)
            if (binding.homePager.currentItem != targetTabIndex) {
                isSyncingTabSelection = true
                binding.homePager.setCurrentItem(targetTabIndex, true)
                isSyncingTabSelection = false
            }
            if (viewModel.uiState.value.selectedTab != targetTabIndex) {
                viewModel.selectTab(targetTabIndex)
            }
            true
        }

        // Restore active tab on recreation
        val savedTab = viewModel.uiState.value.selectedTab.coerceIn(0, 3)
        if (binding.homePager.currentItem != savedTab) {
            isSyncingTabSelection = true
            binding.homePager.setCurrentItem(savedTab, false)
            binding.homeBottomNavigation.selectedItemId = menuIdForTab(savedTab)
            isSyncingTabSelection = false
        }
    }

    private fun setupActions() {
        binding.btnHomeProfile.setOnClickListener {
            val currentUid = ServiceLocator.sessionManager.getUserId().orEmpty()
            (activity as? MainActivity)?.navigateToProfile(currentUid)
        }

        binding.btnHomeOpenchatAi.setOnClickListener {
            (activity as? MainActivity)?.navigateToOpenChatAi()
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

        val dlg = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.common_delete)) { _, _ ->
                viewModel.deleteSelectedConversations()
            }
            .create()
        dlg.window?.attributes?.windowAnimations = R.style.Style_OpenChat_DialogAnimations
        dlg.show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.sessionManager.openChatAiEnabled.collect { enabled ->
                        binding.btnHomeOpenchatAi.visibility = if (enabled) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        HomeThemeAdapter.apply(binding, resolved)
                        (activity as? MainActivity)?.syncStatusBarColor()
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val targetTab = state.selectedTab.coerceIn(0, 3)
                        if (binding.homePager.currentItem != targetTab) {
                            isSyncingTabSelection = true
                            binding.homePager.setCurrentItem(targetTab, false)
                            binding.homeBottomNavigation.selectedItemId = menuIdForTab(targetTab)
                            isSyncingTabSelection = false
                        }

                        val selectedCount = state.selectedConversationIds.size
                        val isSelecting = selectedCount > 0 && state.selectedTab == 0
                        selectionBackCallback.isEnabled = isSelecting
                        binding.layoutHomeToolbarNormal.visibility = if (isSelecting) View.GONE else View.VISIBLE
                        binding.layoutHomeToolbarSelection.visibility = if (isSelecting) View.VISIBLE else View.GONE
                        binding.layoutSearchBox.visibility = if (isSelecting) View.GONE else View.VISIBLE
                        binding.textSelectionCount.text = getString(R.string.home_selection_count, selectedCount)
                        binding.btnSelectionDelete.isEnabled = !state.isDeletingConversations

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

    private fun applyCurrentHomeTheme() {
        val b = _binding ?: return
        HomeThemeAdapter.apply(b, ServiceLocator.themeRuntime.resolvedTheme.value)
    }

    private fun observeCurrentUserProfile() {
        val currentUid = ServiceLocator.sessionManager.getUserId()
        if (currentUid.isNullOrBlank()) return

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.userRepository.observeUserProfile(currentUid).collect { profile ->
                    if (profile != null) {
                        val name = profile.displayName.ifBlank {
                            profile.username ?: getString(R.string.common_avatar_placeholder_letter)
                        }
                        AvatarHelper.loadAvatar(
                            imageView = binding.imgHomeProfileAvatar,
                            letterTextView = binding.textHomeProfileAvatar,
                            avatarUrl = profile.avatarUrl ?: profile.avatar,
                            displayName = name,
                            fallbackDrawable = R.drawable.ic_toolbar_avatar_placeholder
                        )
                    }
                }
            }
        }
    }

    private fun refreshHomeProfileAvatar() {
        val currentUid = ServiceLocator.sessionManager.getUserId()
        if (!currentUid.isNullOrBlank()) {
            val cached = ServiceLocator.userRepository.getCachedProfile(currentUid)
            if (cached != null) {
                val name = cached.displayName.ifBlank {
                    cached.username ?: getString(R.string.common_avatar_placeholder_letter)
                }
                AvatarHelper.loadAvatar(
                    imageView = binding.imgHomeProfileAvatar,
                    letterTextView = binding.textHomeProfileAvatar,
                    avatarUrl = cached.avatarUrl ?: cached.avatar,
                    displayName = name,
                    fallbackDrawable = R.drawable.ic_toolbar_avatar_placeholder
                )
            }
        }
    }

    override fun onDestroyView() {
        binding.homePager.unregisterOnPageChangeCallback(pageChangeCallback)
        super.onDestroyView()
        _binding = null
    }

    private class HomePagerAdapter(fragment: Fragment) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = 4

        override fun createFragment(position: Int): Fragment {
            return when (position) {
                0 -> ChatsTabFragment()
                1 -> CallsTabFragment()
                2 -> FriendsTabFragment()
                3 -> VideoCallsTabFragment()
                else -> ChatsTabFragment()
            }
        }
    }

    companion object {
        fun newInstance(): HomeFragment = HomeFragment()

        internal fun tabIndexForMenu(itemId: Int): Int {
            return when (itemId) {
                R.id.nav_chats -> 0
                R.id.nav_calls -> 1
                R.id.nav_friends -> 2
                R.id.nav_video_calls -> 3
                else -> 0
            }
        }

        internal fun menuIdForTab(position: Int): Int {
            return when (position) {
                0 -> R.id.nav_chats
                1 -> R.id.nav_calls
                2 -> R.id.nav_friends
                3 -> R.id.nav_video_calls
                else -> R.id.nav_chats
            }
        }
    }
}
