package com.msi.openchat.feature.notifications;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.databinding.DialogVibrationPatternBinding;
import com.example.databinding.ItemVibrationOptionBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.notification.VibrationManager;
import com.msi.openchat.core.notification.VibrationPattern;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

/**
 * Compact, scrollable AOSP + Material 3 dialog helper inflating dialog_vibration_pattern.xml
 * to select a call or notification vibration pattern with live haptic preview on selection.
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

        PatternAdapter adapter = new PatternAdapter(patterns, currentPattern, resolvedTheme, pattern -> {
            selected[0] = pattern;
            VibrationManager.previewPattern(context, pattern);
        });

        binding.recyclerVibrationPatterns.setMaxHeightPx(NotificationDialogStyler.computeCompactListMaxHeightPx(context));
        binding.recyclerVibrationPatterns.setLayoutManager(new LinearLayoutManager(context));
        binding.recyclerVibrationPatterns.setItemAnimator(null);
        binding.recyclerVibrationPatterns.setAdapter(adapter);
        binding.recyclerVibrationPatterns.scrollToPosition(adapter.getSelectedIndex());

        binding.dialogVibrationRoot.setBackgroundColor(Color.TRANSPARENT);
        if (resolvedTheme != null) {
            ResolvedGlobalTheme g = resolvedTheme.getGlobal();
            ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);
            binding.textVibrationDialogTitle.setTextColor(dlg.getTextColor());
            binding.textVibrationDialogSubtitle.setTextColor(dlg.getSecondaryTextColor());
            binding.dividerVibrationTop.setBackgroundColor(g.getDivider());
            binding.dividerVibrationBottom.setBackgroundColor(g.getDivider());
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (d, which) -> listener.onPatternSelected(selected[0]))
                .setNegativeButton(R.string.common_cancel, null)
                .create();

        dialog.show();
        NotificationDialogStyler.styleShownDialog(context, dialog, resolvedTheme);
    }

    private static final class PatternAdapter extends RecyclerView.Adapter<PatternAdapter.Holder> {

        interface OnSelect {
            void onSelect(@NonNull VibrationPattern pattern);
        }

        private final VibrationPattern[] items;
        private int selectedIndex = 0;
        @Nullable private final ResolvedTheme theme;
        private final OnSelect onSelect;

        PatternAdapter(
                @NonNull VibrationPattern[] items,
                @NonNull VibrationPattern current,
                @Nullable ResolvedTheme theme,
                @NonNull OnSelect onSelect
        ) {
            this.items = items;
            this.theme = theme;
            this.onSelect = onSelect;
            for (int i = 0; i < items.length; i++) {
                if (items[i] == current) {
                    selectedIndex = i;
                    break;
                }
            }
        }

        int getSelectedIndex() {
            return selectedIndex;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemVibrationOptionBinding b = ItemVibrationOptionBinding.inflate(
                    LayoutInflater.from(parent.getContext()),
                    parent,
                    false
            );
            return new Holder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            VibrationPattern p = items[position];
            boolean isSelected = position == selectedIndex;
            ItemVibrationOptionBinding b = holder.binding;
            float density = b.getRoot().getResources().getDisplayMetrics().density;

            b.radioChoiceOption.setChecked(isSelected);
            b.textChoiceOptionTitle.setText(p.titleRes);
            b.textChoiceOptionSubtitle.setText(p.descriptionRes);

            if (theme != null) {
                ResolvedGlobalTheme g = theme.getGlobal();
                ResolvedComponentTheme dlg = theme.component(ThemeConfig.COMPONENT_DIALOG);
                b.rootChoiceOption.setBackground(
                        NotificationDialogStyler.buildChoiceRowBackground(isSelected, g.getPrimary(), density)
                );
                b.textChoiceOptionTitle.setTextColor(isSelected ? g.getPrimary() : dlg.getTextColor());
                b.textChoiceOptionSubtitle.setTextColor(dlg.getSecondaryTextColor());
                b.radioChoiceOption.setButtonTintList(ColorStateList.valueOf(
                        isSelected ? g.getPrimary() : dlg.getSecondaryTextColor()
                ));
            }

            b.rootChoiceOption.setOnClickListener(v -> {
                int adapterPos = holder.getBindingAdapterPosition();
                if (adapterPos == RecyclerView.NO_POSITION) return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                int previous = selectedIndex;
                selectedIndex = adapterPos;
                onSelect.onSelect(items[adapterPos]);
                if (previous != adapterPos) {
                    if (previous >= 0 && previous < items.length) {
                        notifyItemChanged(previous);
                    }
                    notifyItemChanged(adapterPos);
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.length;
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final ItemVibrationOptionBinding binding;

            Holder(@NonNull ItemVibrationOptionBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
