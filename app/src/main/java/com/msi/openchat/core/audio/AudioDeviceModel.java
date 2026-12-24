package com.msi.openchat.core.audio;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Immutable model describing an available Android communication audio output device.
 */
public final class AudioDeviceModel {
    private final int id;
    private final int type;
    @NonNull
    private final AudioRouteType routeType;
    @NonNull
    private final String displayName;
    @NonNull
    private final String subtitle;
    private final boolean isActive;

    public AudioDeviceModel(
            int id,
            int type,
            @NonNull AudioRouteType routeType,
            @NonNull String displayName,
            @NonNull String subtitle,
            boolean isActive
    ) {
        this.id = id;
        this.type = type;
        this.routeType = routeType;
        this.displayName = displayName;
        this.subtitle = subtitle;
        this.isActive = isActive;
    }

    public int getId() {
        return id;
    }

    public int getType() {
        return type;
    }

    @NonNull
    public AudioRouteType getRouteType() {
        return routeType;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    @NonNull
    public String getSubtitle() {
        return subtitle;
    }

    public boolean isActive() {
        return isActive;
    }

    @NonNull
    public AudioDeviceModel withActive(boolean active) {
        if (this.isActive == active) return this;
        return new AudioDeviceModel(id, type, routeType, displayName, subtitle, active);
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) return true;
        if (!(o instanceof AudioDeviceModel)) return false;
        AudioDeviceModel that = (AudioDeviceModel) o;
        return id == that.id
                && type == that.type
                && isActive == that.isActive
                && routeType == that.routeType
                && displayName.equals(that.displayName)
                && subtitle.equals(that.subtitle);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, type, routeType, displayName, subtitle, isActive);
    }

    @NonNull
    @Override
    public String toString() {
        return "AudioDeviceModel{"
                + "id=" + id
                + ", type=" + type
                + ", routeType=" + routeType
                + ", displayName='" + displayName + '\''
                + ", active=" + isActive
                + '}';
    }
}
