package com.msi.openchat.feature.notifications;

import android.content.res.ColorStateList;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import com.example.databinding.ItemNotificationCategoryBinding;
import com.msi.openchat.core.notification.NotificationCategory;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.SoundSourceType;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * RecyclerView adapter binding each user-editable NotificationCategory with its
 * Enable switch, Sound filter chip, Vibration filter chip, clickable header row,
 * smooth payload-diffed updates (preserving MaterialSwitch animations), and Dynamic Theme styling.
 */
public final class NotificationCategoryAdapter extends RecyclerView.Adapter<NotificationCategoryAdapter.CategoryViewHolder> {

    private static final String PAYLOAD_CONFIG = "payload_config";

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
        NotificationConfig previous = this.config;
        this.config = newConfig;
        if (previous == null) {
            notifyDataSetChanged();
            return;
        }

        boolean prevMasterSoundActive = isMasterSoundEffective(previous);
        boolean nextMasterSoundActive = isMasterSoundEffective(newConfig);
        boolean masterSoundChanged = prevMasterSoundActive != nextMasterSoundActive;
        boolean masterVibChanged = previous.masterNotificationVibrationEnabled != newConfig.masterNotificationVibrationEnabled;

        for (int i = 0; i < categories.size(); i++) {
            NotificationCategory cat = categories.get(i);
            NotificationConfig.CategoryPreference oldPref = previous.getCategoryPreference(cat);
            NotificationConfig.CategoryPreference newPref = newConfig.getCategoryPreference(cat);
            boolean prefChanged = oldPref.enabled != newPref.enabled
                    || oldPref.soundEnabled != newPref.soundEnabled
                    || oldPref.vibrationEnabled != newPref.vibrationEnabled;
            boolean masterAffectsRow = !cat.isCritical && (masterSoundChanged || masterVibChanged);
            if (prefChanged || masterAffectsRow) {
                notifyItemChanged(i, PAYLOAD_CONFIG);
            }
        }
    }

    public void updateTheme(@NonNull ResolvedTheme theme) {
        this.resolvedTheme = theme;
        notifyDataSetChanged();
    }

    private static boolean isMasterSoundEffective(@NonNull NotificationConfig cfg) {
        return cfg.masterNotificationSoundEnabled && cfg.notificationSoundSource != SoundSourceType.SILENT;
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
        holder.bindFull(category, position == 0, config, resolvedTheme, this);
    }

    @Override
    public void onBindViewHolder(
            @NonNull CategoryViewHolder holder,
            int position,
            @NonNull List<Object> payloads
    ) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_CONFIG)) {
            NotificationCategory category = categories.get(position);
            holder.bindConfigState(category, config, this);
            return;
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public int getItemCount() {
        return categories.size();
    }

    @Nullable
    private NotificationCategory getCategoryAt(int position) {
        if (position < 0 || position >= categories.size()) {
            return null;
        }
        return categories.get(position);
    }

    private void dispatchEnabledChanged(int position, boolean isChecked) {
        NotificationCategory category = getCategoryAt(position);
        if (category == null) return;
        NotificationConfig.CategoryPreference latest = config.getCategoryPreference(category);
        boolean target = category.isCritical || isChecked;
        if (latest.enabled == target) return;
        listener.onCategoryPreferenceChanged(category, latest.withEnabled(target));
    }

    private void dispatchSoundChanged(int position, boolean isChecked) {
        NotificationCategory category = getCategoryAt(position);
        if (category == null) return;
        NotificationConfig.CategoryPreference latest = config.getCategoryPreference(category);
        if (latest.soundEnabled == isChecked) return;
        listener.onCategoryPreferenceChanged(category, latest.withSoundEnabled(isChecked));
    }

    private void dispatchVibrationChanged(int position, boolean isChecked) {
        NotificationCategory category = getCategoryAt(position);
        if (category == null) return;
        NotificationConfig.CategoryPreference latest = config.getCategoryPreference(category);
        if (latest.vibrationEnabled == isChecked) return;
        listener.onCategoryPreferenceChanged(category, latest.withVibrationEnabled(isChecked));
    }

    private static void setCheckedSilently(@NonNull CompoundButton view, boolean checked) {
        if (view.isChecked() != checked) {
            view.setChecked(checked);
        }
    }

    static final class CategoryViewHolder extends RecyclerView.ViewHolder {

        private final ItemNotificationCategoryBinding binding;

        CategoryViewHolder(@NonNull ItemNotificationCategoryBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bindFull(
                @NonNull NotificationCategory category,
                boolean isFirst,
                @NonNull NotificationConfig cfg,
                @Nullable ResolvedTheme theme,
                @NonNull NotificationCategoryAdapter adapter
        ) {
            binding.dividerCategoryTop.setVisibility(isFirst ? View.GONE : View.VISIBLE);
            binding.imgCategoryIcon.setImageResource(category.iconRes);
            binding.textCategoryTitle.setText(category.titleRes);
            binding.textCategoryDesc.setText(category.descriptionRes);
            binding.badgeCategoryCritical.setVisibility(category.isCritical ? View.VISIBLE : View.GONE);

            // Tag interactive views for testability
            binding.switchCategoryEnabled.setTag("switch_cat_" + category.key);
            binding.chipCategorySound.setTag("chip_sound_" + category.key);
            binding.chipCategoryVibrate.setTag("chip_vib_" + category.key);

            if (theme != null) {
                applyTheme(theme);
            }

            bindConfigState(category, cfg, adapter);
        }

        void bindConfigState(
                @NonNull NotificationCategory category,
                @NonNull NotificationConfig cfg,
                @NonNull NotificationCategoryAdapter adapter
        ) {
            NotificationConfig.CategoryPreference pref = cfg.getCategoryPreference(category);

            // Detach listeners while syncing programmatic state without breaking animations
            binding.switchCategoryEnabled.setOnCheckedChangeListener(null);
            binding.chipCategorySound.setOnCheckedChangeListener(null);
            binding.chipCategoryVibrate.setOnCheckedChangeListener(null);

            setCheckedSilently(binding.switchCategoryEnabled, category.isCritical || pref.enabled);
            setCheckedSilently(binding.chipCategorySound, pref.soundEnabled);
            setCheckedSilently(binding.chipCategoryVibrate, pref.vibrationEnabled);

            // Critical alerts (Security / Important Account) remain enabled for reliability
            boolean allowDisable = !category.isCritical;
            binding.switchCategoryEnabled.setEnabled(allowDisable);
            binding.switchCategoryEnabled.setAlpha(allowDisable ? 1.0f : 0.7f);
            binding.rowCategoryHeader.setClickable(allowDisable);
            binding.rowCategoryHeader.setFocusable(allowDisable);
            binding.rowCategoryHeader.setOnClickListener(allowDisable ? v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                binding.switchCategoryEnabled.toggle();
            } : null);

            boolean subEnabled = pref.enabled || category.isCritical;
            binding.chipCategorySound.setEnabled(subEnabled);
            binding.chipCategoryVibrate.setEnabled(subEnabled);
            binding.layoutCategorySubtoggles.setAlpha(subEnabled ? 1.0f : 0.45f);

            // Visually soften chips when global master sound/vibration is muted while keeping them editable
            boolean soundEffectivelyAllowed = category.isCritical || isMasterSoundEffective(cfg);
            boolean vibEffectivelyAllowed = category.isCritical || cfg.masterNotificationVibrationEnabled;
            binding.chipCategorySound.setAlpha(soundEffectivelyAllowed ? 1.0f : 0.6f);
            binding.chipCategoryVibrate.setAlpha(vibEffectivelyAllowed ? 1.0f : 0.6f);

            binding.switchCategoryEnabled.setOnCheckedChangeListener((btn, isChecked) -> {
                int pos = getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                adapter.dispatchEnabledChanged(pos, isChecked);
            });

            binding.chipCategorySound.setOnCheckedChangeListener((btn, isChecked) -> {
                int pos = getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                adapter.dispatchSoundChanged(pos, isChecked);
            });

            binding.chipCategoryVibrate.setOnCheckedChangeListener((btn, isChecked) -> {
                int pos = getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                adapter.dispatchVibrationChanged(pos, isChecked);
            });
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
