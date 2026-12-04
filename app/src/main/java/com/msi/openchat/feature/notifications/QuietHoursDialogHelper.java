package com.msi.openchat.feature.notifications;

import android.app.TimePickerDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.format.DateFormat;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.databinding.DialogQuietHoursBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.QuietHoursScheduler;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

/**
 * Dialog helper inflating dialog_quiet_hours.xml to configure Quiet Hours start/end times
 * and enable state.
 */
public final class QuietHoursDialogHelper {

    public interface OnQuietHoursSavedListener {
        void onQuietHoursSaved(boolean enabled, int startMinutes, int endMinutes);
    }

    private QuietHoursDialogHelper() {}

    public static void show(
            @NonNull Context context,
            @NonNull NotificationConfig config,
            @Nullable ResolvedTheme resolvedTheme,
            @NonNull OnQuietHoursSavedListener listener
    ) {
        DialogQuietHoursBinding binding = DialogQuietHoursBinding.inflate(LayoutInflater.from(context));

        final int[] startMin = new int[]{config.quietHoursStartMinutes};
        final int[] endMin = new int[]{config.quietHoursEndMinutes};

        binding.switchDialogQuietEnabled.setChecked(config.quietHoursEnabled);
        updateButtonLabels(context, binding, startMin[0], endMin[0]);

        if (resolvedTheme != null) {
            ResolvedGlobalTheme g = resolvedTheme.getGlobal();
            ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);
            binding.dialogQuietHoursRoot.setBackgroundColor(dlg.getBackgroundColor());
            binding.textQuietDialogTitle.setTextColor(dlg.getTextColor());
            binding.textQuietDialogEnableLabel.setTextColor(dlg.getTextColor());
            binding.textQuietDialogHint.setTextColor(dlg.getSecondaryTextColor());
            binding.btnQuietStartTime.setTextColor(g.getPrimary());
            binding.btnQuietStartTime.setStrokeColor(ColorStateList.valueOf(g.getPrimary()));
            binding.btnQuietEndTime.setTextColor(g.getPrimary());
            binding.btnQuietEndTime.setStrokeColor(ColorStateList.valueOf(g.getPrimary()));
        }

        boolean is24Hour = DateFormat.is24HourFormat(context);
        binding.btnQuietStartTime.setOnClickListener(v -> {
            TimePickerDialog picker = new TimePickerDialog(
                    context,
                    (view, hourOfDay, minute) -> {
                        startMin[0] = hourOfDay * 60 + minute;
                        updateButtonLabels(context, binding, startMin[0], endMin[0]);
                    },
                    startMin[0] / 60,
                    startMin[0] % 60,
                    is24Hour
            );
            picker.show();
        });

        binding.btnQuietEndTime.setOnClickListener(v -> {
            TimePickerDialog picker = new TimePickerDialog(
                    context,
                    (view, hourOfDay, minute) -> {
                        endMin[0] = hourOfDay * 60 + minute;
                        updateButtonLabels(context, binding, startMin[0], endMin[0]);
                    },
                    endMin[0] / 60,
                    endMin[0] % 60,
                    is24Hour
            );
            picker.show();
        });

        new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (d, which) -> listener.onQuietHoursSaved(
                        binding.switchDialogQuietEnabled.isChecked(),
                        startMin[0],
                        endMin[0]
                ))
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }

    private static void updateButtonLabels(
            @NonNull Context context,
            @NonNull DialogQuietHoursBinding binding,
            int startMinutes,
            int endMinutes
    ) {
        String startFmt = QuietHoursScheduler.formatMinutesOfDay(startMinutes);
        String endFmt = QuietHoursScheduler.formatMinutesOfDay(endMinutes);
        binding.btnQuietStartTime.setText(context.getString(R.string.sound_notif_quiet_start) + "\n" + startFmt);
        binding.btnQuietEndTime.setText(context.getString(R.string.sound_notif_quiet_end) + "\n" + endFmt);
    }
}
