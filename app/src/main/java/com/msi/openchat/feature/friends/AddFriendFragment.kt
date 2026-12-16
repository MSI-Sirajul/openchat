package com.msi.openchat.feature.friends

import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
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
import com.example.R
import com.example.databinding.FragmentAddFriendBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.adapter.UserSearchAdapter
import kotlinx.coroutines.launch

class AddFriendFragment : Fragment() {

    private var _binding: FragmentAddFriendBinding? = null
    private val binding get() = _binding!!

    private val addFriendViewModel: AddFriendViewModel by viewModels()
    private lateinit var searchAdapter: UserSearchAdapter
    private var latestAccentColor: Int? = null
    private var isEmptyVisible: Boolean = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAddFriendBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupInsets()
        binding.toolbarAddFriend.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        searchAdapter = UserSearchAdapter { profile ->
            addFriendViewModel.sendFriendRequest(profile)
        }

        binding.recyclerUserSearch.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = searchAdapter
            com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = true)
        }

        binding.etSearchUsers.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                addFriendViewModel.onSearchQueryChanged(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        observeViewModel()
    }

    private fun setupInsets() {
        val tbLeft = binding.toolbarAddFriend.paddingLeft
        val tbTop = binding.toolbarAddFriend.paddingTop
        val tbRight = binding.toolbarAddFriend.paddingRight
        val tbBottom = binding.toolbarAddFriend.paddingBottom

        val listLeft = binding.recyclerUserSearch.paddingLeft
        val listTop = binding.recyclerUserSearch.paddingTop
        val listRight = binding.recyclerUserSearch.paddingRight
        val listBottom = binding.recyclerUserSearch.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.toolbarAddFriend.setPadding(tbLeft, tbTop + topBars.top, tbRight, tbBottom)
            binding.recyclerUserSearch.setPadding(listLeft, listTop, listRight, listBottom + navBars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private var hasResumedOnce = false

    override fun onResume() {
        super.onResume()
        if (hasResumedOnce) {
            addFriendViewModel.refreshSearch()
        }
        hasResumedOnce = true
        if (isEmptyVisible) syncEmptyStateLottie()
    }

    override fun onPause() {
        super.onPause()
        com.msi.openchat.core.motion.AppMotion.pauseLottie(_binding?.lottieEmptySearch)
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
                    addFriendViewModel.uiState.collect { state ->
                        val progVis = if (state.isSearching) View.VISIBLE else View.GONE
                        if (binding.progressUserSearch.visibility != progVis) {
                            binding.progressUserSearch.visibility = progVis
                        }

                        searchAdapter.submitList(state.searchResults)

                        val isEmpty = !state.isSearching && state.searchResults.isEmpty()
                        isEmptyVisible = isEmpty
                        val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
                        if (binding.layoutEmptySearch.visibility != emptyVis) {
                            binding.layoutEmptySearch.visibility = emptyVis
                            binding.textEmptySearch.visibility = emptyVis
                        }
                        syncEmptyStateLottie()

                        state.errorMessage?.let { error ->
                            Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show()
                            addFriendViewModel.clearMessages()
                        }
                        state.successMessage?.let { success ->
                            Toast.makeText(requireContext(), success, Toast.LENGTH_SHORT).show()
                            addFriendViewModel.clearMessages()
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
        binding.toolbarAddFriend.setBackgroundColor(barBg)
        binding.toolbarAddFriend.setTitleTextColor(g.primaryText)
        binding.toolbarAddFriend.setNavigationIconTint(g.primaryText)
        binding.etSearchUsers.setTextColor(g.primaryText)
        binding.etSearchUsers.setHintTextColor(g.secondaryText)
        binding.textEmptySearch.setTextColor(g.secondaryText)
        com.msi.openchat.core.theme.GlassEffectStyler.styleSurface(
            view = binding.cardEmptySearch,
            resolved = resolved,
            customBg = g.surfaceVariant,
            cornerRadiusDp = 36f,
            strokeWidthDp = 0f
        )
        searchAdapter.updateTheme(resolved)
        latestAccentColor = g.primary
        syncEmptyStateLottie()
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieEmptySearch,
            fallbackView = b.cardEmptySearch,
            rawRes = R.raw.lottie_empty_friends,
            visible = isEmptyVisible,
            accentColor = latestAccentColor,
            playWhenVisible = isResumed
        )
    }

    override fun onDestroyView() {
        com.msi.openchat.core.motion.AppMotion.releaseLottie(_binding?.lottieEmptySearch)
        super.onDestroyView()
        hasResumedOnce = false
        _binding = null
    }

    companion object {
        fun newInstance(): AddFriendFragment = AddFriendFragment()
    }
}
