package com.msi.openchat.core.ai.tools;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

public final class AIToolResult {

    public enum Status {
        SUCCESS,
        CONFIRMATION_REQUIRED,
        PERMISSION_DENIED,
        VALIDATION_ERROR,
        EXECUTION_ERROR
    }

    @NonNull public final Status status;
    @NonNull public final String toolName;
    @NonNull public final String message;
    @NonNull public final JSONObject data;
    @Nullable public final String confirmationPrompt;

    public AIToolResult(
            @NonNull Status status,
            @NonNull String toolName,
            @NonNull String message,
            @NonNull JSONObject data,
            @Nullable String confirmationPrompt
    ) {
        this.status = status;
        this.toolName = toolName;
        this.message = message;
        this.data = data;
        this.confirmationPrompt = confirmationPrompt;
    }

    @NonNull
    public static AIToolResult success(@NonNull String toolName, @NonNull String message, @NonNull JSONObject data) {
        return new AIToolResult(Status.SUCCESS, toolName, message, data, null);
    }

    @NonNull
    public static AIToolResult needsConfirmation(
            @NonNull String toolName,
            @NonNull String prompt,
            @NonNull JSONObject previewData
    ) {
        return new AIToolResult(Status.CONFIRMATION_REQUIRED, toolName, prompt, previewData, prompt);
    }

    @NonNull
    public static AIToolResult denied(@NonNull String toolName, @NonNull String message) {
        return new AIToolResult(Status.PERMISSION_DENIED, toolName, message, new JSONObject(), null);
    }

    @NonNull
    public static AIToolResult validationError(@NonNull String toolName, @NonNull String message) {
        return new AIToolResult(Status.VALIDATION_ERROR, toolName, message, new JSONObject(), null);
    }

    @NonNull
    public static AIToolResult executionError(@NonNull String toolName, @NonNull String message) {
        return new AIToolResult(Status.EXECUTION_ERROR, toolName, message, new JSONObject(), null);
    }
}
