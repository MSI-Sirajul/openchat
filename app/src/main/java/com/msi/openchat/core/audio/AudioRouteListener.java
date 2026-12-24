package com.msi.openchat.core.audio;

import androidx.annotation.NonNull;

/**
 * Callback interface for real-time audio route updates emitted by {@link AudioRoutingManager}.
 */
public interface AudioRouteListener {
    void onAudioRouteStateChanged(@NonNull AudioRouteState state);
}
