package com.msi.openchat.core.audio;

import com.msi.openchat.service.call.AudioRoute;

/**
 * Canonical communication audio route categories used across Audio Calls, Video Calls,
 * Call Services, and the Audio Output Selector UI.
 */
public enum AudioRouteType {
    BLUETOOTH,
    WIRED_HEADSET,
    USB_HEADSET,
    SPEAKER,
    EARPIECE,
    OTHER;

    public boolean isExternalHeadset() {
        return this == BLUETOOTH || this == WIRED_HEADSET || this == USB_HEADSET;
    }

    public AudioRoute toLegacyAudioRoute() {
        switch (this) {
            case BLUETOOTH:
                return AudioRoute.BLUETOOTH;
            case WIRED_HEADSET:
            case USB_HEADSET:
                return AudioRoute.WIRED_HEADSET;
            case SPEAKER:
                return AudioRoute.SPEAKER;
            case EARPIECE:
            case OTHER:
            default:
                return AudioRoute.EARPIECE;
        }
    }

    public static AudioRouteType fromLegacyAudioRoute(AudioRoute route) {
        if (route == null) return EARPIECE;
        switch (route) {
            case BLUETOOTH:
                return BLUETOOTH;
            case WIRED_HEADSET:
                return WIRED_HEADSET;
            case SPEAKER:
                return SPEAKER;
            case EARPIECE:
            default:
                return EARPIECE;
        }
    }
}
