package com.msi.openchat.feature.backup

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityBackupRestoreBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.ai.sync.AICloudSyncManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemedActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full edge-to-edge Backup & Restore activity for cloud AI settings & keys.
 * Layout is strictly flat list-style with simple 0.5dp dividers.
 */
class BackupRestoreActivity : ThemedActivity() {

    private lateinit var binding: ActivityBackupRestoreBinding
    private lateinit var cloudSyncManager: AICloudSyncManager
    private var bindingUi = false
    private var operationInFlight = false
    private var lastCheckedBackupMs: Long = 0L

    @VisibleForTesting
    internal var testUserIdOverride: String? = null

    override val themeDomains: Set<ThemeDomain> = setOf(
        ThemeDomain.GLOBAL,
        ThemeDomain.COMPONENTS,
        ThemeDomain.SYSTEM_BARS
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        cloudSyncManager = AICloudSyncManager.getInstance(this)
        binding = ActivityBackupRestoreBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupInsets()
        binding.toolbarBackupRestore.setNavigationOnClickListener { finish() }

        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        BackupRestoreThemeApplier.apply(this, binding, resolved)

        wireControls()
        observeSyncState()
        refreshUiFromLocal()
    }

    override fun onResume() {
        super.onResume()
        refreshUiFromLocal()
    }

    override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        if (::binding.isInitialized) {
            BackupRestoreThemeApplier.apply(this, binding, resolvedTheme)
        }
    }

    private fun setupInsets() {
        val headerPadL = binding.layoutBackupRestoreHeader.paddingLeft
        val headerPadT = binding.layoutBackupRestoreHeader.paddingTop
        val headerPadR = binding.layoutBackupRestoreHeader.paddingRight
        val headerPadB = binding.layoutBackupRestoreHeader.paddingBottom

        val contentPadL = binding.layoutBackupRestoreContent.paddingLeft
        val contentPadT = binding.layoutBackupRestoreContent.paddingTop
        val contentPadR = binding.layoutBackupRestoreContent.paddingRight
        val contentPadB = binding.layoutBackupRestoreContent.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.backupRestoreRoot) { _, insets ->
            val sys = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.layoutBackupRestoreHeader.setPadding(
                headerPadL + sys.left,
                headerPadT + sys.top,
                headerPadR + sys.right,
                headerPadB
            )
            binding.layoutBackupRestoreContent.setPadding(
                contentPadL + sys.left,
                contentPadT,
                contentPadR + sys.right,
                contentPadB + sys.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.backupRestoreRoot)
    }

    private fun resolveUserId(): String {
        val override = testUserIdOverride?.trim().orEmpty()
        if (override.isNotEmpty()) return override
        return try {
            ServiceLocator.sessionManager.getUserId().orEmpty().trim().ifEmpty { "guest" }
        } catch (_: Throwable) {
            "guest"
        }
    }

    private fun wireControls() {
        binding.rowAutoBackup.setOnClickListener {
            if (binding.switchAutoBackup.isEnabled) {
                binding.switchAutoBackup.toggle()
            }
        }

        binding.switchAutoBackup.setOnCheckedChangeListener { btn, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val uid = resolveUserId()
            if (uid == "guest") {
                setSwitchSilently(isChecked)
                Toast.makeText(this, R.string.backup_status_guest_subtitle, Toast.LENGTH_SHORT).show()
                return@setOnCheckedChangeListener
            }
            lifecycleScope.launch {
                val res = cloudSyncManager.setAutoBackupEnabled(uid, isChecked)
                if (!isFinishing && !isDestroyed) {
                    refreshUiFromLocal()
                    if (res != null && !res.success) {
                        Toast.makeText(this@BackupRestoreActivity, res.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        binding.btnBackupNow.setOnClickListener {
            runBackupNow()
        }

        binding.btnCheckCloudBackup.setOnClickListener {
            runCheckCloudBackup()
        }

        binding.btnRestoreBackup.setOnClickListener {
            promptRestoreConfirmation()
        }
    }

    private fun observeSyncState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                cloudSyncManager.uiState.collect { state ->
                    if (!operationInFlight && !isFinishing && !isDestroyed) {
                        when (state) {
                            is AICloudSyncManager.SyncUiState.Syncing -> {
                                binding.textBackupStatusSubtitle.setText(R.string.backup_status_backing_up)
                            }
                            is AICloudSyncManager.SyncUiState.Synced,
                            is AICloudSyncManager.SyncUiState.Idle,
                            is AICloudSyncManager.SyncUiState.Error -> {
                                refreshUiFromLocal()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshUiFromLocal() {
        val uid = resolveUserId()
        if (uid == "guest") {
            setSwitchSilently(false)
            binding.textBackupStatusSubtitle.setText(R.string.backup_status_guest_subtitle)
            binding.descCheckCloudBackup.setText(R.string.backup_check_desc_default)
            return
        }

        lifecycleScope.launch {
            val autoEnabled = withContext(Dispatchers.IO) {
                cloudSyncManager.isAutoBackupEnabled(uid)
            }
            if (isFinishing || isDestroyed) return@launch
            setSwitchSilently(autoEnabled)

            val lastMs = cloudSyncManager.getLastKnownCloudBackupMs(uid)
            if (lastMs > 0L) {
                lastCheckedBackupMs = lastMs
                val formatted = AICloudSyncManager.formatDateTime(lastMs)
                binding.textBackupStatusSubtitle.text = cloudSyncManager.getCurrentSyncSummary(uid)
                binding.descCheckCloudBackup.text = getString(R.string.backup_check_desc_found, formatted)
            } else {
                binding.textBackupStatusSubtitle.setText(R.string.backup_status_no_backup_yet)
                binding.descCheckCloudBackup.setText(R.string.backup_check_desc_default)
            }
        }
    }

    @VisibleForTesting
    internal fun runBackupNow() {
        val uid = resolveUserId()
        setBusy(true, getString(R.string.backup_status_backing_up))
        lifecycleScope.launch {
            val res = cloudSyncManager.backupNow(uid)
            if (isFinishing || isDestroyed) return@launch
            setBusy(false, null)
            refreshUiFromLocal()
            if (res.success && res.syncedAtMs > 0L) {
                val formatted = AICloudSyncManager.formatDateTime(res.syncedAtMs)
                binding.descCheckCloudBackup.text = getString(R.string.backup_check_desc_found, formatted)
                binding.textBackupStatusSubtitle.text = getString(R.string.backup_status_last_backup, formatted)
            } else if (!res.success) {
                binding.textBackupStatusSubtitle.text = res.message
            }
            Toast.makeText(this@BackupRestoreActivity, res.message, Toast.LENGTH_SHORT).show()
        }
    }

    @VisibleForTesting
    internal fun runCheckCloudBackup() {
        val uid = resolveUserId()
        setBusy(true, getString(R.string.backup_status_checking))
        lifecycleScope.launch {
            val info = cloudSyncManager.checkCloudBackup(uid)
            if (isFinishing || isDestroyed) return@launch
            setBusy(false, null)
            setSwitchSilently(info.autoBackupEnabled)

            when {
                !info.success -> {
                    binding.descCheckCloudBackup.text = info.message
                    binding.textBackupStatusSubtitle.text = info.message
                    Toast.makeText(this@BackupRestoreActivity, info.message, Toast.LENGTH_SHORT).show()
                }
                !info.found -> {
                    lastCheckedBackupMs = 0L
                    binding.descCheckCloudBackup.setText(R.string.backup_check_desc_none)
                    binding.textBackupStatusSubtitle.setText(R.string.backup_status_no_backup_yet)
                    Toast.makeText(this@BackupRestoreActivity, info.message, Toast.LENGTH_SHORT).show()
                }
                else -> {
                    lastCheckedBackupMs = info.backedUpAtMs
                    val dateStr = if (info.backedUpAtMs > 0L) {
                        AICloudSyncManager.formatDateTime(info.backedUpAtMs)
                    } else {
                        info.message
                    }
                    val detailText = if (!info.activeProvider.isNullOrBlank()) {
                        getString(
                            R.string.backup_check_desc_found_detail,
                            dateStr,
                            info.activeProvider,
                            info.configuredKeyCount
                        )
                    } else {
                        getString(R.string.backup_check_desc_found, dateStr)
                    }
                    binding.descCheckCloudBackup.text = detailText
                    binding.textBackupStatusSubtitle.text = getString(R.string.backup_status_last_backup, dateStr)
                    Toast.makeText(this@BackupRestoreActivity, detailText, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun promptRestoreConfirmation() {
        val uid = resolveUserId()
        val knownMs = lastCheckedBackupMs.takeIf { it > 0L }
            ?: cloudSyncManager.getLastKnownCloudBackupMs(uid)
        val message = if (knownMs > 0L) {
            getString(R.string.backup_restore_confirm_msg_with_date, AICloudSyncManager.formatDateTime(knownMs))
        } else {
            getString(R.string.backup_restore_confirm_msg)
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.backup_restore_confirm_title)
            .setMessage(message)
            .setPositiveButton(R.string.backup_restore_btn) { _, _ ->
                runRestoreBackup()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
        GlassEffectStyler.styleDialog(this, dlg)
    }

    @VisibleForTesting
    internal fun runRestoreBackup() {
        val uid = resolveUserId()
        setBusy(true, getString(R.string.backup_status_restoring))
        lifecycleScope.launch {
            val res = cloudSyncManager.restoreFromCloud(uid)
            if (isFinishing || isDestroyed) return@launch
            setBusy(false, null)
            refreshUiFromLocal()
            if (res.success && res.syncedAtMs > 0L) {
                binding.textBackupStatusSubtitle.text = getString(
                    R.string.backup_status_last_restored,
                    AICloudSyncManager.formatDateTime(res.syncedAtMs)
                )
            } else if (!res.success) {
                binding.textBackupStatusSubtitle.text = res.message
            }
            Toast.makeText(this@BackupRestoreActivity, res.message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setBusy(busy: Boolean, statusMessage: String?) {
        operationInFlight = busy
        binding.progressBackupRestore.visibility = if (busy) View.VISIBLE else View.GONE
        binding.btnBackupNow.isEnabled = !busy
        binding.btnCheckCloudBackup.isEnabled = !busy
        binding.btnRestoreBackup.isEnabled = !busy
        binding.switchAutoBackup.isEnabled = !busy
        if (!statusMessage.isNullOrBlank()) {
            binding.textBackupStatusSubtitle.text = statusMessage
        }
    }

    private fun setSwitchSilently(checked: Boolean) {
        val prev = bindingUi
        bindingUi = true
        binding.switchAutoBackup.isChecked = checked
        bindingUi = prev
    }
}
