package com.msi.openchat.core.ai.request;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.model.AIModelInfo;
import com.msi.openchat.core.ai.model.AIModelManager;
import com.msi.openchat.core.ai.model.ModelCapabilities;
import com.msi.openchat.core.ai.provider.AIProvider;
import com.msi.openchat.core.ai.provider.AIProviderManager;
import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.security.AIAuditLogger;
import com.msi.openchat.core.ai.security.AIErrorManager;
import com.msi.openchat.core.ai.usage.AIUsageManager;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates asynchronous/blocking AI inference execution, streaming, cancellation,
 * in-flight deduplication, exponential backoff retries, capability gating,
 * fallback provider/model switching, and usage/audit telemetry.
 */
public final class AIRequestManager {

    public interface RequestCallback {
        void onComplete(@NonNull AIResponse response);
    }

    public static final class RequestHandle implements AIProvider.CancellationToken {
        @NonNull public final String requestId;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);

        public RequestHandle(@NonNull String requestId) {
            this.requestId = requestId;
        }

        public void cancel() {
            cancelled.set(true);
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private static final int MAX_RETRIES = 2;
    private static final long INITIAL_BACKOFF_MS = 350L;

    private final AIProviderManager providerManager;
    private final AIModelManager modelManager;
    private final AIUsageManager usageManager;
    private final AIAuditLogger auditLogger;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);

    private final ConcurrentHashMap<String, RequestHandle> activeHandles = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<AIResponse>> deduplicatedInFlight =
            new ConcurrentHashMap<>();

    public AIRequestManager(
            @NonNull AIProviderManager providerManager,
            @NonNull AIModelManager modelManager,
            @NonNull AIUsageManager usageManager,
            @NonNull AIAuditLogger auditLogger
    ) {
        this.providerManager = providerManager;
        this.modelManager = modelManager;
        this.usageManager = usageManager;
        this.auditLogger = auditLogger;
    }

    @NonNull
    public RequestHandle executeAsync(
            @NonNull AIRequest request,
            @NonNull RequestCallback callback
    ) {
        RequestHandle handle = new RequestHandle(request.requestId);
        activeHandles.put(request.requestId, handle);
        executor.execute(() -> {
            try {
                AIResponse response = executeBlocking(request, handle);
                callback.onComplete(response);
            } finally {
                activeHandles.remove(request.requestId);
            }
        });
        return handle;
    }

    @NonNull
    public RequestHandle executeStreamAsync(
            @NonNull AIRequest request,
            @NonNull AIStreamListener listener
    ) {
        RequestHandle handle = new RequestHandle(request.requestId);
        activeHandles.put(request.requestId, handle);
        executor.execute(() -> {
            try {
                executeStreamBlocking(request, listener, handle);
            } finally {
                activeHandles.remove(request.requestId);
            }
        });
        return handle;
    }

    public boolean cancel(@NonNull String requestId) {
        RequestHandle handle = activeHandles.remove(requestId);
        if (handle != null) {
            handle.cancel();
            return true;
        }
        return false;
    }

    public void cancelAll() {
        for (RequestHandle handle : activeHandles.values()) {
            handle.cancel();
        }
        activeHandles.clear();
    }

    @NonNull
    public AIResponse executeBlocking(
            @NonNull AIRequest request,
            @Nullable RequestHandle handle
    ) {
        final String dedupKey = request.deduplicationKey;
        if (dedupKey != null && !dedupKey.isEmpty()) {
            CompletableFuture<AIResponse> existing = deduplicatedInFlight.get(dedupKey);
            if (existing != null) {
                try {
                    return existing.get();
                } catch (Exception ignored) {}
            }
            CompletableFuture<AIResponse> future = new CompletableFuture<>();
            CompletableFuture<AIResponse> race = deduplicatedInFlight.putIfAbsent(dedupKey, future);
            if (race != null) {
                try {
                    return race.get();
                } catch (Exception ignored) {}
            }
            try {
                AIResponse resp = executeBlockingInternal(request, handle);
                future.complete(resp);
                return resp;
            } finally {
                deduplicatedInFlight.remove(dedupKey);
            }
        }
        return executeBlockingInternal(request, handle);
    }

    @NonNull
    private AIResponse executeBlockingInternal(
            @NonNull AIRequest request,
            @Nullable RequestHandle handle
    ) {
        long totalStart = System.currentTimeMillis();
        AIProviderType primaryType = request.overrideProvider != null
                ? request.overrideProvider
                : providerManager.getActiveProviderType(request.userId);
        boolean needTools = !request.tools.isEmpty();

        String modelId = providerManager.resolveModelId(
                request.userId,
                primaryType,
                request.overrideModelId,
                request.executionMode,
                needTools,
                false
        );

        if (modelId == null || modelId.isEmpty()) {
            AIErrorManager.AIError err = new AIErrorManager.AIError(
                    AIErrorManager.ErrorCode.MODEL_UNAVAILABLE,
                    "No compatible model selected or discovered for " + primaryType.displayName + ".",
                    "empty_model_id",
                    0,
                    false
            );
            AIResponse fail = attemptFallbacks(request, primaryType, err, handle, totalStart);
            recordUsage(request, fail);
            return fail;
        }

        AIRequest prepared = adaptRequestToCapabilities(request, primaryType, modelId);
        AIResponse primaryResp = executeWithRetries(
                providerManager.getProvider(primaryType),
                request.userId,
                modelId,
                prepared,
                handle,
                false
        );

        if (primaryResp.success || (handle != null && handle.isCancelled())) {
            recordUsage(request, primaryResp);
            return primaryResp;
        }

        // Same-provider fallback to another verified-free OpenRouter model before switching providers
        if (primaryType == AIProviderType.OPENROUTER && primaryResp.error != null
                && primaryResp.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS) {
            List<AIModelInfo> freeModels = modelManager.getVerifiedFreeModels(request.userId, AIProviderType.OPENROUTER);
            for (AIModelInfo candidate : freeModels) {
                if (handle != null && handle.isCancelled()) break;
                if (candidate.modelId.equals(modelId)) continue;
                AIRequest adapted = adaptRequestToCapabilities(request, AIProviderType.OPENROUTER, candidate.modelId);
                AIResponse alt = providerManager.getProvider(AIProviderType.OPENROUTER)
                        .execute(request.userId, candidate.modelId, adapted, handle);
                if (alt.success) {
                    AIResponse wrapped = AIResponse.success(
                            alt.providerType,
                            alt.modelId,
                            alt.text,
                            alt.toolCalls,
                            alt.promptTokens,
                            alt.completionTokens,
                            System.currentTimeMillis() - totalStart,
                            true
                    );
                    auditLogger.log(
                            request.userId,
                            "OPENROUTER_FREE_FALLBACK",
                            "Switched from " + modelId + " to verified-free " + candidate.modelId,
                            true
                    );
                    recordUsage(request, wrapped);
                    return wrapped;
                }
            }
        }

        AIErrorManager.AIError primaryErr = primaryResp.error != null
                ? primaryResp.error
                : new AIErrorManager.AIError(AIErrorManager.ErrorCode.UNKNOWN, "Primary request failed.", "failed", 0, false);

        AIResponse finalResp = attemptFallbacks(request, primaryType, primaryErr, handle, totalStart);
        recordUsage(request, finalResp);
        return finalResp;
    }

    public void executeStreamBlocking(
            @NonNull AIRequest request,
            @NonNull AIStreamListener listener,
            @Nullable RequestHandle handle
    ) {
        long start = System.currentTimeMillis();
        AIProviderType primaryType = request.overrideProvider != null
                ? request.overrideProvider
                : providerManager.getActiveProviderType(request.userId);
        boolean needTools = !request.tools.isEmpty();

        String modelId = providerManager.resolveModelId(
                request.userId,
                primaryType,
                request.overrideModelId,
                request.executionMode,
                needTools,
                false
        );

        if (modelId == null || modelId.isEmpty()) {
            AIResponse fallback = executeBlocking(request, handle);
            if (fallback.success) {
                if (!fallback.text.isEmpty()) listener.onChunk(fallback.text);
                listener.onComplete(fallback);
            } else {
                listener.onError(fallback.error != null
                        ? fallback.error
                        : AIErrorManager.unconfigured(primaryType.displayName));
            }
            return;
        }

        AIRequest prepared = adaptRequestToCapabilities(request, primaryType, modelId);
        ModelCapabilities caps = providerManager.getCapabilities(request.userId, primaryType, modelId);
        if (caps != null && !caps.streamingSupported) {
            AIResponse unary = executeBlocking(prepared, handle);
            if (unary.success) {
                if (!unary.text.isEmpty()) listener.onChunk(unary.text);
                listener.onComplete(unary);
            } else {
                listener.onError(unary.error != null
                        ? unary.error
                        : AIErrorManager.unconfigured(primaryType.displayName));
            }
            return;
        }

        final AtomicBoolean completed = new AtomicBoolean(false);
        AIStreamListener wrappedListener = new AIStreamListener() {
            @Override
            public void onChunk(@NonNull String textDelta) {
                listener.onChunk(textDelta);
            }

            @Override
            public void onComplete(@NonNull AIResponse finalResponse) {
                if (completed.compareAndSet(false, true)) {
                    recordUsage(request, finalResponse);
                    listener.onComplete(finalResponse);
                }
            }

            @Override
            public void onError(@NonNull AIErrorManager.AIError error) {
                if (handle != null && handle.isCancelled()) {
                    if (completed.compareAndSet(false, true)) {
                        listener.onError(error);
                    }
                    return;
                }
                // Fall back to non-streaming / alternate providers if zero chunks emitted
                AIResponse fallback = attemptFallbacks(request, primaryType, error, handle, start);
                recordUsage(request, fallback);
                if (fallback.success) {
                    if (completed.compareAndSet(false, true)) {
                        if (!fallback.text.isEmpty()) listener.onChunk(fallback.text);
                        listener.onComplete(fallback);
                    }
                } else if (completed.compareAndSet(false, true)) {
                    listener.onError(fallback.error != null ? fallback.error : error);
                }
            }
        };

        providerManager.getProvider(primaryType).executeStream(
                request.userId,
                modelId,
                prepared,
                wrappedListener,
                handle
        );
    }

    @NonNull
    private AIResponse executeWithRetries(
            @NonNull AIProvider provider,
            @NonNull String userId,
            @NonNull String modelId,
            @NonNull AIRequest request,
            @Nullable RequestHandle handle,
            boolean fromFallback
    ) {
        AIResponse last = null;
        long backoffMs = INITIAL_BACKOFF_MS;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            if (handle != null && handle.isCancelled()) {
                return AIResponse.failure(
                        provider.getType(),
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.CANCELLED, "Request cancelled.", "cancelled", 0, false),
                        0L
                );
            }
            AIResponse resp = provider.execute(userId, modelId, request, handle);
            if (resp.success) {
                return fromFallback
                        ? AIResponse.success(
                                resp.providerType,
                                resp.modelId,
                                resp.text,
                                resp.toolCalls,
                                resp.promptTokens,
                                resp.completionTokens,
                                resp.latencyMs,
                                true
                        )
                        : resp;
            }
            last = resp;
            if (resp.error == null || !resp.error.retryable || attempt == MAX_RETRIES) {
                break;
            }
            try {
                Thread.sleep(backoffMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
            backoffMs *= 2L;
        }
        return last != null
                ? last
                : AIResponse.failure(
                        provider.getType(),
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.UNKNOWN, "Execution failed.", "unknown", 0, false),
                        0L
                );
    }

    @NonNull
    private AIResponse attemptFallbacks(
            @NonNull AIRequest request,
            @NonNull AIProviderType failedType,
            @NonNull AIErrorManager.AIError primaryError,
            @Nullable RequestHandle handle,
            long totalStart
    ) {
        if (handle != null && handle.isCancelled()) {
            return AIResponse.failure(failedType, "", primaryError, System.currentTimeMillis() - totalStart);
        }
        List<AIProviderType> fallbacks = providerManager.getFallbackProviders(request.userId, failedType);
        for (AIProviderType fbType : fallbacks) {
            if (handle != null && handle.isCancelled()) break;
            String fbModel = providerManager.resolveModelId(
                    request.userId,
                    fbType,
                    null,
                    request.executionMode,
                    !request.tools.isEmpty(),
                    false
            );
            if (fbModel == null || fbModel.isEmpty()) continue;
            AIRequest adapted = adaptRequestToCapabilities(request, fbType, fbModel);
            AIResponse fbResp = providerManager.getProvider(fbType)
                    .execute(request.userId, fbModel, adapted, handle);
            if (fbResp.success) {
                auditLogger.log(
                        request.userId,
                        "PROVIDER_FALLBACK",
                        "Fell back from " + failedType.displayName + " to " + fbType.displayName + " (" + fbModel + ")",
                        true
                );
                return AIResponse.success(
                        fbResp.providerType,
                        fbResp.modelId,
                        fbResp.text,
                        fbResp.toolCalls,
                        fbResp.promptTokens,
                        fbResp.completionTokens,
                        System.currentTimeMillis() - totalStart,
                        true
                );
            }
        }
        return AIResponse.failure(failedType, "", primaryError, System.currentTimeMillis() - totalStart);
    }

    @NonNull
    private AIRequest adaptRequestToCapabilities(
            @NonNull AIRequest source,
            @NonNull AIProviderType providerType,
            @NonNull String modelId
    ) {
        ModelCapabilities caps = providerManager.getCapabilities(source.userId, providerType, modelId);
        if (caps == null) return source;
        int cappedTokens = Math.min(source.maxOutputTokens, caps.maxOutputTokens);
        boolean keepTools = caps.functionCallingSupported;
        boolean keepJson = source.requireJsonOutput && caps.structuredOutputSupported;
        if (cappedTokens == source.maxOutputTokens
                && (keepTools || source.tools.isEmpty())
                && keepJson == source.requireJsonOutput) {
            return source;
        }
        AIRequest.Builder b = new AIRequest.Builder()
                .requestId(source.requestId)
                .userId(source.userId)
                .overrideProvider(source.overrideProvider)
                .overrideModelId(source.overrideModelId)
                .executionMode(source.executionMode)
                .systemPrompt(source.systemPrompt)
                .messages(source.messages)
                .stream(source.stream && caps.streamingSupported)
                .requireJsonOutput(keepJson)
                .maxOutputTokens(cappedTokens)
                .temperature(source.temperature)
                .requestType(source.requestType)
                .timeoutMs(source.timeoutMs)
                .deduplicationKey(source.deduplicationKey);
        if (keepTools) {
            b.tools(source.tools);
        }
        return b.build();
    }

    private void recordUsage(@NonNull AIRequest request, @NonNull AIResponse response) {
        int estPrompt = response.promptTokens;
        if (estPrompt <= 0) {
            int chars = request.systemPrompt != null ? request.systemPrompt.length() : 0;
            for (AIRequest.Message m : request.messages) chars += m.content.length();
            estPrompt = Math.max(1, chars / 4);
        }
        int estCompletion = response.completionTokens > 0
                ? response.completionTokens
                : Math.max(0, response.text.length() / 4);
        usageManager.recordRequest(
                request.userId,
                response.providerType,
                response.modelId,
                request.executionMode,
                request.requestType,
                estPrompt,
                estCompletion,
                response.latencyMs,
                response.success,
                response.error != null ? response.error.code.name() : "OK"
        );
    }
}
