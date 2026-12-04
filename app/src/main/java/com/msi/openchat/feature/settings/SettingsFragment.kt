package com.msi.openchat.feature.settings

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.DialogEditProfileBinding
import com.example.databinding.DialogSetPinBinding
import com.example.databinding.FragmentSettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.BiometricAuthHelper
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.SettingsThemeAdapter
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemedFragment
import com.msi.openchat.data.local.OfflineMediaManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SettingsFragment : ThemedFragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val settingsViewModel: SettingsViewModel by viewModels()

    override val themeDomains: Set<ThemeDomain> = setOf(
        ThemeDomain.GLOBAL,
        ThemeDomain.COMPONENTS,
        ThemeDomain.SYSTEM_BARS
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.toolbarSettings.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        setupProfileSection()
        setupCustomizeThemeSection()
        setupSoundsNotificationsSection()
        setupAiSection()
        setupSecuritySection()
        setupStorageSection()
        setupLogoutSection()
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        updateSoundsNotificationsSummary()
    }

    override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        val b = _binding ?: return
        SettingsThemeAdapter.apply(b, resolvedTheme)
    }

    private fun setupProfileSection() {
        binding.btnEditProfile.setOnClickListener {
            val state = settingsViewModel.uiState.value
            val dialogBinding = DialogEditProfileBinding.inflate(layoutInflater)
            dialogBinding.etEditDisplayName.setText(state.displayName)
            dialogBinding.etEditBio.setText(state.bio)

            MaterialAlertDialogBuilder(requireContext())
                .setView(dialogBinding.root)
                .setPositiveButton(getString(R.string.common_save)) { _, _ ->
                    val newName = dialogBinding.etEditDisplayName.text?.toString().orEmpty().trim()
                    val newBio = dialogBinding.etEditBio.text?.toString().orEmpty().trim()
                    if (newName.isNotBlank()) {
                        settingsViewModel.onDisplayNameChanged(newName)
                        settingsViewModel.onBioChanged(newBio)
                        settingsViewModel.saveProfile()
                    }
                }
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show()
        }
    }

    private fun setupCustomizeThemeSection() {
        binding.cardCustomizeTheme.setOnClickListener {
            startActivity(Intent(requireContext(), CustomizeThemeActivity::class.java))
        }
    }

    private fun setupSoundsNotificationsSection() {
        binding.cardSoundsNotifications.setOnClickListener {
            startActivity(Intent(requireContext(), com.msi.openchat.feature.notifications.SoundNotificationActivity::class.java))
        }
        updateSoundsNotificationsSummary()
    }

    private fun updateSoundsNotificationsSummary() {
        val b = _binding ?: return
        val ctx = context ?: return
        val cfg = com.msi.openchat.core.notification.NotificationRepository.getInstance(ctx).getConfig()
        val mutedChats = com.msi.openchat.core.notification.ConversationMuteManager.getActiveMutedCount(ctx)
        b.textSoundsNotificationsSummary.text = when {
            com.msi.openchat.core.notification.QuietHoursScheduler.isQuietOrDndActive(ctx) ->
                getString(R.string.settings_sounds_notifications_desc_quiet)
            !cfg.masterNotificationSoundEnabled ->
                getString(R.string.settings_sounds_notifications_desc_silent)
            mutedChats > 0 ->
                getString(R.string.settings_sounds_notifications_desc_muted_chats, mutedChats)
            else ->
                getString(R.string.settings_sounds_notifications_desc_active)
        }
    }

    private fun setupAiSection() {
        binding.switchOpenchatAiEnabled.setOnClickListener {
            settingsViewModel.onToggleOpenChatAi(binding.switchOpenchatAiEnabled.isChecked)
        }
    }

    private fun setupSecuritySection() {
        binding.switchAppLock.setOnClickListener {
            val isChecked = binding.switchAppLock.isChecked
            if (isChecked) {
                showSetPinDialog()
            } else {
                settingsViewModel.onToggleAppLock(false)
            }
        }

        binding.btnChangePin.setOnClickListener {
            showSetPinDialog()
        }

        binding.switchBiometric.setOnClickListener {
            val isChecked = binding.switchBiometric.isChecked
            if (isChecked) {
                val status = BiometricAuthHelper.getBiometricStatus(requireContext())
                if (status != BiometricAuthHelper.BiometricStatus.AVAILABLE) {
                    binding.switchBiometric.isChecked = false
                    Toast.makeText(
                        requireContext(),
                        BiometricAuthHelper.getBiometricStatusMessage(status),
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }

                if (!settingsViewModel.uiState.value.isAppLockEnabled) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(getString(R.string.settings_backup_pin_title))
                        .setMessage(getString(R.string.settings_backup_pin_message))
                        .setPositiveButton(getString(R.string.settings_set_pin_button)) { _, _ ->
                            showSetPinDialog(onSuccess = {
                                verifyAndEnableBiometric()
                            })
                        }
                        .setNegativeButton(getString(R.string.common_cancel)) { _, _ ->
                            binding.switchBiometric.isChecked = false
                        }
                        .show()
                } else {
                    verifyAndEnableBiometric()
                }
            } else {
                settingsViewModel.onToggleBiometric(false)
            }
        }
    }

    private fun verifyAndEnableBiometric() {
        BiometricAuthHelper.promptBiometricAuthentication(
            activity = requireActivity(),
            title = getString(R.string.settings_verify_fingerprint_title),
            subtitle = getString(R.string.settings_verify_fingerprint_subtitle),
            negativeButtonText = getString(R.string.common_cancel),
            onSuccess = {
                settingsViewModel.onToggleBiometric(true)
                Toast.makeText(requireContext(), getString(R.string.settings_fingerprint_enabled_toast), Toast.LENGTH_SHORT).show()
            },
            onError = { _, errString ->
                binding.switchBiometric.isChecked = false
                Toast.makeText(requireContext(), getString(R.string.settings_biometric_verification_error, errString), Toast.LENGTH_SHORT).show()
            },
            onFailed = {
                binding.switchBiometric.isChecked = false
                Toast.makeText(requireContext(), getString(R.string.settings_fingerprint_not_recognized), Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun showSetPinDialog(onSuccess: (() -> Unit)? = null) {
        val dialogBinding = DialogSetPinBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .setPositiveButton(getString(R.string.settings_set_pin_button), null)
            .setNegativeButton(getString(R.string.common_cancel)) { _, _ ->
                binding.switchAppLock.isChecked = settingsViewModel.uiState.value.isAppLockEnabled
            }
            .create()

        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                val pin = dialogBinding.etNewPin.text?.toString().orEmpty()
                val confirmPin = dialogBinding.etConfirmPin.text?.toString().orEmpty()

                if (pin.length != 4) {
                    dialogBinding.tilNewPin.error = getString(R.string.settings_pin_length_short_error)
                    return@setOnClickListener
                }
                if (pin != confirmPin) {
                    dialogBinding.tilConfirmPin.error = getString(R.string.settings_pin_mismatch_error)
                    return@setOnClickListener
                }

                settingsViewModel.onPinInputChanged(pin)
                settingsViewModel.onConfirmPinInputChanged(confirmPin)
                settingsViewModel.savePin()
                dialog.dismiss()
                onSuccess?.invoke()
            }
        }
        dialog.show()
    }

    private fun setupStorageSection() {
        updateCacheSizeDisplay()

        binding.btnClearCache.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    requireContext().cacheDir?.deleteRecursively()
                    val mediaDir = OfflineMediaManager.getMediaDirectory(requireContext())
                    mediaDir.listFiles()?.forEach { file -> file.delete() }
                } catch (_: Exception) {}
                withContext(Dispatchers.Main) {
                    Toast.makeText(requireContext(), getString(R.string.settings_cache_cleared), Toast.LENGTH_SHORT).show()
                    updateCacheSizeDisplay()
                }
            }
        }
    }

    private fun updateCacheSizeDisplay() {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            var totalBytes = 0L
            try {
                fun getDirSize(dir: File?): Long {
                    if (dir == null || !dir.exists()) return 0L
                    var size = 0L
                    dir.listFiles()?.forEach { file ->
                        size += if (file.isDirectory) getDirSize(file) else file.length()
                    }
                    return size
                }
                totalBytes += getDirSize(requireContext().cacheDir)
                totalBytes += getDirSize(OfflineMediaManager.getMediaDirectory(requireContext()))
            } catch (_: Exception) {}

            val mb = totalBytes / (1024.0 * 1024.0)
            withContext(Dispatchers.Main) {
                _binding?.textCacheSize?.text = getString(R.string.common_storage_used_mb, mb)
            }
        }
    }

    private fun setupLogoutSection() {
        binding.btnSettingsLogout.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.settings_logout))
                .setMessage(getString(R.string.settings_logout_confirm))
                .setPositiveButton(getString(R.string.settings_logout)) { _, _ ->
                    settingsViewModel.logout()
                }
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show()
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    settingsViewModel.uiState.collect { state ->
                        renderState(state)
                    }
                }
            }
        }
    }

    private fun renderState(state: SettingsUiState) {
        val displayName = state.displayName.ifBlank { state.username.ifBlank { getString(R.string.common_user) } }
        binding.textSettingsName.text = displayName
        com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
            imageView = binding.imgSettingsAvatar,
            letterTextView = binding.textSettingsAvatar,
            avatarUrl = state.avatarUrl,
            displayName = displayName
        )
        binding.textSettingsUsername.text = if (state.username.isNotBlank()) getString(R.string.common_handle_format, state.username) else ""

        // Dynamic Customize Theme summary
        val baseModeName = getString(state.currentThemeMode.displayNameRes)
        val effectiveModeLabel = if (state.isAmoledMode &&
            (state.currentThemeMode == AppThemeMode.DARK ||
                (state.currentThemeMode == AppThemeMode.SYSTEM && ServiceLocator.themeManager.isDarkMode(requireContext())))
        ) {
            getString(R.string.settings_customize_theme_amoled_tag, baseModeName)
        } else {
            baseModeName
        }
        binding.textCustomizeThemeSummary.text = if (state.customThemeCount > 0) {
            getString(R.string.settings_customize_theme_desc_custom, effectiveModeLabel, state.customThemeCount)
        } else {
            getString(R.string.settings_customize_theme_desc_default, effectiveModeLabel)
        }

        // OpenChat AI switch state
        binding.switchOpenchatAiEnabled.isChecked = state.isOpenChatAiEnabled

        // App Lock switch state
        binding.switchAppLock.isChecked = state.isAppLockEnabled
        binding.btnChangePin.visibility = if (state.isAppLockEnabled) View.VISIBLE else View.GONE
        binding.layoutBiometricToggle.visibility = View.VISIBLE
        binding.switchBiometric.isChecked = state.isBiometricEnabled

        state.message?.let { msg ->
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            settingsViewModel.clearMessage()
        }

        if (state.isLoggedOut) {
            (activity as? MainActivity)?.navigateToAuth()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        fun newInstance(): SettingsFragment = SettingsFragment()
    }
}
