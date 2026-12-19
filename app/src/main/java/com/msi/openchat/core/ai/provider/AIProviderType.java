package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public enum AIProviderType {
    GEMINI("gemini", "gemini", "Google Gemini", "https://generativelanguage.googleapis.com"),
    OPENROUTER("openrouter", "openrouter", "OpenRouter", "https://openrouter.ai/api/v1"),
    OPENAI("openai", "openai", "OpenAI", "https://api.openai.com/v1"),
    DEEPSEEK("deepseek", "deepseek", "DeepSeek", "https://api.deepseek.com/v1"),
    CLAUDE("claude", "claude", "Anthropic Claude", "https://api.anthropic.com/v1"),
    GROQ("groq", "groq", "Groq", "https://api.groq.com/openai/v1"),
    MISTRAL("mistral", "mistral", "Mistral AI", "https://api.mistral.ai/v1"),
    XAI("xai", "xai", "xAI (Grok)", "https://api.x.ai/v1"),
    COHERE("cohere", "cohere", "Cohere", "https://api.cohere.ai/compatibility/v1"),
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
