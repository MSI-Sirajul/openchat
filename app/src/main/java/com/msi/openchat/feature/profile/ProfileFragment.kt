package com.msi.openchat.feature.profile

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.text.InputType
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentProfileBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.presence.PresenceHelper
import com.msi.openchat.data.model.Profile
import kotlinx.coroutines.launch

/**
 * ProfileFragment
 *
 * Implements modern left-aligned Material 3 layout:
 * - Top: left-aligned row with avatar on the left, name and username to its right, and edit pencil button.
 * - Details: left-aligned About/Bio, Phone number, and read-only locked Email.
 * - Inline edit mode: editing directly on layout with toolbar Save button.
 * - Fresh data loading on open (bypassing stale cache).
 * - Custom avatar photo picker with upload to 'avatars' storage bucket.
 */
class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!

    private lateinit var userId: String

    private val profileViewModel: ProfileViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ProfileViewModel(userId) as T
            }
        }
    }

    // Zero-permission modern Android Photo Picker: previews locally, uploads strictly on Save
    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            profileViewModel.setPendingAvatar(uri)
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

        binding.toolbarProfile.setNavigationOnClickListener {
            if (profileViewModel.uiState.value.isEditMode) {
                profileViewModel.setEditMode(false)
            } else {
                parentFragmentManager.popBackStack()
            }
        }

        setupButtons()
        observeViewModel()
    }

    private fun setupButtons() {
        // Toolbar Save button (visible only in edit mode)
        binding.btnProfileSave.setOnClickListener {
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
        }

        // Edit pencil icon on the right side of the profile header
        binding.btnProfileEdit.setOnClickListener {
            profileViewModel.toggleEditMode()
        }

        // Avatar click to pick photo in edit mode
        val avatarClickListener = View.OnClickListener {
            if (profileViewModel.uiState.value.isEditMode) {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }
        binding.layoutAvatarContainer.setOnClickListener(avatarClickListener)
        binding.badgeEditAvatar.setOnClickListener(avatarClickListener)

        binding.btnProfileLogout.setOnClickListener {
            showLogoutConfirmationDialog()
        }

        binding.btnProfileDeleteAccount.setOnClickListener {
            showDeleteAccountConfirmationDialog()
        }
    }

    private fun showLogoutConfirmationDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.settings_logout))
            .setMessage(getString(R.string.settings_logout_confirm))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.settings_logout)) { _, _ ->
                profileViewModel.logout()
            }
            .show()
    }

    private fun showDeleteAccountConfirmationDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.profile_delete_account_confirm_title))
            .setMessage(getString(R.string.profile_delete_account_confirm_message))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.profile_delete_account_button)) { _, _ ->
                profileViewModel.deleteAccount()
            }
            .show()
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
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    profileViewModel.uiState.collect { state ->
                        renderState(state)
                    }
                }
            }
        }
    }

    private fun renderState(state: ProfileUiState) {
        // Loading state
        binding.progressProfile.visibility = if (state.isLoading || state.isAccountActionInProgress) View.VISIBLE else View.GONE
        binding.btnProfileSave.isEnabled = !state.isSaving && !state.isAccountActionInProgress
        binding.btnProfileLogout.isEnabled = !state.isAccountActionInProgress
        binding.btnProfileDeleteAccount.isEnabled = !state.isAccountActionInProgress

        // Avatar upload progress overlay
        binding.layoutAvatarUploadProgress.visibility = if (state.isUploadingAvatar) View.VISIBLE else View.GONE

        state.profile?.let { profile ->
            renderProfileData(profile, state)
        }

        if (state.requiresDeleteReauth) {
            profileViewModel.dismissReauthPrompt()
            showDeleteAccountReauthDialog()
        }

        // Error and success messages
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
        val name = profile.displayName.ifBlank { profile.username ?: getString(R.string.common_user) }
        val username = profile.username.orEmpty()
        val bio = profile.bio?.takeIf { it.isNotBlank() } ?: getString(R.string.profile_default_bio)
        val phone = profile.phoneNumber?.takeIf { it.isNotBlank() } ?: getString(R.string.profile_not_provided)
        val email = profile.email?.takeIf { it.isNotBlank() }
            ?: (ServiceLocator.sessionManager.getUserEmail() ?: getString(R.string.profile_not_provided))

        // 1. Avatar rendering: local preview if pending, otherwise remote avatarUrl with default icon fallback
        if (state.pendingAvatarUri != null) {
            com.msi.openchat.core.ui.AvatarHelper.previewAvatar(
                imageView = binding.imgProfileAvatar,
                letterTextView = binding.textProfileAvatar,
                imageUri = state.pendingAvatarUri
            )
        } else {
            com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                imageView = binding.imgProfileAvatar,
                letterTextView = binding.textProfileAvatar,
                avatarUrl = profile.avatarUrl ?: profile.avatar,
                displayName = name
            )
        }

        // Presence indicator
        val isOnline = PresenceHelper.isUserOnline(profile)
        binding.dotProfileOnline.visibility = if (isOnline && !state.isSelf) View.VISIBLE else View.GONE
        binding.textProfileStatus.text = if (isOnline) getString(R.string.chat_status_online) else PresenceHelper.formatPresenceStatus(profile)

        // 2. Read-only locked email
        binding.textProfileEmail.text = email

        // 3. Edit vs View mode rendering
        if (state.isSelf) {
            binding.btnProfileEdit.visibility = View.VISIBLE
            binding.layoutOtherUserActions.visibility = View.GONE

            binding.layoutSelfAccountActions.visibility = if (state.isEditMode) View.GONE else View.VISIBLE

            if (state.isEditMode) {
                // Toolbar & Edit controls
                binding.btnProfileSave.visibility = View.VISIBLE
                binding.badgeEditAvatar.visibility = View.VISIBLE
                binding.btnProfileEdit.contentDescription = getString(R.string.profile_cancel_editing_cd)

                // Switch top header to edit text fields
                binding.layoutHeaderViewMode.visibility = View.GONE
                binding.layoutHeaderEditMode.visibility = View.VISIBLE

                if (binding.etEditName.text.isNullOrBlank()) {
                    binding.etEditName.setText(profile.displayName)
                }
                if (binding.etEditUsername.text.isNullOrBlank()) {
                    binding.etEditUsername.setText(username)
                }

                // Switch details to edit text fields
                binding.textProfileBio.visibility = View.GONE
                binding.tilEditBio.visibility = View.VISIBLE
                if (binding.etEditBio.text.isNullOrBlank()) {
                    binding.etEditBio.setText(profile.bio.orEmpty())
                }

                binding.textProfilePhone.visibility = View.GONE
                binding.tilEditPhone.visibility = View.VISIBLE
                if (binding.etEditPhone.text.isNullOrBlank()) {
                    binding.etEditPhone.setText(profile.phoneNumber.orEmpty())
                }
            } else {
                // View mode for current user
                binding.btnProfileSave.visibility = View.GONE
                binding.badgeEditAvatar.visibility = View.GONE
                binding.btnProfileEdit.contentDescription = getString(R.string.profile_edit_profile_cd)

                // Top header view
                binding.layoutHeaderViewMode.visibility = View.VISIBLE
                binding.layoutHeaderEditMode.visibility = View.GONE
                binding.textProfileName.text = name
                binding.textProfileUsername.text = if (username.isNotBlank()) getString(R.string.common_handle_format, username) else ""

                // Details view
                binding.textProfileBio.visibility = View.VISIBLE
                binding.tilEditBio.visibility = View.GONE
                binding.textProfileBio.text = bio

                binding.textProfilePhone.visibility = View.VISIBLE
                binding.tilEditPhone.visibility = View.GONE
                binding.textProfilePhone.text = phone
            }
        } else {
            // View mode for other users
            binding.btnProfileEdit.visibility = View.GONE
            binding.btnProfileSave.visibility = View.GONE
            binding.badgeEditAvatar.visibility = View.GONE
            binding.layoutSelfAccountActions.visibility = View.GONE
            binding.layoutOtherUserActions.visibility = View.VISIBLE

            binding.layoutHeaderViewMode.visibility = View.VISIBLE
            binding.layoutHeaderEditMode.visibility = View.GONE
            binding.textProfileName.text = name
            binding.textProfileUsername.text = if (username.isNotBlank()) getString(R.string.common_handle_format, username) else ""

            binding.textProfileBio.visibility = View.VISIBLE
            binding.tilEditBio.visibility = View.GONE
            binding.textProfileBio.text = bio

            binding.textProfilePhone.visibility = View.VISIBLE
            binding.tilEditPhone.visibility = View.GONE
            binding.textProfilePhone.text = phone

            // Other user action buttons: Message & Call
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
                com.msi.openchat.feature.calls.OutgoingAudioCallActivity.start(
                    context = requireContext(),
                    contactId = profile.id,
                    contactName = name
                )
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_USER_ID = "user_id"

        fun newInstance(userId: String): ProfileFragment {
            return ProfileFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_USER_ID, userId)
                }
            }
        }
    }
}
