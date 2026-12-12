package com.msi.openchat.core.ai.request;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.security.AIErrorManager;
import com.msi.openchat.core.ai.tools.AIToolCall;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Unified inference response returned across Gemini, OpenRouter, and Custom OpenAI-compatible providers.
 */
public final class AIResponse {

    public final boolean success;
    @NonNull public final AIProviderType providerType;
    @NonNull public final String modelId;
    @NonNull public final String text;
    @NonNull public final List<AIToolCall> toolCalls;
    @Nullable public final AIErrorManager.AIError error;
    public final int promptTokens;
    public final int completionTokens;
    public final long latencyMs;
    public final boolean fromFallback;

    public AIResponse(
            boolean success,
            @NonNull AIProviderType providerType,
            @NonNull String modelId,
            @NonNull String text,
            @NonNull List<AIToolCall> toolCalls,
            @Nullable AIErrorManager.AIError error,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            boolean fromFallback
    ) {
        this.success = success;
        this.providerType = providerType;
        this.modelId = modelId;
        this.text = text;
        this.toolCalls = Collections.unmodifiableList(new ArrayList<>(toolCalls));
        this.error = error;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.latencyMs = latencyMs;
        this.fromFallback = fromFallback;
    }

    @NonNull
    public static AIResponse success(
            @NonNull AIProviderType providerType,
            @NonNull String modelId,
            @NonNull String text,
            @NonNull List<AIToolCall> toolCalls,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            boolean fromFallback
    ) {
        return new AIResponse(
                true,
                providerType,
                modelId,
                text,
                toolCalls,
                null,
                promptTokens,
                completionTokens,
                latencyMs,
                fromFallback
        );
    }

    @NonNull
    public static AIResponse failure(
            @NonNull AIProviderType providerType,
            @NonNull String modelId,
            @NonNull AIErrorManager.AIError error,
            long latencyMs
    ) {
        return new AIResponse(
                false,
                providerType,
                modelId,
                "",
                Collections.emptyList(),
                error,
                0,
                0,
                latencyMs,
                false
        );
    }
}
