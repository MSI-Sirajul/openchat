package com.msi.openchat.core.ai.tools;

import androidx.annotation.NonNull;

import org.json.JSONObject;

public final class AIToolCall {

    @NonNull public final String callId;
    @NonNull public final String toolName;
    @NonNull public final JSONObject arguments;

    public AIToolCall(
            @NonNull String callId,
            @NonNull String toolName,
            @NonNull JSONObject arguments
    ) {
        this.callId = callId;
        this.toolName = toolName;
        this.arguments = arguments;
    }
}
