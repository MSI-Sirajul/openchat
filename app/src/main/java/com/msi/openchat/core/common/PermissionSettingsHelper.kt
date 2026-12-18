package com.msi.openchat.core.common

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Centralized Android system settings & permission intent dispatcher.
 * Safely navigates to App Details, Notification Settings, or Full-Screen Intent Settings
 * with reliable fallback intents.
 */
object PermissionSettingsHelper {

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }.apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { openAppDetailsSettings(context) }
    }

    fun openFullScreenIntentSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = Uri.fromParts("package", context.packageName, null)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return
        }
        openNotificationSettings(context)
    }

    fun showPermissionSettingsDialog(
        activity: Activity,
        message: String,
        isNotificationPermission: Boolean = false,
        onDismiss: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            onDismiss?.invoke()
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.perm_settings_title)
            .setMessage(message)
            .setNegativeButton(R.string.common_cancel) { _, _ ->
                onDismiss?.invoke()
            }
            .setPositiveButton(R.string.perm_settings_open) { _, _ ->
                if (isNotificationPermission) {
                    openNotificationSettings(activity)
                } else {
                    openAppDetailsSettings(activity)
                }
                onDismiss?.invoke()
            }
            .setOnCancelListener {
                onDismiss?.invoke()
            }
            .show()
    }
}
