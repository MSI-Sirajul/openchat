package com.msi.openchat.core.notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Sound selection source type for both call ringtones and general notification tones.
 */
public enum SoundSourceType {
    SYSTEM_DEFAULT("system_default"),
    DEVICE_PICKED("device_picked"),
    BUILTIN("builtin"),
    CUSTOM_URI("custom_uri"),
    SILENT("silent");

    @NonNull
    public final String storageKey;

    SoundSourceType(@NonNull String storageKey) {
        this.storageKey = storageKey;
    }

    @NonNull
    public static SoundSourceType fromKey(@Nullable String key) {
        if (key == null) return SYSTEM_DEFAULT;
        for (SoundSourceType t : values()) {
            if (t.storageKey.equals(key)) {
                return t;
            }
        }
        return SYSTEM_DEFAULT;
    }
}
