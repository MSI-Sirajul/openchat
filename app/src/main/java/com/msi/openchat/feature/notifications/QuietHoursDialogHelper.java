package com.msi.openchat.feature.notifications;

import android.app.TimePickerDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.format.DateFormat;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.ColorUtils;

import com.example.R;
import com.example.databinding.DialogQuietHoursBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.QuietHoursScheduler;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import java.util.Calendar;

/**
 * Compact, scrollable AOSP + Material 3 dialog helper inflating dialog_quiet_hours.xml
 * to configure Quiet Hours start/end times with live Active / Scheduled / Off status pill.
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

        binding.scrollQuietHoursDialog.setBackgroundColor(Color.TRANSPARENT);
        binding.dialogQuietHoursRoot.setBackgroundColor(Color.TRANSPARENT);

        binding.switchDialogQuietEnabled.setChecked(config.quietHoursEnabled);
        applyTheme(binding, resolvedTheme);
        updateTimeCardsAndStatus(context, binding, resolvedTheme, config.quietHoursEnabled, startMin[0], endMin[0]);

        binding.rowDialogQuietEnable.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            binding.switchDialogQuietEnabled.toggle();
        });

        binding.switchDialogQuietEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            updateTimeCardsAndStatus(context, binding, resolvedTheme, isChecked, startMin[0], endMin[0]);
        });

        boolean is24Hour = DateFormat.is24HourFormat(context);
        binding.cardQuietStartTime.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            TimePickerDialog picker = new TimePickerDialog(
                    context,
                    (view, hourOfDay, minute) -> {
                        startMin[0] = hourOfDay * 60 + minute;
                        updateTimeCardsAndStatus(
                                context,
                                binding,
                                resolvedTheme,
                                binding.switchDialogQuietEnabled.isChecked(),
                                startMin[0],
                                endMin[0]
                        );
                    },
                    startMin[0] / 60,
                    startMin[0] % 60,
                    is24Hour
            );
            picker.show();
        });

        binding.cardQuietEndTime.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            TimePickerDialog picker = new TimePickerDialog(
                    context,
                    (view, hourOfDay, minute) -> {
                        endMin[0] = hourOfDay * 60 + minute;
                        updateTimeCardsAndStatus(
                                context,
                                binding,
                                resolvedTheme,
                                binding.switchDialogQuietEnabled.isChecked(),
                                startMin[0],
                                endMin[0]
                        );
                    },
                    endMin[0] / 60,
                    endMin[0] % 60,
                    is24Hour
            );
            picker.show();
        });

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (d, which) -> listener.onQuietHoursSaved(
                        binding.switchDialogQuietEnabled.isChecked(),
                        startMin[0],
                        endMin[0]
                ))
                .setNegativeButton(R.string.common_cancel, null)
                .create();

        dialog.show();
        NotificationDialogStyler.styleShownDialog(context, dialog, resolvedTheme);
    }

    private static void applyTheme(
            @NonNull DialogQuietHoursBinding binding,
            @Nullable ResolvedTheme resolvedTheme
    ) {
        if (resolvedTheme == null) return;
        ResolvedGlobalTheme g = resolvedTheme.getGlobal();
        ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);
        ResolvedComponentTheme tonal = resolvedTheme.component(ThemeConfig.COMPONENT_BUTTON_TONAL);

        binding.textQuietDialogTitle.setTextColor(dlg.getTextColor());
        binding.textQuietDialogEnableLabel.setTextColor(dlg.getTextColor());
        binding.textQuietDialogHint.setTextColor(dlg.getSecondaryTextColor());
        binding.dividerQuietTop.setBackgroundColor(g.getDivider());

        int cardBg = ColorUtils.setAlphaComponent(tonal.getBackgroundColor(), 190);
        int cardStroke = ColorUtils.setAlphaComponent(g.getDivider(), 160);
        binding.cardQuietStartTime.setCardBackgroundColor(cardBg);
        binding.cardQuietStartTime.setStrokeColor(cardStroke);
        binding.cardQuietEndTime.setCardBackgroundColor(cardBg);
        binding.cardQuietEndTime.setStrokeColor(cardStroke);

        binding.textQuietStartLabel.setTextColor(dlg.getSecondaryTextColor());
        binding.textQuietStartValue.setTextColor(g.getPrimary());
        binding.textQuietEndLabel.setTextColor(dlg.getSecondaryTextColor());
        binding.textQuietEndValue.setTextColor(g.getPrimary());

        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        binding.switchDialogQuietEnabled.setTrackTintList(new ColorStateList(
                states,
                new int[]{g.getPrimary(), ColorUtils.setAlphaComponent(g.getDivider(), 180)}
        ));
        binding.switchDialogQuietEnabled.setThumbTintList(new ColorStateList(
                states,
                new int[]{g.getOnPrimary(), dlg.getSecondaryTextColor()}
        ));
        binding.switchDialogQuietEnabled.setTrackDecorationTintList(new ColorStateList(
                states,
                new int[]{Color.TRANSPARENT, ColorUtils.setAlphaComponent(dlg.getSecondaryTextColor(), 120)}
        ));
    }

    private static void updateTimeCardsAndStatus(
            @NonNull Context context,
            @NonNull DialogQuietHoursBinding binding,
            @Nullable ResolvedTheme resolvedTheme,
            boolean enabled,
            int startMinutes,
            int endMinutes
    ) {
        binding.textQuietStartValue.setText(QuietHoursScheduler.formatMinutesOfDay(startMinutes));
        binding.textQuietEndValue.setText(QuietHoursScheduler.formatMinutesOfDay(endMinutes));

        binding.layoutQuietTimeCards.setAlpha(enabled ? 1.0f : 0.48f);

        Calendar now = Calendar.getInstance();
        int nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        boolean activeNow = enabled && QuietHoursScheduler.isMinuteWithinWindow(nowMinutes, startMinutes, endMinutes);

        if (!enabled) {
            binding.textQuietDialogStatus.setText(R.string.sound_notif_quiet_status_off);
        } else if (activeNow) {
            binding.textQuietDialogStatus.setText(R.string.sound_notif_quiet_status_active);
        } else {
            binding.textQuietDialogStatus.setText(R.string.sound_notif_quiet_status_scheduled);
        }

        if (resolvedTheme != null) {
            float density = context.getResources().getDisplayMetrics().density;
            ResolvedGlobalTheme g = resolvedTheme.getGlobal();
            ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);

            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(12f * density);
            if (activeNow) {
                pill.setColor(g.getPrimary());
                binding.textQuietDialogStatus.setTextColor(g.getOnPrimary());
            } else if (enabled) {
                pill.setColor(ColorUtils.setAlphaComponent(g.getPrimary(), 34));
                binding.textQuietDialogStatus.setTextColor(g.getPrimary());
            } else {
                pill.setColor(ColorUtils.setAlphaComponent(g.getDivider(), 95));
                binding.textQuietDialogStatus.setTextColor(dlg.getSecondaryTextColor());
            }
            binding.textQuietDialogStatus.setBackground(pill);
        }
    }
}
