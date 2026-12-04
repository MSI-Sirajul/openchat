package com.msi.openchat.feature.notifications;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.databinding.DialogMuteDurationBinding;
import com.example.databinding.ItemVibrationOptionBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.notification.ConversationMuteManager;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

/**
 * Compact, scrollable AOSP + Material 3 dialog helper inflating dialog_mute_duration.xml
 * for per-conversation mute selection (1 hour, 8 hours, 24 hours, 7 days, or permanent mute).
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

        MuteDurationAdapter adapter = new MuteDurationAdapter(durations, selected[0], resolvedTheme, d -> selected[0] = d);

        binding.recyclerMuteDurations.setMaxHeightPx(NotificationDialogStyler.computeCompactListMaxHeightPx(context));
        binding.recyclerMuteDurations.setLayoutManager(new LinearLayoutManager(context));
        binding.recyclerMuteDurations.setItemAnimator(null);
        binding.recyclerMuteDurations.setAdapter(adapter);
        binding.recyclerMuteDurations.scrollToPosition(adapter.getSelectedIndex());

        binding.dialogMuteDurationRoot.setBackgroundColor(Color.TRANSPARENT);
        if (resolvedTheme != null) {
            ResolvedGlobalTheme g = resolvedTheme.getGlobal();
            ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);
            binding.textMuteDialogTitle.setTextColor(dlg.getTextColor());
            binding.textMuteDialogSubtitle.setTextColor(dlg.getSecondaryTextColor());
            binding.dividerMuteTop.setBackgroundColor(g.getDivider());
            binding.dividerMuteBottom.setBackgroundColor(g.getDivider());
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (d, which) -> listener.onMuteDurationChosen(selected[0]))
                .setNegativeButton(R.string.common_cancel, null)
                .create();

        dialog.show();
        NotificationDialogStyler.styleShownDialog(context, dialog, resolvedTheme);
    }

    private static final class MuteDurationAdapter extends RecyclerView.Adapter<MuteDurationAdapter.Holder> {

        interface OnSelect {
            void onSelect(@NonNull ConversationMuteManager.MuteDuration duration);
        }

        private final ConversationMuteManager.MuteDuration[] items;
        private int selectedIndex = 0;
        @Nullable private final ResolvedTheme theme;
        private final OnSelect onSelect;

        MuteDurationAdapter(
                @NonNull ConversationMuteManager.MuteDuration[] items,
                @NonNull ConversationMuteManager.MuteDuration initial,
                @Nullable ResolvedTheme theme,
                @NonNull OnSelect onSelect
        ) {
            this.items = items;
            this.theme = theme;
            this.onSelect = onSelect;
            for (int i = 0; i < items.length; i++) {
                if (items[i] == initial) {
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
            ConversationMuteManager.MuteDuration d = items[position];
            boolean isSelected = position == selectedIndex;
            ItemVibrationOptionBinding b = holder.binding;
            float density = b.getRoot().getResources().getDisplayMetrics().density;

            b.radioChoiceOption.setChecked(isSelected);
            b.textChoiceOptionTitle.setText(d.labelRes);
            b.textChoiceOptionSubtitle.setVisibility(View.GONE);

            if (theme != null) {
                ResolvedGlobalTheme g = theme.getGlobal();
                ResolvedComponentTheme dlg = theme.component(ThemeConfig.COMPONENT_DIALOG);
                b.rootChoiceOption.setBackground(
                        NotificationDialogStyler.buildChoiceRowBackground(isSelected, g.getPrimary(), density)
                );
                b.textChoiceOptionTitle.setTextColor(isSelected ? g.getPrimary() : dlg.getTextColor());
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
