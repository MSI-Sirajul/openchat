package com.msi.openchat.feature.home

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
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
import com.example.databinding.PopupHomeOverflowBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.HomeThemeAdapter
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AvatarHelper
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HomeViewModel by activityViewModels()

    private var isSyncingTabSelection = false
    private var overflowPopup: PopupWindow? = null
    private var overflowBinding: PopupHomeOverflowBinding? = null
    private var hasTriggeredNotificationPromptThisEntry = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Setup flow is complete once notification prompt resolves.
    }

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
        maybeRequestNotificationPermissionOnEntry()
    }

    private fun maybeRequestNotificationPermissionOnEntry() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val ctx = context ?: return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            ServiceLocator.sessionManager.setNotificationSetupPrompted(true)
            return
        }
        val requestedAfterSync = arguments?.getBoolean(ARG_REQUEST_NOTIFICATION_SETUP, false) == true
        val shouldPromptFirstTime = !ServiceLocator.sessionManager.hasPromptedNotificationSetup()
        if ((requestedAfterSync && !hasTriggeredNotificationPromptThisEntry) || shouldPromptFirstTime) {
            hasTriggeredNotificationPromptThisEntry = true
            arguments?.putBoolean(ARG_REQUEST_NOTIFICATION_SETUP, false)
            ServiceLocator.sessionManager.setNotificationSetupPrompted(true)
            view?.post {
                if (!isAdded) return@post
                if (ContextCompat.checkSelfPermission(
                        requireContext(),
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (activity as? MainActivity)?.syncStatusBarColor()
        refreshHomeProfileAvatar()
    }

    override fun onPause() {
        dismissOverflowMenu()
        super.onPause()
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

        binding.etSearchFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.setSearchQuery(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnHomeOverflow.setOnClickListener { anchor ->
            showOverflowMenu(anchor)
        }

        binding.btnSelectionClose.setOnClickListener {
            viewModel.clearSelection()
        }

        binding.btnSelectionPin.setOnClickListener {
            viewModel.togglePinSelectedConversations()
        }

        binding.btnSelectionMute.setOnClickListener {
            viewModel.toggleMuteSelectedConversations()
        }

        binding.btnSelectionMarkRead.setOnClickListener {
            viewModel.toggleMarkReadSelectedConversations()
        }

        binding.btnSelectionDelete.setOnClickListener {
            showDeleteConversationsConfirmDialog()
        }
    }

    private fun showOverflowMenu(anchor: View) {
        if (overflowPopup?.isShowing == true) {
            dismissOverflowMenu()
            return
        }
        val ctx = context ?: return
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        val popupB = PopupHomeOverflowBinding.inflate(LayoutInflater.from(ctx))
        overflowBinding = popupB

        styleOverflowPopup(popupB, resolved)
        syncOverflowBadge(popupB, viewModel.uiState.value.pendingRequestCount)

        popupB.rowHomeOverflowRequests.setOnClickListener {
            dismissOverflowMenu()
            (activity as? MainActivity)?.navigateToFriendRequests()
        }
        popupB.rowHomeOverflowSettings.setOnClickListener {
            dismissOverflowMenu()
            (activity as? MainActivity)?.navigateToSettings()
        }

        val density = ctx.resources.displayMetrics.density
        popupB.root.measure(
            View.MeasureSpec.makeMeasureSpec((220f * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = popupB.root.measuredWidth.coerceAtLeast((212f * density).toInt())
        val popupHeight = popupB.root.measuredHeight.coerceAtLeast((88f * density).toInt())
        val popup = PopupWindow(
            popupB.root,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 10f * density
            animationStyle = if (com.msi.openchat.core.motion.AppMotion.isSystemReducedMotion(ctx)) {
                0
            } else {
                R.style.Style_OpenChat_OverflowPopupAnimations
            }
            setOnDismissListener {
                if (overflowPopup === this) {
                    overflowPopup = null
                    overflowBinding = null
                }
            }
        }
        overflowPopup = popup

        val xOffset = anchor.width - popupWidth - (4f * density).toInt()
        val yOffset = (4f * density).toInt()
        com.msi.openchat.core.ui.AppBlurHelper.applyPopupRegionBlur(
            cardView = popupB.cardHomeOverflowMenu,
            hostWindow = activity?.window,
            anchor = anchor,
            xOffsetPx = xOffset,
            yOffsetPx = yOffset,
            popupWidthPx = popupWidth,
            popupHeightPx = popupHeight,
            resolved = resolved,
            cornerRadiusDp = 16f
        )
        popup.showAsDropDown(anchor, xOffset, yOffset, Gravity.TOP or Gravity.START)
        com.msi.openchat.core.motion.AppMotion.animateOverflowPopupContent(popupB.cardHomeOverflowMenu)
    }

    private fun styleOverflowPopup(popupB: PopupHomeOverflowBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val h = resolved.home
        GlassEffectStyler.stylePopupMenuContainer(
            view = popupB.cardHomeOverflowMenu,
            resolved = resolved,
            hostWindow = activity?.window,
            cornerRadiusDp = 16f
        )
        popupB.dividerHomeOverflow.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 130))
        popupB.labelHomeOverflowRequests.setTextColor(g.primaryText)
        popupB.labelHomeOverflowSettings.setTextColor(g.primaryText)
        popupB.iconHomeOverflowRequests.imageTintList = ColorStateList.valueOf(h.toolbarRequestsIcon)
        popupB.iconHomeOverflowSettings.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)
        popupB.badgeHomeOverflowRequests.backgroundTintList = ColorStateList.valueOf(h.badgeBg)
        popupB.badgeHomeOverflowRequests.setTextColor(h.badgeText)
    }

    private fun syncOverflowBadge(popupB: PopupHomeOverflowBinding, pendingCount: Int) {
        if (pendingCount > 0) {
            popupB.badgeHomeOverflowRequests.text = pendingCount.toString()
            popupB.badgeHomeOverflowRequests.visibility = View.VISIBLE
        } else {
            popupB.badgeHomeOverflowRequests.visibility = View.GONE
        }
    }

    private fun dismissOverflowMenu() {
        overflowPopup?.dismiss()
        overflowPopup = null
        overflowBinding = null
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
        GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        HomeThemeAdapter.apply(binding, resolved)
                        overflowBinding?.let { styleOverflowPopup(it, resolved) }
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
                        if (isSelecting) {
                            dismissOverflowMenu()
                            binding.textSelectionCount.text = getString(R.string.home_selection_count, selectedCount)
                            val ctx = requireContext()
                            val allMuted = state.selectedConversationIds.all {
                                com.msi.openchat.core.notification.ConversationMuteManager.isMuted(ctx, it)
                            }
                            binding.btnSelectionMute.setImageResource(
                                if (allMuted) R.drawable.ic_notifications_24 else R.drawable.ic_notifications_off_24
                            )
                        }
                        val normalVis = if (isSelecting) View.GONE else View.VISIBLE
                        val selVis = if (isSelecting) View.VISIBLE else View.GONE
                        if (binding.layoutHomeToolbarNormal.visibility != normalVis) {
                            binding.layoutHomeToolbarNormal.visibility = normalVis
                            binding.layoutHomeToolbarSelection.visibility = selVis
                            binding.layoutSearchBox.visibility = normalVis
                        }
                        val canDelete = !state.isDeletingConversations
                        if (binding.btnSelectionDelete.isEnabled != canDelete) {
                            binding.btnSelectionDelete.isEnabled = canDelete
                        }

                        if (state.pendingRequestCount > 0) {
                            val badgeText = state.pendingRequestCount.toString()
                            if (binding.badgeRequestCount.text?.toString() != badgeText) {
                                binding.badgeRequestCount.text = badgeText
                            }
                            if (binding.badgeRequestCount.visibility != View.VISIBLE) {
                                binding.badgeRequestCount.visibility = View.VISIBLE
                            }
                        } else if (binding.badgeRequestCount.visibility != View.GONE) {
                            binding.badgeRequestCount.visibility = View.GONE
                        }
                        overflowBinding?.let { syncOverflowBadge(it, state.pendingRequestCount) }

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
        dismissOverflowMenu()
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
                2 -> VideoCallsTabFragment()
                3 -> FriendsTabFragment()
                else -> ChatsTabFragment()
            }
        }
    }

    companion object {
        private const val ARG_REQUEST_NOTIFICATION_SETUP = "arg_request_notification_setup"

        fun newInstance(requestNotificationSetup: Boolean = false): HomeFragment {
            return HomeFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_REQUEST_NOTIFICATION_SETUP, requestNotificationSetup)
                }
            }
        }

        internal fun tabIndexForMenu(itemId: Int): Int {
            return when (itemId) {
                R.id.nav_chats -> 0
                R.id.nav_calls -> 1
                R.id.nav_video_calls -> 2
                R.id.nav_friends -> 3
                else -> 0
            }
        }

        internal fun menuIdForTab(position: Int): Int {
            return when (position) {
                0 -> R.id.nav_chats
                1 -> R.id.nav_calls
                2 -> R.id.nav_video_calls
                3 -> R.id.nav_friends
                else -> R.id.nav_chats
            }
        }
    }
}
