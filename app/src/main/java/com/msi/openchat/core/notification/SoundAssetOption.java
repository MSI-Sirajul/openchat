package com.msi.openchat.core.notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RawRes;
import androidx.annotation.StringRes;

import com.example.R;

import java.util.Arrays;
import java.util.List;

/**
 * Registry of built-in OpenChat ringtones and notification chimes bundled in res/raw.
 */
public final class SoundAssetOption {

    @NonNull
    public final String id;
    @StringRes
    public final int titleRes;
    @StringRes
    public final int subtitleRes;
    @RawRes
    public final int rawResId;
    public final boolean isRingtone;

    public SoundAssetOption(
            @NonNull String id,
            @StringRes int titleRes,
            @StringRes int subtitleRes,
            @RawRes int rawResId,
            boolean isRingtone
    ) {
        this.id = id;
        this.titleRes = titleRes;
        this.subtitleRes = subtitleRes;
        this.rawResId = rawResId;
        this.isRingtone = isRingtone;
    }

    public static final String DEFAULT_RINGTONE_ID = "ring_openchat_classic";
    public static final String DEFAULT_NOTIFICATION_ID = "notif_openchat_pop";

    private static final List<SoundAssetOption> BUILTIN_RINGTONES = Arrays.asList(
            new SoundAssetOption(
                    "ring_openchat_classic",
                    R.string.sound_ring_classic,
                    R.string.sound_ring_classic_desc,
                    R.raw.ring_openchat_classic,
                    true
            ),
            new SoundAssetOption(
                    "ring_crystal_chime",
                    R.string.sound_ring_crystal,
                    R.string.sound_ring_crystal_desc,
                    R.raw.ring_crystal_chime,
                    true
            ),
            new SoundAssetOption(
                    "ring_marimba_pulse",
                    R.string.sound_ring_marimba,
                    R.string.sound_ring_marimba_desc,
                    R.raw.ring_marimba_pulse,
                    true
            ),
            new SoundAssetOption(
                    "ring_gentle_horizon",
                    R.string.sound_ring_horizon,
                    R.string.sound_ring_horizon_desc,
                    R.raw.ring_gentle_horizon,
                    true
            )
    );

    private static final List<SoundAssetOption> BUILTIN_NOTIFICATIONS = Arrays.asList(
            new SoundAssetOption(
                    "notif_openchat_pop",
                    R.string.sound_notif_pop,
                    R.string.sound_notif_pop_desc,
                    R.raw.notif_openchat_pop,
                    false
            ),
            new SoundAssetOption(
                    "notif_soft_drop",
                    R.string.sound_notif_drop,
                    R.string.sound_notif_drop_desc,
                    R.raw.notif_soft_drop,
                    false
            ),
            new SoundAssetOption(
                    "notif_bright_bell",
                    R.string.sound_notif_bell,
                    R.string.sound_notif_bell_desc,
                    R.raw.notif_bright_bell,
                    false
            ),
            new SoundAssetOption(
                    "notif_dual_ping",
                    R.string.sound_notif_ping,
                    R.string.sound_notif_ping_desc,
                    R.raw.notif_dual_ping,
                    false
            ),
            new SoundAssetOption(
                    "notif_warm_marimba",
                    R.string.sound_notif_marimba,
                    R.string.sound_notif_marimba_desc,
                    R.raw.notif_warm_marimba,
                    false
            )
    );

    @NonNull
    public static List<SoundAssetOption> getBuiltinRingtones() {
        return BUILTIN_RINGTONES;
    }

    @NonNull
    public static List<SoundAssetOption> getBuiltinNotifications() {
        return BUILTIN_NOTIFICATIONS;
    }

    @Nullable
    public static SoundAssetOption findById(@Nullable String id, boolean isRingtone) {
        if (id == null) return null;
        List<SoundAssetOption> list = isRingtone ? BUILTIN_RINGTONES : BUILTIN_NOTIFICATIONS;
        for (SoundAssetOption opt : list) {
            if (opt.id.equals(id)) {
                return opt;
            }
        }
        return null;
    }

    @NonNull
    public static SoundAssetOption findOrDefault(@Nullable String id, boolean isRingtone) {
        SoundAssetOption found = findById(id, isRingtone);
        if (found != null) return found;
        return isRingtone ? BUILTIN_RINGTONES.get(0) : BUILTIN_NOTIFICATIONS.get(0);
    }
}
