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
import com.msi.openchat.core.ai.tools.AIToolDefinition;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
 * Default OpenRouter adapter implementing {@code GET /api/v1/models},
 * {@code POST /api/v1/chat/completions}, strict verified-free model filtering,
 * Automatic Free Model vs. Manually Selected Free Model modes, SSE streaming,
 * capability-checked tool calling, and fallback handling.
 */
public final class OpenRouterProvider implements AIProvider {

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private final AICredentialManager credentialManager;
    private final Map<String, AIModelInfo> modelCache = new ConcurrentHashMap<>();
    private final List<AIModelInfo> orderedModels = Collections.synchronizedList(new ArrayList<>());
    private volatile String baseUrlOverride;

    public OpenRouterProvider(@NonNull AICredentialManager credentialManager) {
        this.credentialManager = credentialManager;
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
                : AIProviderType.OPENROUTER.defaultBaseUrl;
    }

    @NonNull
    @Override
    public AIProviderType getType() {
        return AIProviderType.OPENROUTER;
    }

    @Override
    public boolean isConfigured(@NonNull String userId) {
        return credentialManager.inspectCredential(userId, AIProviderType.OPENROUTER).configured;
    }

    @NonNull
    @Override
    public DiscoveryResult discoverModels(@NonNull String userId) {
        long start = System.currentTimeMillis();
        return credentialManager.withCredential(userId, AIProviderType.OPENROUTER, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        AIErrorManager.unconfigured(AIProviderType.OPENROUTER.displayName),
                        System.currentTimeMillis() - start
                );
            }
            Request req = new Request.Builder()
                    .url(baseUrl() + "/models")
                    .get()
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("X-Title", "OpenChat")
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(req).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return new DiscoveryResult(
                            false,
                            new ArrayList<>(),
                            AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.OPENROUTER.displayName, body),
                            elapsed
                    );
                }
                List<AIModelInfo> parsed = parseOpenRouterModels(body);
                cacheModels(parsed);
                return new DiscoveryResult(true, parsed, null, elapsed);
            } catch (SocketTimeoutException te) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.TIMEOUT,
                                "OpenRouter model discovery timed out.",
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
                                "Unable to reach OpenRouter API.",
                                ioe.getMessage() != null ? ioe.getMessage() : "io error",
                                0,
                                true
                        ),
                        System.currentTimeMillis() - start
                );
            }
        });
    }

    @VisibleForTesting
    public void cacheModels(@NonNull List<AIModelInfo> models) {
        modelCache.clear();
        orderedModels.clear();
        for (AIModelInfo info : models) {
            modelCache.put(info.modelId, info);
            orderedModels.add(info);
        }
    }

    /**
     * Strictly returns only models whose pricing metadata verified both prompt and completion
     * pricing as 0 without missing/unparseable sentinels or hidden request charges.
     */
    @NonNull
    public List<AIModelInfo> getVerifiedFreeModels() {
        List<AIModelInfo> free = new ArrayList<>();
        synchronized (orderedModels) {
            for (AIModelInfo info : orderedModels) {
                if (info.isVerifiedFree()
                        && info.capabilities.availabilityStatus == ModelAvailabilityStatus.AVAILABLE) {
                    free.add(info);
                }
            }
        }
        return free;
    }

    /**
     * Selects the best verified-free model honoring Automatic Free vs Manual Free mode and required capabilities.
     */
    @Nullable
    public AIModelInfo resolveFreeModel(
            boolean autoSelectFree,
            @Nullable String manualModelId,
            boolean requireTools,
            boolean requireVision
    ) {
        List<AIModelInfo> free = getVerifiedFreeModels();
        if (free.isEmpty()) return null;
        if (!autoSelectFree && manualModelId != null && !manualModelId.trim().isEmpty()) {
            for (AIModelInfo info : free) {
                if (info.modelId.equals(manualModelId.trim())) {
                    return info;
                }
            }
        }
        AIModelInfo best = null;
        int bestScore = Integer.MIN_VALUE;
        for (AIModelInfo info : free) {
            int score = 0;
            if (requireTools && info.capabilities.functionCallingSupported) score += 40;
            if (requireVision && info.capabilities.imageUnderstanding) score += 30;
            if (info.capabilities.streamingSupported) score += 10;
            score += Math.min(20, info.capabilities.contextLength / 8192);
            if (score > bestScore) {
                bestScore = score;
                best = info;
            }
        }
        return best;
    }

    @NonNull
    @Override
    public ConnectionTestResult testConnection(@NonNull String userId, @Nullable String optionalModelId) {
        long start = System.currentTimeMillis();
        if (!isConfigured(userId)) {
            AIErrorManager.AIError err = AIErrorManager.unconfigured(AIProviderType.OPENROUTER.displayName);
            return new ConnectionTestResult(false, false, 0, 0L, err.userMessage, err);
        }
        DiscoveryResult discovery = discoverModels(userId);
        if (!discovery.success) {
            return new ConnectionTestResult(
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                    0,
                    discovery.latencyMs,
                    discovery.error != null ? discovery.error.userMessage : "OpenRouter connection failed.",
                    discovery.error
            );
        }
        String targetModel = optionalModelId;
        if (targetModel == null || targetModel.trim().isEmpty()) {
            AIModelInfo auto = resolveFreeModel(true, null, false, false);
            if (auto != null) targetModel = auto.modelId;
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
                        resp.error != null ? resp.error.userMessage : "OpenRouter model test failed.",
                        resp.error
                );
            }
        }
        int freeCount = getVerifiedFreeModels().size();
        return new ConnectionTestResult(
                true,
                true,
                discovery.models.size(),
                System.currentTimeMillis() - start,
                "Connected to OpenRouter (" + discovery.models.size() + " models, " + freeCount + " verified free).",
                null
        );
    }

    @Nullable
    @Override
    public ModelCapabilities getCapabilities(@NonNull String userId, @NonNull String modelId) {
        AIModelInfo info = modelCache.get(modelId.trim());
        return info != null ? info.capabilities : null;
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
        return credentialManager.withCredential(userId, AIProviderType.OPENROUTER, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return AIResponse.failure(
                        AIProviderType.OPENROUTER,
                        modelId,
                        AIErrorManager.unconfigured(AIProviderType.OPENROUTER.displayName),
                        System.currentTimeMillis() - start
                );
            }
            if (cancellationToken != null && cancellationToken.isCancelled()) {
                return AIResponse.failure(
                        AIProviderType.OPENROUTER,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.CANCELLED, "Request cancelled.", "cancelled", 0, false),
                        System.currentTimeMillis() - start
                );
            }
            ModelCapabilities caps = getCapabilities(userId, modelId);
            boolean allowTools = caps == null || caps.functionCallingSupported;
            JSONObject payload = buildChatPayload(modelId, request, false, allowTools);
            Request httpReq = new Request.Builder()
                    .url(baseUrl() + "/chat/completions")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("X-Title", "OpenChat")
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(httpReq).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return AIResponse.failure(
                            AIProviderType.OPENROUTER,
                            modelId,
                            AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.OPENROUTER.displayName, body),
                            elapsed
                    );
                }
                return AIResponseParser.parseOpenAiChatResponse(AIProviderType.OPENROUTER, modelId, body, elapsed);
            } catch (SocketTimeoutException te) {
                return AIResponse.failure(
                        AIProviderType.OPENROUTER,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.TIMEOUT, "OpenRouter request timed out.", "timeout", 0, true),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return AIResponse.failure(
                        AIProviderType.OPENROUTER,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE, "Network error reaching OpenRouter.", ioe.getMessage() != null ? ioe.getMessage() : "io", 0, true),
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
                listener.onError(unary.error != null ? unary.error : AIErrorManager.unconfigured("OpenRouter"));
            }
            return;
        }
        credentialManager.withCredential(userId, AIProviderType.OPENROUTER, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                listener.onError(AIErrorManager.unconfigured(AIProviderType.OPENROUTER.displayName));
                return null;
            }
            boolean allowTools = caps == null || caps.functionCallingSupported;
            JSONObject payload = buildChatPayload(modelId, request, true, allowTools);
            Request httpReq = new Request.Builder()
                    .url(baseUrl() + "/chat/completions")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("X-Title", "OpenChat")
                    .addHeader("Accept", "text/event-stream")
                    .build();
            StringBuilder fullText = new StringBuilder();
            try (Response resp = AIHttpClient.getClient().newCall(httpReq).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    String errBody = resp.body() != null ? resp.body().string() : "";
                    listener.onError(AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.OPENROUTER.displayName, errBody));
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
                        AIProviderType.OPENROUTER,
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
                        "OpenRouter stream interrupted.",
                        e.getMessage() != null ? e.getMessage() : "stream error",
                        0,
                        true
                ));
            }
            return null;
        });
    }

    @NonNull
    public static List<AIModelInfo> parseOpenRouterModels(@NonNull String rawJson) {
        List<AIModelInfo> list = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray data = root.optJSONArray("data");
            if (data == null) return list;
            long now = System.currentTimeMillis();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                String name = item.optString("name", id);
                String description = item.optString("description", "");
                int contextLength = item.optInt("context_length", 32768);

                JSONObject topProvider = item.optJSONObject("top_provider");
                int maxOutput = topProvider != null
                        ? topProvider.optInt("max_completion_tokens", 4096)
                        : 4096;
                if (maxOutput <= 0) maxOutput = 4096;

                boolean vision = false;
                boolean audio = false;
                JSONObject arch = item.optJSONObject("architecture");
                if (arch != null) {
                    JSONArray inputs = arch.optJSONArray("input_modalities");
                    if (inputs != null) {
                        for (int j = 0; j < inputs.length(); j++) {
                            String mod = inputs.optString(j, "").toLowerCase(Locale.US);
                            if ("image".equals(mod)) vision = true;
                            if ("audio".equals(mod)) audio = true;
                        }
                    }
                }

                boolean tools = false;
                boolean structured = false;
                JSONArray supportedParams = item.optJSONArray("supported_parameters");
                if (supportedParams != null) {
                    for (int j = 0; j < supportedParams.length(); j++) {
                        String p = supportedParams.optString(j, "").toLowerCase(Locale.US);
                        if ("tools".equals(p)) tools = true;
                        if ("structured_outputs".equals(p) || "response_format".equals(p)) structured = true;
                    }
                }

                PricingInfo pricing = PricingInfo.fromOpenRouterPricing(
                        item.optJSONObject("pricing"),
                        id,
                        description
                );
                ModelCapabilities caps = new ModelCapabilities.Builder()
                        .textInput(true)
                        .textOutput(true)
                        .imageUnderstanding(vision)
                        .audioCapabilities(audio)
                        .contextLength(contextLength)
                        .maxOutputTokens(maxOutput)
                        .streamingSupported(true)
                        .functionCallingSupported(tools)
                        .structuredOutputSupported(structured)
                        .pricing(pricing)
                        .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                        .build();
                list.add(new AIModelInfo(AIProviderType.OPENROUTER, id, name, description, caps, now));
            }
        } catch (Exception ignored) {}
        return list;
    }

    @NonNull
    public static JSONObject buildChatPayload(
            @NonNull String modelId,
            @NonNull AIRequest request,
            boolean stream,
            boolean allowTools
    ) {
        JSONObject root = new JSONObject();
        try {
            root.put("model", modelId);
            root.put("stream", stream);
            root.put("max_tokens", request.maxOutputTokens);
            root.put("temperature", request.temperature);

            JSONArray messages = new JSONArray();
            if (request.systemPrompt != null && !request.systemPrompt.trim().isEmpty()) {
                messages.put(new JSONObject()
                        .put("role", "system")
                        .put("content", request.systemPrompt.trim()));
            }
            for (AIRequest.Message msg : request.messages) {
                messages.put(new JSONObject()
                        .put("role", msg.role)
                        .put("content", msg.content));
            }
            root.put("messages", messages);

            if (request.requireJsonOutput) {
                root.put("response_format", new JSONObject().put("type", "json_object"));
            }
            if (allowTools && !request.tools.isEmpty()) {
                JSONArray toolsArr = new JSONArray();
                for (AIToolDefinition def : request.tools) {
                    toolsArr.put(def.toOpenAiToolJson());
                }
                root.put("tools", toolsArr);
            }
        } catch (Exception ignored) {}
        return root;
    }
}
