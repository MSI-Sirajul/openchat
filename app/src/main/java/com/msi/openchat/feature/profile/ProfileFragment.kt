package com.msi.openchat.feature.profile

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import coil.transform.CircleCropTransformation
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentProfileBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.presence.PresenceHelper
import com.msi.openchat.core.theme.ProfileThemeAdapter
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.Profile
import kotlinx.coroutines.launch

class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!

    private lateinit var userId: String
    private var lastRenderedEditMode: Boolean = false
    private var lastRenderedAvatarKey: Any? = null
    private var activeProfilePopup: PopupWindow? = null

    private val profileViewModel: ProfileViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ProfileViewModel(userId) as T
            }
        }
    }

    private val cancelEditBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            profileViewModel.setEditMode(false)
        }
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            profileViewModel.setPendingAvatar(uri)
            profileViewModel.setEditMode(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        userId = arguments?.getString(ARG_USER_ID, "").orEmpty()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, cancelEditBackCallback)

        setupInsets()
        setupButtons()
        observeViewModel()
    }

    private fun setupInsets() {
        val content = binding.profileScrollView.getChildAt(0) ?: return
        val baseLeft = content.paddingLeft
        val baseTop = content.paddingTop
        val baseRight = content.paddingRight
        val baseBottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            content.setPadding(baseLeft, baseTop + topBars.top, baseRight, baseBottom + navBars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener {
            if (profileViewModel.uiState.value.isEditMode) {
                profileViewModel.setEditMode(false)
            } else {
                parentFragmentManager.popBackStack()
            }
        }

        binding.btnProfileMenu.setOnClickListener {
            showProfileMenu()
        }

        binding.btnEditProfile.setOnClickListener {
            if (profileViewModel.uiState.value.isEditMode) {
                val name = binding.etEditName.text?.toString().orEmpty()
                val username = binding.etEditUsername.text?.toString().orEmpty()
                val bio = binding.etEditBio.text?.toString().orEmpty()
                val phone = binding.etEditPhone.text?.toString().orEmpty()

                profileViewModel.saveProfile(
                    displayName = name,
                    username = username,
                    bio = bio,
                    phoneNumber = phone,
                    context = requireContext()
                )
            } else {
                profileViewModel.setEditMode(true)
            }
        }

        binding.btnCancelEdit.setOnClickListener {
            profileViewModel.setEditMode(false)
        }

        val avatarPickerClick = View.OnClickListener {
            if (profileViewModel.uiState.value.isSelf) {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }
        binding.btnChangePhoto.setOnClickListener(avatarPickerClick)
        binding.imgProfileAvatar.setOnClickListener(avatarPickerClick)
    }

    private fun showProfileMenu() {
        if (!profileViewModel.uiState.value.isSelf) return
        activeProfilePopup?.dismiss()
        val isEditing = profileViewModel.uiState.value.isEditMode
        val items = listOf(
            com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_EDIT_TOGGLE,
                title = getString(if (isEditing) R.string.profile_cancel_editing_cd else R.string.profile_edit_button),
                iconRes = if (isEditing) R.drawable.ic_close_24 else R.drawable.ic_edit_24
            ) {
                profileViewModel.toggleEditMode()
            },
            com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_LOGOUT,
                title = getString(R.string.profile_logout_button),
                iconRes = R.drawable.outline_login_24,
                dividerAbove = true
            ) {
                showLogoutConfirmationDialog()
            },
            com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_DELETE_ACCOUNT,
                title = getString(R.string.profile_delete_account_button),
                iconRes = R.drawable.ic_delete_24,
                isDestructive = true
            ) {
                showDeleteAccountConfirmationDialog()
            }
        )
        activeProfilePopup = com.msi.openchat.core.ui.OverflowMenuPopup.show(
            anchor = binding.btnProfileMenu,
            items = items,
            hostWindow = activity?.window
        ) {
            activeProfilePopup = null
        }
    }

    private fun showLogoutConfirmationDialog() {
        val dlg = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.settings_logout))
            .setMessage(getString(R.string.settings_logout_confirm))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.settings_logout)) { _, _ ->
                profileViewModel.logout()
            }
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun showDeleteAccountConfirmationDialog() {
        val dlg = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.profile_delete_account_confirm_title))
            .setMessage(getString(R.string.profile_delete_account_confirm_message))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.profile_delete_account_button)) { _, _ ->
                profileViewModel.deleteAccount()
            }
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun showUnfriendConfirmationDialog(displayName: String) {
        val dlg = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.profile_unfriend_confirm_title, displayName))
            .setMessage(getString(R.string.profile_unfriend_confirm_message, displayName))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.profile_action_unfriend)) { _, _ ->
                profileViewModel.unfriendUser()
            }
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun showDeleteAccountReauthDialog() {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padTop = (8 * density).toInt()

        val til = TextInputLayout(
            ctx,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            hint = getString(R.string.profile_delete_account_password_hint)
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        val editText = TextInputEditText(til.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        til.addView(editText)

        val container = FrameLayout(ctx).apply {
            setPadding(padH, padTop, padH, 0)
            addView(til)
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(getString(R.string.profile_delete_account_reauth_title))
            .setMessage(getString(R.string.profile_delete_account_reauth_message))
            .setView(container)
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.profile_delete_account_button), null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pwd = editText.text?.toString().orEmpty()
                if (pwd.isBlank()) {
                    til.error = getString(R.string.auth_incorrect_credentials)
                    return@setOnClickListener
                }
                dialog.dismiss()
                profileViewModel.deleteAccount(pwd)
            }
        }
        dialog.show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(ctx, dialog)
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        applyProfileTheme(resolved)
                    }
                }
                launch {
                    profileViewModel.uiState.collect { state ->
                        renderState(state)
                    }
                }
            }
        }
    }

    private fun applyProfileTheme(resolved: ResolvedTheme) {
        ProfileThemeAdapter.apply(binding, resolved)
        (activity as? MainActivity)?.syncStatusBarColor()
    }

    private fun renderState(state: ProfileUiState) {
        cancelEditBackCallback.isEnabled = state.isEditMode && state.isSelf

        binding.progressProfile.visibility =
            if (state.isLoading || state.isAccountActionInProgress) View.VISIBLE else View.GONE
        binding.btnEditProfile.isEnabled = !state.isSaving && !state.isAccountActionInProgress
        binding.btnCancelEdit.isEnabled = !state.isSaving && !state.isAccountActionInProgress
        binding.layoutAvatarUploadProgress.visibility =
            if (state.isUploadingAvatar) View.VISIBLE else View.GONE

        state.profile?.let { profile ->
            renderProfileData(profile, state)
        }

        if (state.requiresDeleteReauth) {
            profileViewModel.dismissReauthPrompt()
            showDeleteAccountReauthDialog()
        }

        state.errorMessage?.let { error ->
            Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show()
            profileViewModel.clearMessages()
        }
        state.successMessage?.let { success ->
            Toast.makeText(requireContext(), success, Toast.LENGTH_SHORT).show()
            profileViewModel.clearMessages()
        }

        if (state.isAccountSignedOutOrDeleted) {
            (activity as? MainActivity)?.navigateToAuth()
        }
    }

    private fun renderProfileData(profile: Profile, state: ProfileUiState) {
        if (!state.isSelf && profile.isDeleted) {
            lastRenderedEditMode = false
            if (lastRenderedAvatarKey != R.drawable.ic_profile_avatar_placeholder || binding.imgProfileAvatar.drawable == null) {
                lastRenderedAvatarKey = R.drawable.ic_profile_avatar_placeholder
                binding.imgProfileAvatar.setImageResource(R.drawable.ic_profile_avatar_placeholder)
            }
            binding.txtProfileName.text = getString(R.string.home_openchat_user)
            binding.txtProfileUsername.visibility = View.GONE
            binding.profileDetailsCard.visibility = View.GONE
            binding.cardProfileEditForm.visibility = View.GONE
            binding.cardProfileUnavailable.visibility = View.VISIBLE
            binding.btnProfileMenu.visibility = View.GONE
            binding.btnChangePhoto.visibility = View.GONE
            binding.btnEditProfile.visibility = View.GONE
            binding.btnCancelEdit.visibility = View.GONE
            binding.layoutOtherUserActions.visibility = View.GONE
            binding.btnProfileUnfriend.visibility = View.GONE
            binding.btnProfileAddFriend.visibility = View.GONE
            return
        }

        binding.cardProfileUnavailable.visibility = View.GONE

        val name = profile.displayName.ifBlank { profile.username ?: getString(R.string.common_user) }
        val username = profile.username.orEmpty()
        val bio = profile.bio?.takeIf { it.isNotBlank() } ?: getString(R.string.profile_default_bio)
        val email = profile.email?.takeIf { it.isNotBlank() }
            ?: (ServiceLocator.sessionManager.getUserEmail() ?: getString(R.string.profile_not_provided))

        // Avatar rendering: pending local URI -> remote avatar URL -> placeholder icon
        val remoteAvatarUrl = AvatarHelper.resolveAvatarUrl(profile)
        val avatarKey: Any = state.pendingAvatarUri ?: remoteAvatarUrl ?: R.drawable.ic_profile_avatar_placeholder
        if (lastRenderedAvatarKey != avatarKey || binding.imgProfileAvatar.drawable == null) {
            lastRenderedAvatarKey = avatarKey
            if (state.pendingAvatarUri != null) {
                binding.imgProfileAvatar.load(state.pendingAvatarUri) {
                    crossfade(true)
                    placeholder(R.drawable.ic_profile_avatar_placeholder)
                    error(R.drawable.ic_profile_avatar_placeholder)
                    fallback(R.drawable.ic_profile_avatar_placeholder)
                    transformations(CircleCropTransformation())
                }
            } else if (!remoteAvatarUrl.isNullOrBlank()) {
                binding.imgProfileAvatar.load(remoteAvatarUrl) {
                    crossfade(true)
                    placeholder(R.drawable.ic_profile_avatar_placeholder)
                    error(R.drawable.ic_profile_avatar_placeholder)
                    fallback(R.drawable.ic_profile_avatar_placeholder)
                    transformations(CircleCropTransformation())
                }
            } else {
                binding.imgProfileAvatar.setImageResource(R.drawable.ic_profile_avatar_placeholder)
            }
        }

        // Top hero name & username
        binding.txtProfileName.text = name
        if (username.isNotBlank()) {
            binding.txtProfileUsername.visibility = View.VISIBLE
            binding.txtProfileUsername.text = getString(R.string.common_handle_format, username)
        } else {
            binding.txtProfileUsername.visibility = View.GONE
        }

        // Details card rows
        binding.itemProfileName.profileNameValue.text = name
        binding.itemProfileUsername.profileUsernameValue.text =
            username.ifBlank { getString(R.string.profile_not_provided) }
        binding.itemProfileEmail.profileEmailValue.text = email
        binding.itemProfileBio.profileBioValue.text = bio

        val isOnline = PresenceHelper.isUserOnline(profile)
        val statusColor = ContextCompat.getColor(
            requireContext(),
            if (isOnline) R.color.openchat_online else R.color.openchat_muted
        )
        binding.itemProfileStatus.profileDetailStatus.text =
            if (isOnline) getString(R.string.chat_status_online) else PresenceHelper.formatPresenceStatus(profile)
        binding.itemProfileStatus.profileDetailStatus.setTextColor(statusColor)
        binding.itemProfileStatus.profileStatusDot.backgroundTintList = ColorStateList.valueOf(statusColor)

        if (state.isSelf) {
            binding.btnProfileMenu.visibility = View.VISIBLE
            binding.btnChangePhoto.visibility = View.VISIBLE
            binding.layoutOtherUserActions.visibility = View.GONE
            binding.btnProfileUnfriend.visibility = View.GONE
            binding.btnProfileAddFriend.visibility = View.GONE
            binding.btnEditProfile.visibility = View.VISIBLE

            if (lastRenderedEditMode != state.isEditMode) {
                if (!com.msi.openchat.core.motion.AppMotion.isSystemReducedMotion(requireContext())) {
                    val contentParent = binding.profileDetailsCard.parent as? ViewGroup
                    if (contentParent != null) {
                        androidx.transition.TransitionManager.beginDelayedTransition(
                            contentParent,
                            androidx.transition.AutoTransition().apply {
                                duration = 180L
                            }
                        )
                    }
                }
                if (!state.isEditMode) {
                    hideKeyboard()
                }
            }

            if (state.isEditMode) {
                binding.txtProfilePhotoHint.visibility = View.VISIBLE
                binding.profileDetailsCard.visibility = View.GONE
                binding.cardProfileEditForm.visibility = View.VISIBLE
                binding.btnCancelEdit.visibility = View.VISIBLE
                binding.btnEditProfile.text = getString(R.string.profile_save_button)
                binding.btnEditProfile.setIconResource(R.drawable.ic_check_24)

                if (!lastRenderedEditMode) {
                    binding.etEditName.setText(profile.displayName)
                    binding.etEditUsername.setText(username)
                    binding.etEditBio.setText(profile.bio.orEmpty())
                    binding.etEditPhone.setText(profile.phoneNumber.orEmpty())
                }
            } else {
                binding.txtProfilePhotoHint.visibility = View.GONE
                binding.profileDetailsCard.visibility = View.VISIBLE
                binding.cardProfileEditForm.visibility = View.GONE
                binding.btnCancelEdit.visibility = View.GONE
                binding.btnEditProfile.text = getString(R.string.profile_edit_button)
                binding.btnEditProfile.setIconResource(R.drawable.ic_edit_24)
            }
            lastRenderedEditMode = state.isEditMode
        } else {
            lastRenderedEditMode = false
            binding.txtProfilePhotoHint.visibility = View.GONE
            binding.btnProfileMenu.visibility = View.GONE
            binding.btnChangePhoto.visibility = View.GONE
            binding.btnEditProfile.visibility = View.GONE
            binding.btnCancelEdit.visibility = View.GONE
            binding.cardProfileEditForm.visibility = View.GONE
            binding.profileDetailsCard.visibility = View.VISIBLE
            binding.layoutOtherUserActions.visibility = View.VISIBLE

            binding.btnProfileChat.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    when (val res = ServiceLocator.chatRepository.getOrCreateConversation(profile.id)) {
                        is Resource.Success -> {
                            (activity as? MainActivity)?.navigateToChat(
                                conversationId = res.data.id,
                                contactName = name,
                                contactId = profile.id
                            )
                        }
                        is Resource.Error -> {
                            Toast.makeText(requireContext(), res.message, Toast.LENGTH_SHORT).show()
                        }
                        else -> Unit
                    }
                }
            }

            binding.btnProfileCall.setOnClickListener {
                com.msi.openchat.feature.calls.AudioCallActivity.startOutgoing(
                    context = requireContext(),
                    contactId = profile.id,
                    contactName = name
                )
            }

            if (state.isFriend) {
                binding.btnProfileUnfriend.visibility = View.VISIBLE
                binding.btnProfileUnfriend.isEnabled = !state.isFriendActionInProgress
                binding.btnProfileAddFriend.visibility = View.GONE
                binding.btnProfileUnfriend.setOnClickListener {
                    showUnfriendConfirmationDialog(name)
                }
            } else {
                binding.btnProfileUnfriend.visibility = View.GONE
                binding.btnProfileAddFriend.visibility = View.VISIBLE
                if (state.hasPendingFriendRequest) {
                    binding.btnProfileAddFriend.text = getString(R.string.profile_action_request_sent)
                    binding.btnProfileAddFriend.isEnabled = false
                } else {
                    binding.btnProfileAddFriend.text = getString(R.string.profile_action_add_friend)
                    binding.btnProfileAddFriend.isEnabled = !state.isFriendActionInProgress
                }
                binding.btnProfileAddFriend.setOnClickListener {
                    profileViewModel.sendFriendRequest()
                }
            }
        }
    }

    override fun onPause() {
        activeProfilePopup?.dismiss()
        activeProfilePopup = null
        super.onPause()
    }

    private fun hideKeyboard() {
        val currentFocus = activity?.currentFocus ?: binding.root
        val imm = context?.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
            as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(currentFocus.windowToken, 0)
        currentFocus.clearFocus()
    }

    override fun onDestroyView() {
        activeProfilePopup?.dismiss()
        activeProfilePopup = null
        super.onDestroyView()
        lastRenderedEditMode = false
        lastRenderedAvatarKey = null
        _binding = null
    }

    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val MENU_EDIT_TOGGLE = 1
        private const val MENU_LOGOUT = 2
        private const val MENU_DELETE_ACCOUNT = 3

        fun newInstance(userId: String): ProfileFragment {
            return ProfileFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_USER_ID, userId)
                }
            }
        }
    }
}
