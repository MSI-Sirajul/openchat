package com.msi.openchat.core.audio;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.service.call.AudioRoute;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Shared real-time audio routing state consumed by Audio Call UI, Video Call UI,
 * Call Services, and the Audio Output Selector Bottom Sheet.
 */
public final class AudioRouteState {
    @NonNull
    public final AudioRouteType activeRoute;
    @Nullable
    public final AudioDeviceModel activeDevice;
    @NonNull
    public final List<AudioDeviceModel> availableDevices;
    public final boolean isSwitching;
    @Nullable
    public final AudioRouteType pendingRoute;
    public final boolean hasBluetoothMic;
    public final boolean hasWiredMic;

    public AudioRouteState(
            @NonNull AudioRouteType activeRoute,
            @Nullable AudioDeviceModel activeDevice,
            @NonNull List<AudioDeviceModel> availableDevices,
            boolean isSwitching,
            @Nullable AudioRouteType pendingRoute,
            boolean hasBluetoothMic,
            boolean hasWiredMic
    ) {
        this.activeRoute = activeRoute;
        this.activeDevice = activeDevice;
        this.availableDevices = Collections.unmodifiableList(new ArrayList<>(availableDevices));
        this.isSwitching = isSwitching;
        this.pendingRoute = pendingRoute;
        this.hasBluetoothMic = hasBluetoothMic;
        this.hasWiredMic = hasWiredMic;
    }

    @NonNull
    public static AudioRouteState defaultState(boolean defaultToSpeaker) {
        AudioRouteType route = defaultToSpeaker ? AudioRouteType.SPEAKER : AudioRouteType.EARPIECE;
        return new AudioRouteState(
                route,
                null,
                Collections.emptyList(),
                false,
                null,
                false,
                false
        );
    }

    @Nullable
    public String getActiveDeviceName() {
        return activeDevice != null ? activeDevice.getDisplayName() : null;
    }

    @NonNull
    public List<AudioRoute> getAvailableLegacyRoutes() {
        LinkedHashSet<AudioRoute> routes = new LinkedHashSet<>();
        for (AudioDeviceModel device : availableDevices) {
            routes.add(device.getRouteType().toLegacyAudioRoute());
        }
        if (routes.isEmpty()) {
            routes.add(AudioRoute.EARPIECE);
            routes.add(AudioRoute.SPEAKER);
        }
        return new ArrayList<>(routes);
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) return true;
        if (!(o instanceof AudioRouteState)) return false;
        AudioRouteState that = (AudioRouteState) o;
        return isSwitching == that.isSwitching
                && hasBluetoothMic == that.hasBluetoothMic
                && hasWiredMic == that.hasWiredMic
                && activeRoute == that.activeRoute
                && pendingRoute == that.pendingRoute
                && Objects.equals(activeDevice, that.activeDevice)
                && availableDevices.equals(that.availableDevices);
    }

    @Override
    public int hashCode() {
        return Objects.hash(activeRoute, activeDevice, availableDevices, isSwitching, pendingRoute, hasBluetoothMic, hasWiredMic);
    }
}
