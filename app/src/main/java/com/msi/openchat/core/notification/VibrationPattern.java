package com.msi.openchat.core.notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.example.R;

/**
 * Vibration patterns for incoming calls and general notifications.
 */
public enum VibrationPattern {
    CALL_DEFAULT(
            "call_default",
            R.string.vib_pattern_call_default,
            R.string.vib_pattern_call_default_desc,
            new long[]{0L, 1000L, 1000L, 1000L, 1000L},
            1,
            true
    ),
    CALL_SHORT_PULSE(
            "call_short_pulse",
            R.string.vib_pattern_call_short,
            R.string.vib_pattern_call_short_desc,
            new long[]{0L, 350L, 250L, 350L, 800L},
            1,
            true
    ),
    CALL_DOUBLE_BEAT(
            "call_double_beat",
            R.string.vib_pattern_call_double,
            R.string.vib_pattern_call_double_desc,
            new long[]{0L, 250L, 150L, 500L, 1000L},
            1,
            true
    ),
    CALL_LONG_STEADY(
            "call_long_steady",
            R.string.vib_pattern_call_long,
            R.string.vib_pattern_call_long_desc,
            new long[]{0L, 1500L, 700L},
            1,
            true
    ),
    NOTIF_DEFAULT(
            "notif_default",
            R.string.vib_pattern_notif_default,
            R.string.vib_pattern_notif_default_desc,
            new long[]{0L, 200L, 100L, 200L},
            -1,
            false
    ),
    NOTIF_SHORT_TICK(
            "notif_short_tick",
            R.string.vib_pattern_notif_short,
            R.string.vib_pattern_notif_short_desc,
            new long[]{0L, 120L},
            -1,
            false
    ),
    NOTIF_GENTLE_PULSE(
            "notif_gentle_pulse",
            R.string.vib_pattern_notif_gentle,
            R.string.vib_pattern_notif_gentle_desc,
            new long[]{0L, 100L, 120L, 100L},
            -1,
            false
    ),
    NOTIF_LONG_ALERT(
            "notif_long_alert",
            R.string.vib_pattern_notif_long,
            R.string.vib_pattern_notif_long_desc,
            new long[]{0L, 450L},
            -1,
            false
    ),
    NOTIF_RAPID_TRIPLE(
            "notif_rapid_triple",
            R.string.vib_pattern_notif_triple,
            R.string.vib_pattern_notif_triple_desc,
            new long[]{0L, 90L, 80L, 90L, 80L, 180L},
            -1,
            false
    );

    @NonNull
    public final String storageKey;
    @StringRes
    public final int titleRes;
    @StringRes
    public final int descriptionRes;
    @NonNull
    public final long[] timings;
    public final int repeatIndex;
    public final boolean isCallPattern;

    VibrationPattern(
            @NonNull String storageKey,
            @StringRes int titleRes,
            @StringRes int descriptionRes,
            @NonNull long[] timings,
            int repeatIndex,
            boolean isCallPattern
    ) {
        this.storageKey = storageKey;
        this.titleRes = titleRes;
        this.descriptionRes = descriptionRes;
        this.timings = timings;
        this.repeatIndex = repeatIndex;
        this.isCallPattern = isCallPattern;
    }

    @NonNull
    public long[] getTimingsCopy() {
        return timings.clone();
    }

    @NonNull
    public static VibrationPattern[] callPatterns() {
        return new VibrationPattern[]{
                CALL_DEFAULT,
                CALL_SHORT_PULSE,
                CALL_DOUBLE_BEAT,
                CALL_LONG_STEADY
        };
    }

    @NonNull
    public static VibrationPattern[] notificationPatterns() {
        return new VibrationPattern[]{
                NOTIF_DEFAULT,
                NOTIF_SHORT_TICK,
                NOTIF_GENTLE_PULSE,
                NOTIF_LONG_ALERT,
                NOTIF_RAPID_TRIPLE
        };
    }

    @NonNull
    public static VibrationPattern fromKey(@Nullable String key, boolean isCall) {
        if (key != null) {
            for (VibrationPattern p : values()) {
                if (p.storageKey.equals(key) && p.isCallPattern == isCall) {
                    return p;
                }
            }
        }
        return isCall ? CALL_DEFAULT : NOTIF_DEFAULT;
    }
}
