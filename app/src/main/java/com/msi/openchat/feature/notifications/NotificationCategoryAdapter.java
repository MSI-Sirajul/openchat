package com.msi.openchat.feature.notifications;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import com.example.databinding.ItemNotificationCategoryBinding;
import com.msi.openchat.core.notification.NotificationCategory;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * RecyclerView adapter binding each user-editable NotificationCategory with its
 * Enable switch, Sound filter chip, Vibration filter chip, and Dynamic Theme styling.
 */
public final class NotificationCategoryAdapter extends RecyclerView.Adapter<NotificationCategoryAdapter.CategoryViewHolder> {

    public interface OnCategoryPreferenceChangedListener {
        void onCategoryPreferenceChanged(
                @NonNull NotificationCategory category,
                @NonNull NotificationConfig.CategoryPreference updatedPref
        );
    }

    private final List<NotificationCategory> categories = new ArrayList<>();
    private final OnCategoryPreferenceChangedListener listener;
    private NotificationConfig config;
    @Nullable
    private ResolvedTheme resolvedTheme;

    public NotificationCategoryAdapter(
            @NonNull NotificationConfig initialConfig,
            @NonNull OnCategoryPreferenceChangedListener listener
    ) {
        this.config = initialConfig;
        this.listener = listener;
        for (NotificationCategory cat : NotificationCategory.values()) {
            if (cat.isListedInCategorySection()) {
                categories.add(cat);
            }
        }
    }

    public void updateConfig(@NonNull NotificationConfig newConfig) {
        this.config = newConfig;
        notifyDataSetChanged();
    }

    public void updateTheme(@NonNull ResolvedTheme theme) {
        this.resolvedTheme = theme;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public CategoryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemNotificationCategoryBinding binding = ItemNotificationCategoryBinding.inflate(
                LayoutInflater.from(parent.getContext()),
                parent,
                false
        );
        return new CategoryViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull CategoryViewHolder holder, int position) {
        NotificationCategory category = categories.get(position);
        NotificationConfig.CategoryPreference pref = config.getCategoryPreference(category);
        holder.bind(category, pref, position == 0, resolvedTheme, listener);
    }

    @Override
    public int getItemCount() {
        return categories.size();
    }

    static final class CategoryViewHolder extends RecyclerView.ViewHolder {

        private final ItemNotificationCategoryBinding binding;

        CategoryViewHolder(@NonNull ItemNotificationCategoryBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(
                @NonNull NotificationCategory category,
                @NonNull NotificationConfig.CategoryPreference pref,
                boolean isFirst,
                @Nullable ResolvedTheme theme,
                @NonNull OnCategoryPreferenceChangedListener listener
        ) {
            binding.dividerCategoryTop.setVisibility(isFirst ? View.GONE : View.VISIBLE);
            binding.imgCategoryIcon.setImageResource(category.iconRes);
            binding.textCategoryTitle.setText(category.titleRes);
            binding.textCategoryDesc.setText(category.descriptionRes);
            binding.badgeCategoryCritical.setVisibility(category.isCritical ? View.VISIBLE : View.GONE);

            // Clear listeners before programmatic binding
            binding.switchCategoryEnabled.setOnCheckedChangeListener(null);
            binding.chipCategorySound.setOnCheckedChangeListener(null);
            binding.chipCategoryVibrate.setOnCheckedChangeListener(null);

            binding.switchCategoryEnabled.setChecked(pref.enabled);
            binding.chipCategorySound.setChecked(pref.soundEnabled);
            binding.chipCategoryVibrate.setChecked(pref.vibrationEnabled);

            // Critical alerts (Security / Important Account) remain enabled for reliability
            boolean allowDisable = !category.isCritical;
            binding.switchCategoryEnabled.setEnabled(allowDisable);
            binding.switchCategoryEnabled.setAlpha(allowDisable ? 1.0f : 0.7f);

            boolean subEnabled = pref.enabled || category.isCritical;
            binding.chipCategorySound.setEnabled(subEnabled);
            binding.chipCategoryVibrate.setEnabled(subEnabled);
            binding.layoutCategorySubtoggles.setAlpha(subEnabled ? 1.0f : 0.45f);

            // Tag interactive views for testability
            binding.switchCategoryEnabled.setTag("switch_cat_" + category.key);
            binding.chipCategorySound.setTag("chip_sound_" + category.key);
            binding.chipCategoryVibrate.setTag("chip_vib_" + category.key);

            if (theme != null) {
                applyTheme(theme);
            }

            binding.switchCategoryEnabled.setOnCheckedChangeListener((btn, isChecked) -> {
                NotificationConfig.CategoryPreference next = category.isCritical
                        ? pref.withEnabled(true)
                        : pref.withEnabled(isChecked);
                listener.onCategoryPreferenceChanged(category, next);
            });

            binding.chipCategorySound.setOnCheckedChangeListener((btn, isChecked) ->
                    listener.onCategoryPreferenceChanged(category, pref.withSoundEnabled(isChecked))
            );

            binding.chipCategoryVibrate.setOnCheckedChangeListener((btn, isChecked) ->
                    listener.onCategoryPreferenceChanged(category, pref.withVibrationEnabled(isChecked))
            );
        }

        private void applyTheme(@NonNull ResolvedTheme theme) {
            ResolvedGlobalTheme g = theme.getGlobal();
            ResolvedComponentTheme cardTheme = theme.component(ThemeConfig.COMPONENT_CARD);

            binding.dividerCategoryTop.setBackgroundColor(g.getDivider());
            binding.bgCategoryIcon.setBackgroundTintList(ColorStateList.valueOf(g.getAvatarBg()));
            binding.imgCategoryIcon.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
            binding.textCategoryTitle.setTextColor(cardTheme.getTextColor());
            binding.textCategoryDesc.setTextColor(cardTheme.getSecondaryTextColor());

            binding.badgeCategoryCritical.setBackgroundTintList(
                    ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.getPrimary(), 28))
            );
            binding.badgeCategoryCritical.setTextColor(g.getPrimary());

            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            binding.switchCategoryEnabled.setThumbTintList(
                    new ColorStateList(states, new int[]{g.getOnPrimary(), g.getSecondaryText()})
            );
            binding.switchCategoryEnabled.setTrackTintList(
                    new ColorStateList(states, new int[]{g.getPrimary(), ColorUtils.setAlphaComponent(g.getSurfaceVariant(), 220)})
            );
            binding.switchCategoryEnabled.setTrackDecorationTintList(
                    new ColorStateList(states, new int[]{g.getPrimary(), g.getDivider()})
            );

            ColorStateList chipBg = new ColorStateList(
                    states,
                    new int[]{ColorUtils.setAlphaComponent(g.getPrimary(), 36), g.getSurfaceVariant()}
            );
            ColorStateList chipText = new ColorStateList(
                    states,
                    new int[]{g.getPrimary(), cardTheme.getSecondaryTextColor()}
            );
            ColorStateList chipStroke = new ColorStateList(
                    states,
                    new int[]{g.getPrimary(), g.getDivider()}
            );
            binding.chipCategorySound.setChipBackgroundColor(chipBg);
            binding.chipCategorySound.setTextColor(chipText);
            binding.chipCategorySound.setChipIconTint(chipText);
            binding.chipCategorySound.setCheckedIconTint(ColorStateList.valueOf(g.getPrimary()));
            binding.chipCategorySound.setChipStrokeColor(chipStroke);

            binding.chipCategoryVibrate.setChipBackgroundColor(chipBg);
            binding.chipCategoryVibrate.setTextColor(chipText);
            binding.chipCategoryVibrate.setChipIconTint(chipText);
            binding.chipCategoryVibrate.setCheckedIconTint(ColorStateList.valueOf(g.getPrimary()));
            binding.chipCategoryVibrate.setChipStrokeColor(chipStroke);
        }
    }
}
