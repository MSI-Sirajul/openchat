package com.msi.openchat.core.ai.request;

import androidx.annotation.NonNull;

import com.msi.openchat.core.ai.security.AIErrorManager;
import com.msi.openchat.core.ai.tools.AIToolCall;

public interface AIStreamListener {
    void onChunk(@NonNull String deltaText);
    default void onToolCallDetected(@NonNull AIToolCall toolCall) {}
    void onComplete(@NonNull AIResponse response);
    void onError(@NonNull AIErrorManager.AIError error);
}
