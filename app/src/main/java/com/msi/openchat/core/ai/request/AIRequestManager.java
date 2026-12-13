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
import com.msi.openchat.core.ai.storage.AIProviderConfigEntity;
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
 * automatic same-provider verified-free model patching on paid/402/model failures,
 * cross-provider fallback routing, output sanitization, and usage/audit telemetry.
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
    private static final int MAX_SAME_PROVIDER_FREE_CANDIDATES = 3;
    private static final long INITIAL_BACKOFF_MS = 300L;

    private final AIProviderManager providerManager;
    private final AIModelManager modelManager;
    private final AIUsageManager usageManager;
    private final AIAuditLogger auditLogger;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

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

        // If configured on OpenRouter with no cached model ID yet, discover catalog on demand first.
        if ((modelId == null || modelId.isEmpty())
                && providerManager.getProvider(primaryType).isConfigured(request.userId)) {
            providerManager.discoverAndCacheModels(request.userId, primaryType);
            modelId = providerManager.resolveModelId(
                    request.userId,
                    primaryType,
                    request.overrideModelId,
                    request.executionMode,
                    needTools,
                    false
            );
        }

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

        if ((primaryResp.success && hasUsableContent(primaryResp))
                || (handle != null && handle.isCancelled())) {
            AIResponse sanitized = sanitizeSuccessResponse(primaryResp);
            recordUsage(request, sanitized);
            return sanitized;
        }

        // Same-provider fallback: patch paid/quota (402), unavailable (404), rate-limited (429),
        // or empty responses with the best verified-free model from cache or fresh discovery.
        AIResponse sameProviderRecovered = attemptSameProviderFreeFallback(
                request,
                primaryType,
                modelId,
                primaryResp.error,
                handle,
                totalStart
        );
        if (sameProviderRecovered != null) {
            recordUsage(request, sameProviderRecovered);
            return sameProviderRecovered;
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

        if ((modelId == null || modelId.isEmpty())
                && providerManager.getProvider(primaryType).isConfigured(request.userId)) {
            providerManager.discoverAndCacheModels(request.userId, primaryType);
            modelId = providerManager.resolveModelId(
                    request.userId,
                    primaryType,
                    request.overrideModelId,
                    request.executionMode,
                    needTools,
                    false
            );
        }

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

        final String primaryModelId = modelId;
        AIRequest prepared = adaptRequestToCapabilities(request, primaryType, primaryModelId);
        ModelCapabilities caps = providerManager.getCapabilities(request.userId, primaryType, primaryModelId);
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
        final AtomicBoolean receivedAnyChunk = new AtomicBoolean(false);
        AIStreamListener wrappedListener = new AIStreamListener() {
            @Override
            public void onChunk(@NonNull String textDelta) {
                if (!textDelta.isEmpty()) {
                    receivedAnyChunk.set(true);
                    listener.onChunk(AIErrorManager.sanitizeMessage(textDelta));
                }
            }

            @Override
            public void onComplete(@NonNull AIResponse finalResponse) {
                if (finalResponse.text.trim().isEmpty() && !receivedAnyChunk.get()
                        && (handle == null || !handle.isCancelled())) {
                    // Treat empty stream completion as a soft failure so fallback free models can recover
                    onError(new AIErrorManager.AIError(
                            AIErrorManager.ErrorCode.MODEL_UNAVAILABLE,
                            "Model returned an empty response.",
                            "empty_stream",
                            200,
                            false
                    ));
                    return;
                }
                if (completed.compareAndSet(false, true)) {
                    AIResponse sanitized = sanitizeSuccessResponse(finalResponse);
                    recordUsage(request, sanitized);
                    listener.onComplete(sanitized);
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

                // Only recover transparently if zero partial chunks have already reached the UI
                if (!receivedAnyChunk.get()) {
                    AIResponse sameProviderRecovered = attemptSameProviderFreeFallback(
                            request,
                            primaryType,
                            primaryModelId,
                            error,
                            handle,
                            start
                    );
                    if (sameProviderRecovered != null && completed.compareAndSet(false, true)) {
                        recordUsage(request, sameProviderRecovered);
                        if (!sameProviderRecovered.text.isEmpty()) listener.onChunk(sameProviderRecovered.text);
                        listener.onComplete(sameProviderRecovered);
                        return;
                    }

                    AIResponse fallback = attemptFallbacks(request, primaryType, error, handle, start);
                    recordUsage(request, fallback);
                    if (fallback.success) {
                        if (completed.compareAndSet(false, true)) {
                            if (!fallback.text.isEmpty()) listener.onChunk(fallback.text);
                            listener.onComplete(fallback);
                        }
                        return;
                    } else if (completed.compareAndSet(false, true)) {
                        listener.onError(fallback.error != null ? fallback.error : error);
                        return;
                    }
                }

                if (completed.compareAndSet(false, true)) {
                    listener.onError(error);
                }
            }
        };

        providerManager.getProvider(primaryType).executeStream(
                request.userId,
                primaryModelId,
                prepared,
                wrappedListener,
                handle
        );
    }

    @Nullable
    private AIResponse attemptSameProviderFreeFallback(
            @NonNull AIRequest request,
            @NonNull AIProviderType providerType,
            @NonNull String failedModelId,
            @Nullable AIErrorManager.AIError error,
            @Nullable RequestHandle handle,
            long totalStart
    ) {
        if (!AIErrorManager.isSameProviderFreeModelFallbackEligible(error)) {
            return null;
        }
        if (handle != null && handle.isCancelled()) {
            return null;
        }

        boolean needTools = !request.tools.isEmpty();
        List<String> candidates = modelManager.getRankedFallbackModelIds(
                request.userId,
                providerType,
                failedModelId,
                request.executionMode,
                needTools,
                false
        );

        // If cache is empty and error indicates paid/402/unavailable model, discover live catalog once to patch cache
        if (candidates.isEmpty() && AIErrorManager.shouldRefreshCatalogOnFailure(error)) {
            AIProvider.DiscoveryResult disc = providerManager.discoverAndCacheModels(request.userId, providerType);
            if (disc.success) {
                candidates = modelManager.getRankedFallbackModelIds(
                        request.userId,
                        providerType,
                        failedModelId,
                        request.executionMode,
                        needTools,
                        false
                );
            }
        }

        int tried = 0;
        for (String candidateId : candidates) {
            if (tried >= MAX_SAME_PROVIDER_FREE_CANDIDATES) break;
            if (handle != null && handle.isCancelled()) break;
            if (candidateId.equals(failedModelId)) continue;

            tried++;
            AIRequest adapted = adaptRequestToCapabilities(request, providerType, candidateId);
            AIResponse alt = providerManager.getProvider(providerType)
                    .execute(request.userId, candidateId, adapted, handle);
            if (alt.success && hasUsableContent(alt)) {
                AIResponse wrapped = AIResponse.success(
                        alt.providerType,
                        alt.modelId,
                        AIErrorManager.sanitizeModelOutput(alt.text),
                        alt.toolCalls,
                        alt.promptTokens,
                        alt.completionTokens,
                        System.currentTimeMillis() - totalStart,
                        true
                );
                // Persist the healthy free fallback when a paid model failed with 402
                if (error != null && error.code == AIErrorManager.ErrorCode.PAYMENT_OR_QUOTA) {
                    AIProviderConfigEntity cfg = providerManager.getOrCreateProviderConfig(request.userId, providerType);
                    if (providerType == AIProviderType.OPENROUTER) {
                        providerManager.saveSelectedModel(request.userId, providerType, candidateId, cfg.autoSelectFree);
                    } else {
                        providerManager.saveSelectedModel(request.userId, providerType, candidateId, false);
                    }
                }
                auditLogger.log(
                        request.userId,
                        "FREE_MODEL_AUTO_FALLBACK",
                        providerType.displayName + ": switched from " + failedModelId + " to free model " + candidateId,
                        true
                );
                return wrapped;
            }
        }
        return null;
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
            if ((fbModel == null || fbModel.isEmpty())
                    && providerManager.getProvider(fbType).isConfigured(request.userId)) {
                providerManager.discoverAndCacheModels(request.userId, fbType);
                fbModel = providerManager.resolveModelId(
                        request.userId,
                        fbType,
                        null,
                        request.executionMode,
                        !request.tools.isEmpty(),
                        false
                );
            }
            if (fbModel == null || fbModel.isEmpty()) continue;
            AIRequest adapted = adaptRequestToCapabilities(request, fbType, fbModel);
            AIResponse fbResp = providerManager.getProvider(fbType)
                    .execute(request.userId, fbModel, adapted, handle);
            if (fbResp.success && hasUsableContent(fbResp)) {
                auditLogger.log(
                        request.userId,
                        "PROVIDER_FALLBACK",
                        "Fell back from " + failedType.displayName + " to " + fbType.displayName + " (" + fbModel + ")",
                        true
                );
                return AIResponse.success(
                        fbResp.providerType,
                        fbResp.modelId,
                        AIErrorManager.sanitizeModelOutput(fbResp.text),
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

    private static boolean hasUsableContent(@NonNull AIResponse resp) {
        return !resp.text.trim().isEmpty() || !resp.toolCalls.isEmpty();
    }

    @NonNull
    private static AIResponse sanitizeSuccessResponse(@NonNull AIResponse resp) {
        if (!resp.success || resp.text.isEmpty()) return resp;
        String clean = AIErrorManager.sanitizeModelOutput(resp.text);
        if (clean.equals(resp.text)) return resp;
        return AIResponse.success(
                resp.providerType,
                resp.modelId,
                clean,
                resp.toolCalls,
                resp.promptTokens,
                resp.completionTokens,
                resp.latencyMs,
                resp.fromFallback
        );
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
