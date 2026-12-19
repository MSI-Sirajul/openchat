package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.msi.openchat.core.ai.model.AIModelInfo;
import com.msi.openchat.core.ai.model.ModelAvailabilityStatus;
import com.msi.openchat.core.ai.model.ModelCapabilities;
import com.msi.openchat.core.ai.model.PricingInfo;
import com.msi.openchat.core.ai.request.AIRequest;
import com.msi.openchat.core.ai.request.AIResponse;
import com.msi.openchat.core.ai.request.AIResponseParser;
import com.msi.openchat.core.ai.request.AIStreamListener;
import com.msi.openchat.core.ai.security.AICredentialManager;
import com.msi.openchat.core.ai.security.AIErrorManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Shared OpenAI-compatible adapter for built-in cloud AI providers (OpenAI, DeepSeek, Groq,
 * Mistral AI, xAI Grok, and Cohere) with bundled HTTPS base URLs, live {@code /models} discovery
 * with curated fallback models, SSE streaming, and strict encrypted credential isolation.
 */
public final class BuiltInOpenAIProvider implements AIProvider {

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private final AIProviderType type;
    private final AICredentialManager credentialManager;
    private final Map<String, AIModelInfo> modelCache = new ConcurrentHashMap<>();
    private final List<AIModelInfo> curatedModels;
    private volatile String baseUrlOverride;

    public BuiltInOpenAIProvider(
            @NonNull AIProviderType type,
            @NonNull AICredentialManager credentialManager
    ) {
        this.type = type;
        this.credentialManager = credentialManager;
        this.curatedModels = Collections.unmodifiableList(buildCuratedModels(type));
        for (AIModelInfo info : this.curatedModels) {
            modelCache.put(info.modelId, info);
        }
    }

    @VisibleForTesting
    public void setBaseUrlOverrideForTests(@Nullable String baseUrl) {
        this.baseUrlOverride = baseUrl;
    }

    @NonNull
    private String baseUrl() {
        String custom = baseUrlOverride;
        return (custom != null && !custom.trim().isEmpty())
                ? custom.trim()
                : type.defaultBaseUrl;
    }

    @NonNull
    @Override
    public AIProviderType getType() {
        return type;
    }

    @Override
    public boolean isConfigured(@NonNull String userId) {
        return credentialManager.inspectCredential(userId, type).configured;
    }

    @NonNull
    @Override
    public DiscoveryResult discoverModels(@NonNull String userId) {
        long start = System.currentTimeMillis();
        return credentialManager.withCredential(userId, type, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        AIErrorManager.unconfigured(type.displayName),
                        System.currentTimeMillis() - start
                );
            }
            Request req = new Request.Builder()
                    .url(baseUrl() + "/models")
                    .get()
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(req).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    if (resp.code() == 401 || resp.code() == 403) {
                        return new DiscoveryResult(
                                false,
                                new ArrayList<>(),
                                AIErrorManager.fromHttpStatus(resp.code(), type.displayName, body),
                                elapsed
                        );
                    }
                    // Some compatible endpoints restrict /models; fall back to curated list cleanly.
                    if (!curatedModels.isEmpty() && (resp.code() == 404 || resp.code() == 405)) {
                        return new DiscoveryResult(true, new ArrayList<>(curatedModels), null, elapsed);
                    }
                    return new DiscoveryResult(
                            false,
                            new ArrayList<>(),
                            AIErrorManager.fromHttpStatus(resp.code(), type.displayName, body),
                            elapsed
                    );
                }
                List<AIModelInfo> parsed = parseModels(body);
                if (parsed.isEmpty()) {
                    parsed = new ArrayList<>(curatedModels);
                }
                cacheModels(parsed);
                return new DiscoveryResult(true, parsed, null, elapsed);
            } catch (SocketTimeoutException te) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.TIMEOUT,
                                type.displayName + " model discovery timed out.",
                                te.getMessage() != null ? te.getMessage() : "timeout",
                                0,
                                true
                        ),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                                "Unable to reach " + type.displayName + " API.",
                                ioe.getMessage() != null ? ioe.getMessage() : "io error",
                                0,
                                true
                        ),
                        System.currentTimeMillis() - start
                );
            }
        });
    }

    public void cacheModels(@NonNull List<AIModelInfo> models) {
        modelCache.clear();
        for (AIModelInfo info : models) {
            modelCache.put(info.modelId, info);
        }
    }

    @NonNull
    public List<AIModelInfo> getCuratedModels() {
        return curatedModels;
    }

    @NonNull
    @Override
    public ConnectionTestResult testConnection(@NonNull String userId, @Nullable String optionalModelId) {
        long start = System.currentTimeMillis();
        if (!isConfigured(userId)) {
            AIErrorManager.AIError err = AIErrorManager.unconfigured(type.displayName);
            return new ConnectionTestResult(false, false, 0, 0L, err.userMessage, err);
        }
        DiscoveryResult discovery = discoverModels(userId);
        if (!discovery.success) {
            return new ConnectionTestResult(
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                    0,
                    discovery.latencyMs,
                    discovery.error != null ? discovery.error.userMessage : type.displayName + " connection failed.",
                    discovery.error
            );
        }
        String targetModel = optionalModelId;
        if ((targetModel == null || targetModel.trim().isEmpty()) && !discovery.models.isEmpty()) {
            targetModel = discovery.models.get(0).modelId;
        }
        if (targetModel != null && !targetModel.trim().isEmpty()) {
            AIRequest ping = new AIRequest.Builder()
                    .userId(userId)
                    .stream(false)
                    .maxOutputTokens(16)
                    .addMessage("user", "Reply with OK.")
                    .requestType("TEST")
                    .build();
            AIResponse resp = execute(userId, targetModel.trim(), ping, null);
            if (!resp.success) {
                return new ConnectionTestResult(
                        true,
                        resp.error == null || resp.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                        discovery.models.size(),
                        System.currentTimeMillis() - start,
                        resp.error != null ? resp.error.userMessage : type.displayName + " model test failed.",
                        resp.error
                );
            }
        }
        return new ConnectionTestResult(
                true,
                true,
                discovery.models.size(),
                System.currentTimeMillis() - start,
                "Connected to " + type.displayName + " (" + discovery.models.size() + " models).",
                null
        );
    }

    @Nullable
    @Override
    public ModelCapabilities getCapabilities(@NonNull String userId, @NonNull String modelId) {
        AIModelInfo info = modelCache.get(modelId.trim());
        return info != null ? info.capabilities : defaultCapabilities(type, modelId);
    }

    @NonNull
    @Override
    public AIResponse execute(
            @NonNull String userId,
            @NonNull String modelId,
            @NonNull AIRequest request,
            @Nullable CancellationToken cancellationToken
    ) {
        long start = System.currentTimeMillis();
        return credentialManager.withCredential(userId, type, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return AIResponse.failure(
                        type,
                        modelId,
                        AIErrorManager.unconfigured(type.displayName),
                        System.currentTimeMillis() - start
                );
            }
            if (cancellationToken != null && cancellationToken.isCancelled()) {
                return AIResponse.failure(
                        type,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.CANCELLED, "Request cancelled.", "cancelled", 0, false),
                        System.currentTimeMillis() - start
                );
            }
            ModelCapabilities caps = getCapabilities(userId, modelId);
            boolean allowTools = caps == null || caps.functionCallingSupported;
            JSONObject payload = OpenRouterProvider.buildChatPayload(modelId, request, false, allowTools);
            Request httpReq = new Request.Builder()
                    .url(baseUrl() + "/chat/completions")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(httpReq).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return AIResponse.failure(
                            type,
                            modelId,
                            AIErrorManager.fromHttpStatus(resp.code(), type.displayName, body),
                            elapsed
                    );
                }
                return AIResponseParser.parseOpenAiChatResponse(type, modelId, body, elapsed);
            } catch (SocketTimeoutException te) {
                return AIResponse.failure(
                        type,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.TIMEOUT, type.displayName + " request timed out.", "timeout", 0, true),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return AIResponse.failure(
                        type,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE, "Network error reaching " + type.displayName + ".", ioe.getMessage() != null ? ioe.getMessage() : "io", 0, true),
                        System.currentTimeMillis() - start
                );
            }
        });
    }

    @Override
    public void executeStream(
            @NonNull String userId,
            @NonNull String modelId,
            @NonNull AIRequest request,
            @NonNull AIStreamListener listener,
            @Nullable CancellationToken cancellationToken
    ) {
        long start = System.currentTimeMillis();
        ModelCapabilities caps = getCapabilities(userId, modelId);
        if (caps != null && !caps.streamingSupported) {
            AIResponse unary = execute(userId, modelId, request, cancellationToken);
            if (unary.success) {
                if (!unary.text.isEmpty()) listener.onChunk(unary.text);
                listener.onComplete(unary);
            } else {
                listener.onError(unary.error != null ? unary.error : AIErrorManager.unconfigured(type.displayName));
            }
            return;
        }
        credentialManager.withCredential(userId, type, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                listener.onError(AIErrorManager.unconfigured(type.displayName));
                return null;
            }
            boolean allowTools = caps == null || caps.functionCallingSupported;
            JSONObject payload = OpenRouterProvider.buildChatPayload(modelId, request, true, allowTools);
            Request httpReq = new Request.Builder()
                    .url(baseUrl() + "/chat/completions")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Accept", "text/event-stream")
                    .build();
            StringBuilder fullText = new StringBuilder();
            try (Response resp = AIHttpClient.getStreamingClient().newCall(httpReq).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    String errBody = resp.body() != null ? resp.body().string() : "";
                    listener.onError(AIErrorManager.fromHttpStatus(resp.code(), type.displayName, errBody));
                    return null;
                }
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(resp.body().byteStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (cancellationToken != null && cancellationToken.isCancelled()) {
                            listener.onError(new AIErrorManager.AIError(
                                    AIErrorManager.ErrorCode.CANCELLED, "Stream cancelled.", "cancelled", 0, false));
                            return null;
                        }
                        if (line.startsWith("data:")) {
                            String jsonLine = line.substring(5).trim();
                            if (jsonLine.isEmpty() || "[DONE]".equals(jsonLine)) continue;
                            String delta = AIResponseParser.extractOpenAiSseDeltaText(jsonLine);
                            if (delta != null && !delta.isEmpty()) {
                                fullText.append(delta);
                                listener.onChunk(delta);
                            }
                        }
                    }
                }
                listener.onComplete(AIResponse.success(
                        type,
                        modelId,
                        fullText.toString().trim(),
                        new ArrayList<>(),
                        0,
                        0,
                        System.currentTimeMillis() - start,
                        false
                ));
            } catch (Exception e) {
                listener.onError(new AIErrorManager.AIError(
                        AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                        type.displayName + " stream interrupted.",
                        e.getMessage() != null ? e.getMessage() : "stream error",
                        0,
                        true
                ));
            }
            return null;
        });
    }

    @NonNull
    private List<AIModelInfo> parseModels(@NonNull String rawJson) {
        List<AIModelInfo> out = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray data = root.optJSONArray("data");
            if (data == null) return out;
            long now = System.currentTimeMillis();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                String lower = id.toLowerCase(Locale.US);
                if (type == AIProviderType.OPENAI && (lower.contains("embedding") || lower.contains("whisper")
                        || lower.contains("tts") || lower.contains("dall-e") || lower.contains("moderation"))) {
                    continue;
                }
                String displayName = item.optString("name", id).trim();
                if (displayName.isEmpty()) displayName = id;
                int ctx = item.optInt("context_window", item.optInt("context_length", 128000));
                ModelCapabilities caps = defaultCapabilities(type, id);
                if (ctx > 0 && ctx != caps.contextLength) {
                    caps = new ModelCapabilities.Builder()
                            .textInput(caps.textInput)
                            .textOutput(caps.textOutput)
                            .imageUnderstanding(caps.imageUnderstanding)
                            .audioCapabilities(caps.audioCapabilities)
                            .contextLength(ctx)
                            .maxOutputTokens(caps.maxOutputTokens)
                            .streamingSupported(true)
                            .functionCallingSupported(caps.functionCallingSupported)
                            .structuredOutputSupported(caps.structuredOutputSupported)
                            .pricing(caps.pricing)
                            .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                            .build();
                }
                out.add(new AIModelInfo(type, id, displayName, "", caps, now));
            }
        } catch (Exception ignored) {}
        return out;
    }

    @NonNull
    private static List<AIModelInfo> buildCuratedModels(@NonNull AIProviderType type) {
        List<String> ids;
        switch (type) {
            case OPENAI:
                ids = Arrays.asList("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini", "gpt-4.1", "o3-mini");
                break;
            case DEEPSEEK:
                ids = Arrays.asList("deepseek-chat", "deepseek-reasoner");
                break;
            case GROQ:
                ids = Arrays.asList("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "mixtral-8x7b-32768", "gemma2-9b-it");
                break;
            case MISTRAL:
                ids = Arrays.asList("mistral-small-latest", "mistral-large-latest", "codestral-latest");
                break;
            case XAI:
                ids = Arrays.asList("grok-2-latest", "grok-2-vision-1212", "grok-beta");
                break;
            case COHERE:
                ids = Arrays.asList("command-a-03-2025", "command-r-plus", "command-r");
                break;
            default:
                ids = Collections.emptyList();
                break;
        }
        long now = System.currentTimeMillis();
        List<AIModelInfo> list = new ArrayList<>();
        for (String id : ids) {
            list.add(new AIModelInfo(type, id, id, type.displayName + " built-in model", defaultCapabilities(type, id), now));
        }
        return list;
    }

    @NonNull
    private static ModelCapabilities defaultCapabilities(@NonNull AIProviderType type, @NonNull String modelId) {
        String lower = modelId.toLowerCase(Locale.US);
        boolean vision = lower.contains("4o") || lower.contains("4.1") || lower.contains("vision") || lower.contains("pixtral");
        boolean isFreeTier = (type == AIProviderType.GROQ || type == AIProviderType.COHERE);
        PricingInfo pricing = isFreeTier
                ? PricingInfo.verifiedFree("provider_free_tier", "Free developer tier (rate limited)")
                : PricingInfo.unknown("provider_billing", "Usage billed via " + type.displayName + " API key");
        int ctx = (type == AIProviderType.DEEPSEEK) ? 64000 : 128000;
        return new ModelCapabilities.Builder()
                .textInput(true)
                .textOutput(true)
                .imageUnderstanding(vision)
                .audioCapabilities(false)
                .contextLength(ctx)
                .maxOutputTokens(8192)
                .streamingSupported(true)
                .functionCallingSupported(true)
                .structuredOutputSupported(true)
                .pricing(pricing)
                .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                .build();
    }
}
