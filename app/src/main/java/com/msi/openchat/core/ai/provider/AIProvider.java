package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.model.AIModelInfo;
import com.msi.openchat.core.ai.model.ModelCapabilities;
import com.msi.openchat.core.ai.request.AIRequest;
import com.msi.openchat.core.ai.request.AIResponse;
import com.msi.openchat.core.ai.request.AIStreamListener;
import com.msi.openchat.core.ai.security.AIErrorManager;

import java.util.List;

/**
 * Common abstraction implemented by all AI provider adapters (Gemini, OpenRouter, Custom OpenAI).
 */
public interface AIProvider {

    final class DiscoveryResult {
        public final boolean success;
        @NonNull public final List<AIModelInfo> models;
        @Nullable public final AIErrorManager.AIError error;
        public final long latencyMs;

        public DiscoveryResult(
                boolean success,
                @NonNull List<AIModelInfo> models,
                @Nullable AIErrorManager.AIError error,
                long latencyMs
        ) {
            this.success = success;
            this.models = models;
            this.error = error;
            this.latencyMs = latencyMs;
        }
    }

    final class ConnectionTestResult {
        public final boolean reachable;
        public final boolean authenticated;
        public final int discoveredModelCount;
        public final long latencyMs;
        @NonNull public final String message;
        @Nullable public final AIErrorManager.AIError error;

        public ConnectionTestResult(
                boolean reachable,
                boolean authenticated,
                int discoveredModelCount,
                long latencyMs,
                @NonNull String message,
                @Nullable AIErrorManager.AIError error
        ) {
            this.reachable = reachable;
            this.authenticated = authenticated;
            this.discoveredModelCount = discoveredModelCount;
            this.latencyMs = latencyMs;
            this.message = message;
            this.error = error;
        }
    }

    interface CancellationToken {
        boolean isCancelled();
    }

    @NonNull
    AIProviderType getType();

    boolean isConfigured(@NonNull String userId);

    @NonNull
    DiscoveryResult discoverModels(@NonNull String userId);

    @NonNull
    ConnectionTestResult testConnection(@NonNull String userId, @Nullable String optionalModelId);

    @Nullable
    ModelCapabilities getCapabilities(@NonNull String userId, @NonNull String modelId);

    @NonNull
    AIResponse execute(
            @NonNull String userId,
            @NonNull String modelId,
            @NonNull AIRequest request,
            @Nullable CancellationToken cancellationToken
    );

    void executeStream(
            @NonNull String userId,
            @NonNull String modelId,
            @NonNull AIRequest request,
            @NonNull AIStreamListener listener,
            @Nullable CancellationToken cancellationToken
    );
}
