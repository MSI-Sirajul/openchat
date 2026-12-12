package com.msi.openchat.core.ai.model;

import androidx.annotation.NonNull;

import com.msi.openchat.core.ai.provider.AIProviderType;

/**
 * Represents a discovered or cached AI model bound to a specific {@link AIProviderType}.
 */
public final class AIModelInfo {

    @NonNull public final AIProviderType providerType;
    @NonNull public final String modelId;
    @NonNull public final String displayName;
    @NonNull public final String description;
    @NonNull public final ModelCapabilities capabilities;
    public final long lastVerifiedAtMs;

    public AIModelInfo(
            @NonNull AIProviderType providerType,
            @NonNull String modelId,
            @NonNull String displayName,
            @NonNull String description,
            @NonNull ModelCapabilities capabilities,
            long lastVerifiedAtMs
    ) {
        this.providerType = providerType;
        this.modelId = modelId;
        this.displayName = displayName.isEmpty() ? modelId : displayName;
        this.description = description;
        this.capabilities = capabilities;
        this.lastVerifiedAtMs = lastVerifiedAtMs;
    }

    public boolean isVerifiedFree() {
        return capabilities.pricing.isVerifiedFree();
    }

    @NonNull
    public AIModelInfo withAvailability(@NonNull ModelAvailabilityStatus status) {
        ModelCapabilities updatedCaps = new ModelCapabilities.Builder()
                .textInput(capabilities.textInput)
                .textOutput(capabilities.textOutput)
                .imageUnderstanding(capabilities.imageUnderstanding)
                .audioCapabilities(capabilities.audioCapabilities)
                .contextLength(capabilities.contextLength)
                .maxOutputTokens(capabilities.maxOutputTokens)
                .streamingSupported(capabilities.streamingSupported)
                .functionCallingSupported(capabilities.functionCallingSupported)
                .structuredOutputSupported(capabilities.structuredOutputSupported)
                .pricing(capabilities.pricing)
                .availabilityStatus(status)
                .build();
        return new AIModelInfo(
                providerType,
                modelId,
                displayName,
                description,
                updatedCaps,
                System.currentTimeMillis()
        );
    }
}
