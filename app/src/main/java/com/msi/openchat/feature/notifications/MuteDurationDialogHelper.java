package com.msi.openchat.feature.notifications;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.databinding.DialogMuteDurationBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.msi.openchat.core.notification.ConversationMuteManager;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

/**
 * Dialog helper inflating dialog_mute_duration.xml for per-conversation mute selection
 * (1 hour, 8 hours, 24 hours, 7 days, or permanent mute).
 */
public final class MuteDurationDialogHelper {

    public interface OnMuteDurationChosenListener {
        void onMuteDurationChosen(@NonNull ConversationMuteManager.MuteDuration duration);
    }

    private MuteDurationDialogHelper() {}

    public static void show(
            @NonNull Context context,
            @NonNull String conversationTitle,
            @Nullable ResolvedTheme resolvedTheme,
            @NonNull OnMuteDurationChosenListener listener
    ) {
        DialogMuteDurationBinding binding = DialogMuteDurationBinding.inflate(LayoutInflater.from(context));
        binding.textMuteDialogSubtitle.setText(context.getString(R.string.notif_mute_dialog_subtitle, conversationTitle));

        ConversationMuteManager.MuteDuration[] durations = ConversationMuteManager.MuteDuration.values();
        final ConversationMuteManager.MuteDuration[] selected = new ConversationMuteManager.MuteDuration[]{
                ConversationMuteManager.MuteDuration.EIGHT_HOURS
        };

        ResolvedComponentTheme dlg = resolvedTheme != null ? resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG) : null;
        if (resolvedTheme != null && dlg != null) {
            binding.dialogMuteDurationRoot.setBackgroundColor(dlg.getBackgroundColor());
            binding.textMuteDialogTitle.setTextColor(dlg.getTextColor());
            binding.textMuteDialogSubtitle.setTextColor(dlg.getSecondaryTextColor());
        }

        int padPx = (int) (10 * context.getResources().getDisplayMetrics().density);
        for (int i = 0; i < durations.length; i++) {
            ConversationMuteManager.MuteDuration d = durations[i];
            MaterialRadioButton rb = new MaterialRadioButton(context);
            rb.setId(2000 + i);
            rb.setText(d.labelRes);
            rb.setPadding(padPx / 2, padPx, padPx / 2, padPx);
            rb.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            ));
            if (resolvedTheme != null && dlg != null) {
                rb.setTextColor(dlg.getTextColor());
                rb.setButtonTintList(ColorStateList.valueOf(resolvedTheme.getGlobal().getPrimary()));
            }
            rb.setChecked(d == selected[0]);
            rb.setOnClickListener(v -> selected[0] = d);
            binding.radioGroupMuteDurations.addView(rb);
        }

        new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (dialog, which) -> listener.onMuteDurationChosen(selected[0]))
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }
}
