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
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.databinding.DialogSoundPickerBinding;
import com.example.databinding.ItemSoundOptionBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.notification.NotificationConfig;
import com.msi.openchat.core.notification.SoundAssetOption;
import com.msi.openchat.core.notification.SoundManager;
import com.msi.openchat.core.notification.SoundSourceType;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact, scrollable AOSP + Material 3 dialog controller allowing users to choose System Default
 * (resolved with live device tone name), Silent (for general notifications), Built-in OpenChat
 * sounds, OS system ringtone browser, or SAF custom audio file picker with per-row live preview.
 */
public final class SoundPickerDialogHelper {

    public interface OnSoundSelectedListener {
        void onSoundSelected(@NonNull SoundSourceType sourceType, @NonNull String soundId);
        void onBrowseDeviceSoundsRequested();
        void onChooseCustomAudioRequested();
    }

    private static final class SoundChoiceItem {
        final SoundSourceType sourceType;
        final String soundId;
        final String title;
        final String subtitle;

        SoundChoiceItem(SoundSourceType sourceType, String soundId, String title, String subtitle) {
            this.sourceType = sourceType;
            this.soundId = soundId;
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private SoundPickerDialogHelper() {}

    public static void show(
            @NonNull Context context,
            @NonNull NotificationConfig config,
            @Nullable ResolvedTheme resolvedTheme,
            boolean isRingtone,
            @NonNull OnSoundSelectedListener listener
    ) {
        DialogSoundPickerBinding binding = DialogSoundPickerBinding.inflate(LayoutInflater.from(context));
        binding.textSoundPickerTitle.setText(isRingtone
                ? R.string.sound_notif_dialog_sound_title_call
                : R.string.sound_notif_dialog_sound_title_general);

        SoundSourceType initialSource = isRingtone ? config.callRingtoneSource : config.notificationSoundSource;
        String initialSoundId = isRingtone ? config.callRingtoneId : config.notificationSoundId;
        String customUri = isRingtone ? config.callRingtoneCustomUri : config.notificationCustomUri;
        String customTitle = isRingtone ? config.callRingtoneCustomTitle : config.notificationCustomTitle;
        int volumePercent = isRingtone ? config.callRingtoneVolumePercent : config.notificationVolumePercent;

        List<SoundChoiceItem> choices = new ArrayList<>();
        String sysTitle = SoundManager.resolveSystemDefaultTitle(context, isRingtone);
        String sysSubtitle;
        if (sysTitle != null && !sysTitle.trim().isEmpty()) {
            sysSubtitle = context.getString(isRingtone
                    ? R.string.sound_notif_system_default_ringtone_named_desc
                    : R.string.sound_notif_system_default_tone_named_desc, sysTitle);
        } else {
            sysSubtitle = context.getString(isRingtone
                    ? R.string.sound_notif_system_default_ringtone_desc
                    : R.string.sound_notif_system_default_tone_desc);
        }
        choices.add(new SoundChoiceItem(
                SoundSourceType.SYSTEM_DEFAULT,
                isRingtone ? SoundAssetOption.DEFAULT_RINGTONE_ID : SoundAssetOption.DEFAULT_NOTIFICATION_ID,
                context.getString(R.string.sound_notif_system_default),
                sysSubtitle
        ));

        if (!isRingtone) {
            choices.add(new SoundChoiceItem(
                    SoundSourceType.SILENT,
                    "silent",
                    context.getString(R.string.sound_notif_silent_tone),
                    context.getString(R.string.sound_notif_silent_tone_desc)
            ));
        }

        List<SoundAssetOption> builtins = isRingtone
                ? SoundAssetOption.getBuiltinRingtones()
                : SoundAssetOption.getBuiltinNotifications();
        for (SoundAssetOption opt : builtins) {
            choices.add(new SoundChoiceItem(
                    SoundSourceType.BUILTIN,
                    opt.id,
                    context.getString(opt.titleRes),
                    context.getString(opt.subtitleRes)
            ));
        }

        if (customUri != null && !customUri.trim().isEmpty()) {
            boolean isDevicePicked = (initialSource == SoundSourceType.DEVICE_PICKED);
            String rawLabel = (customTitle != null && !customTitle.trim().isEmpty()) ? customTitle : "Audio";
            String formattedTitle = context.getString(
                    isDevicePicked ? R.string.sound_notif_device_prefix : R.string.sound_notif_custom_prefix,
                    rawLabel
            );
            choices.add(new SoundChoiceItem(
                    isDevicePicked ? SoundSourceType.DEVICE_PICKED : SoundSourceType.CUSTOM_URI,
                    initialSoundId,
                    formattedTitle,
                    customUri
            ));
        }

        final SoundChoiceItem[] selected = new SoundChoiceItem[]{findInitial(choices, initialSource, initialSoundId)};
        final SoundOptionAdapter[] adapterHolder = new SoundOptionAdapter[1];

        SoundOptionAdapter adapter = new SoundOptionAdapter(
                choices,
                selected[0],
                resolvedTheme,
                item -> selected[0] = item,
                (item, isCurrentlyPlaying) -> {
                    if (item.sourceType == SoundSourceType.SILENT) {
                        return;
                    }
                    if (isCurrentlyPlaying) {
                        SoundManager.stopPreview(context);
                        adapterHolder[0].setPlayingPosition(-1);
                    } else {
                        String uriToPlay = (item.sourceType == SoundSourceType.CUSTOM_URI
                                || item.sourceType == SoundSourceType.DEVICE_PICKED) ? customUri : null;
                        boolean started = SoundManager.playPreview(
                                context,
                                item.sourceType,
                                item.soundId,
                                uriToPlay,
                                Math.max(volumePercent, 25),
                                isRingtone,
                                () -> {
                                    if (adapterHolder[0] != null) {
                                        adapterHolder[0].setPlayingPosition(-1);
                                    }
                                }
                        );
                        if (!started) {
                            adapterHolder[0].setPlayingPosition(-1);
                        }
                    }
                }
        );
        adapterHolder[0] = adapter;

        binding.recyclerSoundOptions.setMaxHeightPx(NotificationDialogStyler.computeCompactListMaxHeightPx(context));
        binding.recyclerSoundOptions.setLayoutManager(new LinearLayoutManager(context));
        binding.recyclerSoundOptions.setItemAnimator(null);
        binding.recyclerSoundOptions.setAdapter(adapter);
        binding.recyclerSoundOptions.scrollToPosition(adapter.getSelectedIndex());

        binding.dialogSoundPickerRoot.setBackgroundColor(Color.TRANSPARENT);
        if (resolvedTheme != null) {
            ResolvedGlobalTheme g = resolvedTheme.getGlobal();
            ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);
            ResolvedComponentTheme tonal = resolvedTheme.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
            binding.textSoundPickerTitle.setTextColor(dlg.getTextColor());
            binding.textSoundPickerSubtitle.setTextColor(dlg.getSecondaryTextColor());
            binding.dividerSoundPickerTop.setBackgroundColor(g.getDivider());
            binding.dividerSoundPickerCustom.setBackgroundColor(g.getDivider());
            binding.btnBrowseDeviceSounds.setBackgroundTintList(ColorStateList.valueOf(tonal.getBackgroundColor()));
            binding.btnBrowseDeviceSounds.setTextColor(tonal.getTextColor());
            binding.btnBrowseDeviceSounds.setIconTint(ColorStateList.valueOf(tonal.getTextColor()));
            binding.btnChooseCustomAudio.setTextColor(g.getPrimary());
            binding.btnChooseCustomAudio.setIconTint(ColorStateList.valueOf(g.getPrimary()));
            binding.btnChooseCustomAudio.setStrokeColor(ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(g.getPrimary(), 145)
            ));
            binding.textChooseCustomAudioHint.setTextColor(dlg.getSecondaryTextColor());
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.common_save, (d, which) -> {
                    SoundManager.stopPreview(context);
                    if (selected[0] != null) {
                        listener.onSoundSelected(selected[0].sourceType, selected[0].soundId);
                    }
                })
                .setNegativeButton(R.string.common_cancel, (d, which) -> SoundManager.stopPreview(context))
                .create();

        dialog.setOnDismissListener(d -> SoundManager.stopPreview(context));

        binding.btnBrowseDeviceSounds.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            SoundManager.stopPreview(context);
            dialog.dismiss();
            listener.onBrowseDeviceSoundsRequested();
        });

        binding.btnChooseCustomAudio.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            SoundManager.stopPreview(context);
            dialog.dismiss();
            listener.onChooseCustomAudioRequested();
        });

        dialog.show();
        NotificationDialogStyler.styleShownDialog(context, dialog, resolvedTheme);
    }

    @NonNull
    private static SoundChoiceItem findInitial(
            @NonNull List<SoundChoiceItem> choices,
            @NonNull SoundSourceType source,
            @NonNull String soundId
    ) {
        for (SoundChoiceItem item : choices) {
            if (item.sourceType == source) {
                if (source == SoundSourceType.SYSTEM_DEFAULT
                        || source == SoundSourceType.SILENT
                        || source == SoundSourceType.DEVICE_PICKED
                        || source == SoundSourceType.CUSTOM_URI) {
                    return item;
                }
                if (item.soundId.equals(soundId)) {
                    return item;
                }
            }
        }
        return choices.get(0);
    }

    private static final class SoundOptionAdapter extends RecyclerView.Adapter<SoundOptionAdapter.Holder> {

        interface OnSelect {
            void onSelect(@NonNull SoundChoiceItem item);
        }

        interface OnPreviewToggle {
            void onToggle(@NonNull SoundChoiceItem item, boolean isCurrentlyPlaying);
        }

        private final List<SoundChoiceItem> items;
        private int selectedIndex = 0;
        private int playingIndex = -1;
        @Nullable private final ResolvedTheme theme;
        private final OnSelect onSelect;
        private final OnPreviewToggle onPreviewToggle;

        SoundOptionAdapter(
                List<SoundChoiceItem> items,
                SoundChoiceItem initial,
                @Nullable ResolvedTheme theme,
                OnSelect onSelect,
                OnPreviewToggle onPreviewToggle
        ) {
            this.items = items;
            this.theme = theme;
            this.onSelect = onSelect;
            this.onPreviewToggle = onPreviewToggle;
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i) == initial) {
                    selectedIndex = i;
                    break;
                }
            }
        }

        int getSelectedIndex() {
            return selectedIndex;
        }

        void setPlayingPosition(int pos) {
            int previous = playingIndex;
            if (previous == pos) return;
            playingIndex = pos;
            if (previous >= 0 && previous < items.size()) {
                notifyItemChanged(previous);
            }
            if (pos >= 0 && pos < items.size()) {
                notifyItemChanged(pos);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemSoundOptionBinding b = ItemSoundOptionBinding.inflate(
                    LayoutInflater.from(parent.getContext()),
                    parent,
                    false
            );
            return new Holder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            SoundChoiceItem item = items.get(position);
            boolean isSelected = position == selectedIndex;
            boolean isPlaying = position == playingIndex;
            ItemSoundOptionBinding b = holder.binding;
            Context ctx = b.getRoot().getContext();
            float density = ctx.getResources().getDisplayMetrics().density;

            b.radioSoundOption.setChecked(isSelected);
            b.textSoundOptionTitle.setText(item.title);
            b.textSoundOptionSubtitle.setText(item.subtitle);

            if (item.sourceType == SoundSourceType.SILENT) {
                b.btnPreviewSoundOption.setVisibility(View.GONE);
            } else {
                b.btnPreviewSoundOption.setVisibility(View.VISIBLE);
                b.btnPreviewSoundOption.setIconResource(isPlaying ? R.drawable.ic_pause_24 : R.drawable.ic_play_24);
                b.btnPreviewSoundOption.setContentDescription(ctx.getString(
                        isPlaying ? R.string.sound_notif_preview_stop : R.string.sound_notif_preview_play
                ));
            }

            if (theme != null) {
                ResolvedGlobalTheme g = theme.getGlobal();
                ResolvedComponentTheme dlg = theme.component(ThemeConfig.COMPONENT_DIALOG);
                ResolvedComponentTheme tonal = theme.component(ThemeConfig.COMPONENT_BUTTON_TONAL);

                b.rootSoundOption.setBackground(
                        NotificationDialogStyler.buildChoiceRowBackground(isSelected, g.getPrimary(), density)
                );
                b.textSoundOptionTitle.setTextColor(isSelected ? g.getPrimary() : dlg.getTextColor());
                b.textSoundOptionSubtitle.setTextColor(dlg.getSecondaryTextColor());
                b.radioSoundOption.setButtonTintList(ColorStateList.valueOf(
                        isSelected ? g.getPrimary() : dlg.getSecondaryTextColor()
                ));
                if (isPlaying) {
                    b.btnPreviewSoundOption.setBackgroundTintList(ColorStateList.valueOf(g.getPrimary()));
                    b.btnPreviewSoundOption.setIconTint(ColorStateList.valueOf(g.getOnPrimary()));
                } else {
                    b.btnPreviewSoundOption.setBackgroundTintList(ColorStateList.valueOf(tonal.getBackgroundColor()));
                    b.btnPreviewSoundOption.setIconTint(ColorStateList.valueOf(tonal.getTextColor()));
                }
            }

            b.rootSoundOption.setOnClickListener(v -> {
                int adapterPos = holder.getBindingAdapterPosition();
                if (adapterPos == RecyclerView.NO_POSITION) return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                int previous = selectedIndex;
                selectedIndex = adapterPos;
                onSelect.onSelect(items.get(adapterPos));
                if (previous != adapterPos) {
                    if (previous >= 0 && previous < items.size()) {
                        notifyItemChanged(previous);
                    }
                    notifyItemChanged(adapterPos);
                }
            });

            b.btnPreviewSoundOption.setOnClickListener(v -> {
                int adapterPos = holder.getBindingAdapterPosition();
                if (adapterPos == RecyclerView.NO_POSITION) return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                boolean wasPlaying = (adapterPos == playingIndex);
                int prevPlaying = playingIndex;
                playingIndex = wasPlaying ? -1 : adapterPos;
                if (prevPlaying >= 0 && prevPlaying < items.size()) {
                    notifyItemChanged(prevPlaying);
                }
                if (playingIndex >= 0 && playingIndex != prevPlaying) {
                    notifyItemChanged(playingIndex);
                }
                onPreviewToggle.onToggle(items.get(adapterPos), wasPlaying);
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final ItemSoundOptionBinding binding;

            Holder(ItemSoundOptionBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
