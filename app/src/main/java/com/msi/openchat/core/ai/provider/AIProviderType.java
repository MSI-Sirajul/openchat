package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public enum AIProviderType {
    GEMINI("gemini", "gemini", "Google Gemini", "https://generativelanguage.googleapis.com"),
    OPENROUTER("openrouter", "openrouter", "OpenRouter", "https://openrouter.ai/api/v1"),
    CUSTOM_OPENAI("custom_openai", "custom_openai", "Custom OpenAI-Compatible", "");

    @NonNull public final String storageKey;
    @NonNull public final String jniKey;
    @NonNull public final String displayName;
    @NonNull public final String defaultBaseUrl;

    AIProviderType(
            @NonNull String storageKey,
            @NonNull String jniKey,
            @NonNull String displayName,
            @NonNull String defaultBaseUrl
    ) {
        this.storageKey = storageKey;
        this.jniKey = jniKey;
        this.displayName = displayName;
        this.defaultBaseUrl = defaultBaseUrl;
    }

    @NonNull
    public static AIProviderType fromKey(@Nullable String key) {
        if (key == null) return GEMINI;
        for (AIProviderType value : values()) {
            if (value.storageKey.equalsIgnoreCase(key.trim())) {
                return value;
            }
        }
        return GEMINI;
    }
}
