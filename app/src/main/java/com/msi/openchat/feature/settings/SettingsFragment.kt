package com.msi.openchat.feature.settings

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.DialogEditProfileBinding
import com.example.databinding.FragmentSettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.privacy.PrivacyRepository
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
    private var isSyncingNavLabelsSwitch = false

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

        setupInsets()
        setupProfileSection()
        setupCustomizeThemeSection()
        setupNavLabelsSection()
        setupSoundsNotificationsSection()
        setupAiSection()
        setupSecuritySection()
        setupStorageSection()
        setupLogoutSection()
        observeViewModel()
    }

    private fun setupInsets() {
        val tbLeft = binding.toolbarSettings.paddingLeft
        val tbTop = binding.toolbarSettings.paddingTop
        val tbRight = binding.toolbarSettings.paddingRight
        val tbBottom = binding.toolbarSettings.paddingBottom

        val cardsLeft = binding.layoutSettingsCards.paddingLeft
        val cardsTop = binding.layoutSettingsCards.paddingTop
        val cardsRight = binding.layoutSettingsCards.paddingRight
        val cardsBottom = binding.layoutSettingsCards.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollSettingsRoot) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.toolbarSettings.setPadding(tbLeft, tbTop + topBars.top, tbRight, tbBottom)
            binding.layoutSettingsCards.setPadding(cardsLeft, cardsTop, cardsRight, cardsBottom + navBars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.scrollSettingsRoot)
    }

    override fun onResume() {
        super.onResume()
        updateSoundsNotificationsSummary()
        updateAiStudioSummary()
        updatePrivacySecuritySummary()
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

            val dlg = MaterialAlertDialogBuilder(requireContext())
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
            com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
        }
    }

    private fun setupCustomizeThemeSection() {
        binding.cardCustomizeTheme.setOnClickListener {
            com.msi.openchat.core.motion.AppMotion.startActivityAnimated(
                requireContext(),
                Intent(requireContext(), CustomizeThemeActivity::class.java)
            )
        }
    }

    private fun setupNavLabelsSection() {
        isSyncingNavLabelsSwitch = true
        binding.switchShowNavLabels.isChecked = settingsViewModel.uiState.value.showNavLabels
        isSyncingNavLabelsSwitch = false

        binding.switchShowNavLabels.setOnCheckedChangeListener { _, isChecked ->
            if (!isSyncingNavLabelsSwitch) {
                settingsViewModel.onToggleShowNavLabels(isChecked)
            }
        }
        binding.cardShowNavLabels.setOnClickListener {
            binding.switchShowNavLabels.toggle()
        }
    }

    private fun setupSoundsNotificationsSection() {
        binding.cardSoundsNotifications.setOnClickListener {
            com.msi.openchat.core.motion.AppMotion.startActivityAnimated(
                requireContext(),
                Intent(requireContext(), com.msi.openchat.feature.notifications.SoundNotificationActivity::class.java)
            )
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
        binding.cardOpenchatAiStudio.setOnClickListener {
            com.msi.openchat.core.motion.AppMotion.startActivityAnimated(
                requireContext(),
                Intent(
                    requireContext(),
                    com.msi.openchat.feature.ai.settings.OpenChatAISettingsActivity::class.java
                )
            )
        }
        binding.btnSettingsAiSync.setOnClickListener {
            triggerAiCloudSync()
        }
        updateAiStudioSummary()
    }

    private fun updateAiStudioSummary() {
        val b = _binding ?: return
        val enabled = ServiceLocator.sessionManager.isOpenChatAiEnabled()
        b.textOpenchatAiStudioSubtitle.text = if (enabled) {
            getString(R.string.settings_ai_studio_subtitle)
        } else {
            getString(R.string.settings_openchat_ai_disabled_toast)
        }
        val ctx = context ?: return
        val uid = ServiceLocator.sessionManager.getUserId().orEmpty().ifBlank { "guest" }
        b.textSettingsAiSyncStatus.text =
            com.msi.openchat.core.ai.sync.AICloudSyncManager.getInstance(ctx).getCurrentSyncSummary(uid)
    }

    private fun triggerAiCloudSync() {
        val b = _binding ?: return
        val ctx = context ?: return
        val uid = ServiceLocator.sessionManager.getUserId().orEmpty().trim()
        b.btnSettingsAiSync.isEnabled = false
        b.textSettingsAiSyncStatus.text = getString(R.string.ai_cloud_sync_syncing)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = com.msi.openchat.core.ai.sync.AICloudSyncManager.getInstance(ctx)
                .syncNow(uid, forceUpload = false)
            if (!isAdded || _binding == null) return@launch
            b.btnSettingsAiSync.isEnabled = true
            updateAiStudioSummary()
            Toast.makeText(ctx, result.message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupSecuritySection() {
        binding.cardPrivacySecurity.setOnClickListener {
            com.msi.openchat.core.motion.AppMotion.startActivityAnimated(
                requireContext(),
                Intent(
                    requireContext(),
                    com.msi.openchat.feature.privacy.PrivacySecurityActivity::class.java
                )
            )
        }
        updatePrivacySecuritySummary()
    }

    private fun updatePrivacySecuritySummary() {
        val b = _binding ?: return
        val ctx = context ?: return
        val activeCount = PrivacyRepository.getInstance(ctx).config.countEnabledProtections()
        b.textPrivacySecuritySummary.text = if (activeCount > 0) {
            getString(R.string.settings_privacy_security_summary_active, activeCount)
        } else {
            getString(R.string.settings_privacy_security_summary_default)
        }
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
                    if (!isAdded) return@withContext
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
            val dlg = MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.settings_logout))
                .setMessage(getString(R.string.settings_logout_confirm))
                .setPositiveButton(getString(R.string.settings_logout)) { _, _ ->
                    settingsViewModel.logout()
                }
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show()
            com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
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

        if (binding.switchShowNavLabels.isChecked != state.showNavLabels) {
            isSyncingNavLabelsSwitch = true
            binding.switchShowNavLabels.isChecked = state.showNavLabels
            isSyncingNavLabelsSwitch = false
        }

        // Refresh AI Customization & Privacy entry summaries
        updateAiStudioSummary()
        updatePrivacySecuritySummary()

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
