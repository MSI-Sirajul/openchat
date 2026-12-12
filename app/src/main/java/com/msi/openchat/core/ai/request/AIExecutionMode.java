package com.msi.openchat.core.ai.request;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Execution modes that genuinely control context window size, output token budget,
 * memory/history retrieval depth, temperature, and tool-chaining depth.
 */
public enum AIExecutionMode {
    FAST("Fast", 6, 4096, 512, 0.3f, 2, false, 0),
    BALANCED("Balanced", 14, 12288, 1536, 0.6f, 4, true, 6),
    ADVANCED("Advanced", 28, 32768, 4096, 0.75f, 8, true, 16);

    @NonNull public final String label;
    public final int maxHistoryMessages;
    public final int maxContextTokens;
    public final int maxOutputTokens;
    public final float temperature;
    public final int maxToolSteps;
    public final boolean includeRelevantMemory;
    public final int maxMemoryItems;

    AIExecutionMode(
            @NonNull String label,
            int maxHistoryMessages,
            int maxContextTokens,
            int maxOutputTokens,
            float temperature,
            int maxToolSteps,
            boolean includeRelevantMemory,
            int maxMemoryItems
    ) {
        this.label = label;
        this.maxHistoryMessages = maxHistoryMessages;
        this.maxContextTokens = maxContextTokens;
        this.maxOutputTokens = maxOutputTokens;
        this.temperature = temperature;
        this.maxToolSteps = maxToolSteps;
        this.includeRelevantMemory = includeRelevantMemory;
        this.maxMemoryItems = maxMemoryItems;
    }

    @NonNull
    public static AIExecutionMode fromName(@Nullable String name) {
        if (name == null) return BALANCED;
        for (AIExecutionMode mode : values()) {
            if (mode.name().equalsIgnoreCase(name.trim())) {
                return mode;
            }
        }
        return BALANCED;
    }

    @NonNull
    public static AIExecutionMode fromKey(@Nullable String key) {
        return fromName(key);
    }
}
