package com.msi.openchat.feature.notifications;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.databinding.DialogVibrationPatternBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.msi.openchat.core.notification.VibrationManager;
import com.msi.openchat.core.notification.VibrationPattern;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

/**
 * Dialog helper inflating dialog_vibration_pattern.xml to select a call or notification
 * vibration pattern with live haptic preview on selection.
 */
public final class VibrationPatternDialogHelper {

    public interface OnPatternSelectedListener {
        void onPatternSelected(@NonNull VibrationPattern pattern);
    }

    private VibrationPatternDialogHelper() {}

    public static void show(
            @NonNull Context context,
            @NonNull VibrationPattern currentPattern,
            @Nullable ResolvedTheme resolvedTheme,
            boolean isCallPattern,
            @NonNull OnPatternSelectedListener listener
    ) {
        DialogVibrationPatternBinding binding = DialogVibrationPatternBinding.inflate(LayoutInflater.from(context));
        binding.textVibrationDialogTitle.setText(isCallPattern
                ? R.string.sound_notif_dialog_vib_title_call
                : R.string.sound_notif_dialog_vib_title_general);

        VibrationPattern[] patterns = isCallPattern
                ? VibrationPattern.callPatterns()
                : VibrationPattern.notificationPatterns();

        final VibrationPattern[] selected = new VibrationPattern[]{currentPattern};

        ResolvedComponentTheme dlg = resolvedTheme != null ? resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG) : null;
        if (resolvedTheme != null && dlg != null) {
            binding.dialogVibrationRoot.setBackgroundColor(dlg.getBackgroundColor());
            binding.textVibrationDialogTitle.setTextColor(dlg.getTextColor());
        }

        int padVertPx = (int) (10 * context.getResources().getDisplayMetrics().density);
        for (int i = 0; i < patterns.length; i++) {
            VibrationPattern p = patterns[i];
            MaterialRadioButton rb = new MaterialRadioButton(context);
            rb.setId(1000 + i);
            rb.setText(context.getString(p.titleRes) + "\n" + context.getString(p.descriptionRes));
            rb.setPadding(padVertPx / 2, padVertPx, padVertPx / 2, padVertPx);
            rb.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            ));
            if (resolvedTheme != null && dlg != null) {
                rb.setTextColor(dlg.getTextColor());
                rb.setButtonTintList(ColorStateList.valueOf(resolvedTheme.getGlobal().getPrimary()));
            }
            rb.setChecked(p == currentPattern);
            rb.setOnClickListener(v -> {
                selected[0] = p;
                VibrationManager.previewPattern(context, p);
            });
            binding.radioGroupVibrationPatterns.addView(rb);
        }

        new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (d, which) -> listener.onPatternSelected(selected[0]))
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }
}
