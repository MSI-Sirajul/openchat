package com.msi.openchat.feature.chat

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentNewChatBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.adapter.FriendAdapter
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import com.msi.openchat.feature.home.HomeViewModel
import kotlinx.coroutines.launch

class NewChatFragment : Fragment() {

    private var _binding: FragmentNewChatBinding? = null
    private val binding get() = _binding!!
    private val homeViewModel: HomeViewModel by activityViewModels()

    private lateinit var friendAdapter: FriendAdapter
    private var allFriends: List<Friendship> = emptyList()
    private var lastSubmittedFriends: List<Friendship>? = null
    private var searchQuery: String = ""
    private var latestAccentColor: Int? = null
    private var isEmptyVisible: Boolean = false
    private val pickerMode: String
        get() = arguments?.getString(ARG_MODE) ?: MODE_CHAT

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNewChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupInsets()
        setupToolbar()
        setupRecyclerView()
        setupActions()
        observeFriends()
    }

    private fun setupInsets() {
        val tbLeft = binding.toolbarNewChat.paddingLeft
        val tbTop = binding.toolbarNewChat.paddingTop
        val tbRight = binding.toolbarNewChat.paddingRight
        val tbBottom = binding.toolbarNewChat.paddingBottom

        val listLeft = binding.recyclerNewChatContacts.paddingLeft
        val listTop = binding.recyclerNewChatContacts.paddingTop
        val listRight = binding.recyclerNewChatContacts.paddingRight
        val listBottom = binding.recyclerNewChatContacts.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.toolbarNewChat.setPadding(tbLeft, tbTop + topBars.top, tbRight, tbBottom)
            binding.recyclerNewChatContacts.setPadding(listLeft, listTop, listRight, listBottom + navBars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun setupToolbar() {
        val titleRes = when (pickerMode) {
            MODE_AUDIO_CALL -> R.string.new_chat_audio_call_title
            MODE_VIDEO_CALL -> R.string.new_chat_video_call_title
            MODE_FRIENDS -> R.string.new_chat_friends_title
            else -> R.string.new_chat_select_contact
        }
        binding.textNewChatTitle.setText(titleRes)

        binding.toolbarNewChat.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        binding.btnSearchToggle.setOnClickListener {
            val isVisible = binding.layoutSearchBox.visibility == View.VISIBLE
            binding.layoutSearchBox.visibility = if (isVisible) View.GONE else View.VISIBLE
            if (!isVisible) {
                binding.etSearchContacts.requestFocus()
            } else {
                binding.etSearchContacts.setText("")
                searchQuery = ""
                filterList()
            }
        }

        binding.etSearchContacts.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty().trim().lowercase()
                filterList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupRecyclerView() {
        val isDark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

        friendAdapter = FriendAdapter(
            isDark = isDark,
            onAudioCallClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null && !friend.isDeleted) {
                    val name = friend.getResolvedName().ifBlank { getString(R.string.common_friend) }
                    val ctx = requireContext()
                    parentFragmentManager.popBackStack()
                    AudioCallActivity.startOutgoing(
                        context = ctx,
                        contactId = friend.id,
                        contactName = name
                    )
                }
            },
            onVideoCallClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null && !friend.isDeleted) {
                    val name = friend.getResolvedName().ifBlank { getString(R.string.common_friend) }
                    val ctx = requireContext()
                    parentFragmentManager.popBackStack()
                    VideoCallActivity.startOutgoing(
                        context = ctx,
                        peerId = friend.id,
                        peerName = name
                    )
                }
            },
            onFriendClick = { friendship ->
                val friend = friendship.friendProfile
                if (friend != null) {
                    val currentUid = ServiceLocator.sessionManager.getUserId().orEmpty()
                    val convId = if (currentUid < friend.id) "direct_${currentUid}_${friend.id}" else "direct_${friend.id}_${currentUid}"
                    val name = friend.getResolvedName().ifBlank { getString(R.string.common_friend) }

                    // Pop NewChatFragment from backstack then navigate to chat
                    parentFragmentManager.popBackStack()
                    (activity as? MainActivity)?.navigateToChat(convId, name, friend.id)
                }
            }
        )

        binding.recyclerNewChatContacts.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = friendAdapter
            com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = true)
        }
    }

    private fun setupActions() {
        binding.btnActionNewContact.setOnClickListener {
            (activity as? MainActivity)?.navigateToAddFriends()
        }

        binding.btnEmptyFindFriends.setOnClickListener {
            (activity as? MainActivity)?.navigateToAddFriends()
        }

        binding.btnActionNewGroup.setOnClickListener {
            (activity as? MainActivity)?.navigateToAddFriends()
        }
    }

    private fun observeFriends() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        if (_binding != null) applyTheme(resolved)
                    }
                }
                launch {
                    homeViewModel.uiState.collect { state ->
                        if (lastSubmittedFriends === state.friends) return@collect
                        lastSubmittedFriends = state.friends
                        allFriends = state.friends
                        filterList()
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
        binding.toolbarNewChat.setBackgroundColor(barBg)
        binding.toolbarNewChat.setNavigationIconTint(g.primaryText)
        binding.textNewChatTitle.setTextColor(g.primaryText)
        binding.textContactCount.setTextColor(g.secondaryText)
        binding.btnSearchToggle.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.textSectionHeader.setTextColor(g.secondaryText)
        binding.etSearchContacts.setTextColor(g.primaryText)
        binding.etSearchContacts.setHintTextColor(g.secondaryText)
        com.msi.openchat.core.theme.GlassEffectStyler.styleSurface(
            view = binding.cardEmptyContacts,
            resolved = resolved,
            customBg = g.surfaceVariant,
            cornerRadiusDp = 36f,
            strokeWidthDp = 0f
        )
        friendAdapter.updateTheme(resolved)
        latestAccentColor = g.primary
        syncEmptyStateLottie()
    }

    private fun filterList() {
        val filtered = if (searchQuery.isBlank()) {
            allFriends
        } else {
            allFriends.filter {
                val resolved = it.friendProfile?.getResolvedName().orEmpty().lowercase()
                val name = it.friendProfile?.displayName.orEmpty().lowercase()
                val user = it.friendProfile?.username.orEmpty().lowercase()
                resolved.contains(searchQuery) || name.contains(searchQuery) || user.contains(searchQuery)
            }
        }

        friendAdapter.submitList(filtered)
        val count = allFriends.size
        binding.textContactCount.text = if (count == 1) {
            getString(R.string.new_chat_contact_count_one)
        } else {
            getString(R.string.new_chat_contact_count_many, count)
        }

        val isEmpty = filtered.isEmpty()
        isEmptyVisible = isEmpty
        val emptyVis = if (isEmpty) View.VISIBLE else View.GONE
        val listVis = if (isEmpty) View.GONE else View.VISIBLE
        if (binding.layoutEmptyContacts.visibility != emptyVis) {
            binding.layoutEmptyContacts.visibility = emptyVis
            binding.recyclerNewChatContacts.visibility = listVis
        }
        syncEmptyStateLottie()
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieEmptyContacts,
            fallbackView = b.cardEmptyContacts,
            rawRes = R.raw.lottie_empty_chats,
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
        com.msi.openchat.core.motion.AppMotion.pauseLottie(_binding?.lottieEmptyContacts)
    }

    override fun onDestroyView() {
        com.msi.openchat.core.motion.AppMotion.releaseLottie(_binding?.lottieEmptyContacts)
        lastSubmittedFriends = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val ARG_MODE = "arg_picker_mode"
        const val MODE_CHAT = "chat"
        const val MODE_AUDIO_CALL = "audio_call"
        const val MODE_VIDEO_CALL = "video_call"
        const val MODE_FRIENDS = "friends"

        fun newInstance(mode: String = MODE_CHAT): NewChatFragment = NewChatFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_MODE, mode)
            }
        }
    }
}
