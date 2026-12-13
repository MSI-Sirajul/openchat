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
import com.msi.openchat.core.ai.storage.AIProviderConfigEntity;
import com.msi.openchat.core.ai.storage.AIProviderDao;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Custom OpenAI-compatible provider adapter with strict HTTPS endpoint normalization/validation,
 * encrypted local API key storage via Android Keystore, extensible metadata/pricing inspection
 * (unknown pricing never treated as verified free), and pre-activation model verification.
 */
public final class CustomOpenAICompatibleProvider implements AIProvider {

    public static final class SaveValidationResult {
        public final boolean valid;
        public final boolean endpointReachable;
        public final boolean authenticated;
        @NonNull public final String normalizedEndpointUrl;
        @NonNull public final String message;
        @NonNull public final List<AIModelInfo> discoveredModels;

        public SaveValidationResult(
                boolean valid,
                boolean endpointReachable,
                boolean authenticated,
                @NonNull String normalizedEndpointUrl,
                @NonNull String message,
                @NonNull List<AIModelInfo> discoveredModels
        ) {
            this.valid = valid;
            this.endpointReachable = endpointReachable;
            this.authenticated = authenticated;
            this.normalizedEndpointUrl = normalizedEndpointUrl;
            this.message = message;
            this.discoveredModels = discoveredModels;
        }
    }

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private final AICredentialManager credentialManager;
    private final AIProviderDao providerDao;
    private final Map<String, AIModelInfo> modelCache = new ConcurrentHashMap<>();
    private volatile boolean allowLoopbackForTest = false;

    public CustomOpenAICompatibleProvider(
            @NonNull AICredentialManager credentialManager,
            @NonNull AIProviderDao providerDao
    ) {
        this.credentialManager = credentialManager;
        this.providerDao = providerDao;
    }

    @VisibleForTesting
    public void setAllowLoopbackForTests(boolean allow) {
        this.allowLoopbackForTest = allow;
    }

    @NonNull
    @Override
    public AIProviderType getType() {
        return AIProviderType.CUSTOM_OPENAI;
    }

    @Nullable
    public AIProviderConfigEntity getConfig(@NonNull String userId) {
        return providerDao.getProviderConfig(configId(userId));
    }

    @Override
    public boolean isConfigured(@NonNull String userId) {
        AIProviderConfigEntity cfg = getConfig(userId);
        if (cfg == null || cfg.endpointUrl.trim().isEmpty()) return false;
        return credentialManager.hasEncryptedUserKey(userId, AIProviderType.CUSTOM_OPENAI);
    }

    /**
     * Full save &amp; verify workflow required when configuring a custom OpenAI-compatible provider:
     * validates HTTPS endpoint, encrypts API key in Android Keystore, stores endpoint metadata in Room,
     * tests reachability + auth, and discovers available models with strict pricing/capability parsing.
     */
    @NonNull
    public SaveValidationResult saveAndVerifyConfiguration(
            @NonNull String userId,
            @NonNull String displayName,
            @NonNull String rawEndpointUrl,
            @Nullable String rawApiKey,
            @Nullable String chatPath,
            @Nullable String modelsPath,
            @Nullable String customHeadersJson
    ) {
        AIHttpClient.EndpointValidationResult ep =
                AIHttpClient.validateEndpoint(rawEndpointUrl, allowLoopbackForTest);
        if (!ep.valid) {
            return new SaveValidationResult(
                    false, false, false, "", ep.message, Collections.emptyList()
            );
        }

        if (rawApiKey != null && !rawApiKey.trim().isEmpty()) {
            boolean saved = credentialManager.saveUserApiKey(
                    userId, AIProviderType.CUSTOM_OPENAI, rawApiKey.trim()
            );
            if (!saved) {
                return new SaveValidationResult(
                        false,
                        false,
                        false,
                        ep.normalizedBaseUrl,
                        "Failed encrypting API key with Android Keystore.",
                        Collections.emptyList()
                );
            }
        } else if (!credentialManager.hasEncryptedUserKey(userId, AIProviderType.CUSTOM_OPENAI)) {
            return new SaveValidationResult(
                    false,
                    false,
                    false,
                    ep.normalizedBaseUrl,
                    "API key is required.",
                    Collections.emptyList()
            );
        }

        AIProviderConfigEntity entity = getConfig(userId);
        if (entity == null) {
            entity = new AIProviderConfigEntity();
            entity.id = configId(userId);
            entity.userId = userId;
            entity.providerType = AIProviderType.CUSTOM_OPENAI.storageKey;
        }
        entity.displayName = displayName.trim().isEmpty()
                ? AIProviderType.CUSTOM_OPENAI.displayName
                : displayName.trim();
        entity.endpointUrl = ep.normalizedBaseUrl;
        entity.chatPath = AIHttpClient.normalizeRelativePath(chatPath, "/chat/completions");
        entity.modelsPath = AIHttpClient.normalizeRelativePath(modelsPath, "/models");
        entity.customHeadersJson = customHeadersJson;
        entity.enabled = true;
        entity.updatedAtMs = System.currentTimeMillis();
        providerDao.upsertProviderConfig(entity);

        DiscoveryResult discovery = discoverModels(userId);
        entity.lastTestedAtMs = System.currentTimeMillis();
        if (discovery.success) {
            entity.isVerifiedEndpoint = true;
            entity.lastStatus = "CONNECTED";
            providerDao.upsertProviderConfig(entity);
            return new SaveValidationResult(
                    true,
                    true,
                    true,
                    ep.normalizedBaseUrl,
                    "Verified HTTPS endpoint (" + discovery.models.size() + " models discovered).",
                    discovery.models
            );
        }

        boolean reachable = discovery.error == null
                || (discovery.error.code != AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE
                && discovery.error.code != AIErrorManager.ErrorCode.TIMEOUT);
        boolean authOk = discovery.error == null
                || discovery.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS;
        entity.isVerifiedEndpoint = false;
        entity.lastStatus = discovery.error != null ? discovery.error.code.name() : "ERROR";
        providerDao.upsertProviderConfig(entity);

        return new SaveValidationResult(
                false,
                reachable,
                authOk,
                ep.normalizedBaseUrl,
                discovery.error != null ? discovery.error.userMessage : "Failed verifying endpoint.",
                Collections.emptyList()
        );
    }

    @NonNull
    @Override
    public DiscoveryResult discoverModels(@NonNull String userId) {
        long start = System.currentTimeMillis();
        AIProviderConfigEntity cfg = getConfig(userId);
        if (cfg == null || cfg.endpointUrl.trim().isEmpty()) {
            return new DiscoveryResult(
                    false,
                    new ArrayList<>(),
                    AIErrorManager.unconfigured(AIProviderType.CUSTOM_OPENAI.displayName),
                    0L
            );
        }
        AIHttpClient.EndpointValidationResult ep =
                AIHttpClient.validateEndpoint(cfg.endpointUrl, allowLoopbackForTest);
        if (!ep.valid) {
            return new DiscoveryResult(
                    false,
                    new ArrayList<>(),
                    new AIErrorManager.AIError(
                            AIErrorManager.ErrorCode.ENDPOINT_INVALID,
                            ep.message,
                            ep.message,
                            0,
                            false
                    ),
                    0L
            );
        }

        return credentialManager.withCredential(userId, AIProviderType.CUSTOM_OPENAI, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        AIErrorManager.unconfigured(AIProviderType.CUSTOM_OPENAI.displayName),
                        System.currentTimeMillis() - start
                );
            }
            Request.Builder rb = new Request.Builder()
                    .url(ep.normalizedBaseUrl + AIHttpClient.normalizeRelativePath(cfg.modelsPath, "/models"))
                    .get()
                    .addHeader("Authorization", "Bearer " + apiKey);
            applyCustomHeaders(rb, cfg.customHeadersJson);
            try (Response resp = AIHttpClient.getClient().newCall(rb.build()).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return new DiscoveryResult(
                            false,
                            new ArrayList<>(),
                            AIErrorManager.fromHttpStatus(resp.code(), cfg.displayName, body),
                            elapsed
                    );
                }
                List<AIModelInfo> parsed = parseCustomModels(body);
                modelCache.clear();
                for (AIModelInfo info : parsed) {
                    modelCache.put(info.modelId, info);
                }
                return new DiscoveryResult(true, parsed, null, elapsed);
            } catch (SocketTimeoutException te) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.TIMEOUT, "Custom endpoint timed out.", "timeout", 0, true),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE, "Unable to reach custom AI endpoint.", ioe.getMessage() != null ? ioe.getMessage() : "io", 0, true),
                        System.currentTimeMillis() - start
                );
            }
        });
    }

    @NonNull
    @Override
    public ConnectionTestResult testConnection(@NonNull String userId, @Nullable String optionalModelId) {
        long start = System.currentTimeMillis();
        DiscoveryResult discovery = discoverModels(userId);
        if (!discovery.success) {
            return new ConnectionTestResult(
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                    0,
                    discovery.latencyMs,
                    discovery.error != null ? discovery.error.userMessage : "Custom endpoint test failed.",
                    discovery.error
            );
        }
        if (optionalModelId != null && !optionalModelId.trim().isEmpty()) {
            AIRequest ping = new AIRequest.Builder()
                    .userId(userId)
                    .stream(false)
                    .maxOutputTokens(16)
                    .addMessage("user", "Reply with OK.")
                    .requestType("TEST")
                    .build();
            AIResponse resp = execute(userId, optionalModelId.trim(), ping, null);
            if (!resp.success) {
                return new ConnectionTestResult(
                        true,
                        resp.error == null || resp.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                        discovery.models.size(),
                        System.currentTimeMillis() - start,
                        resp.error != null ? resp.error.userMessage : "Selected model test failed.",
                        resp.error
                );
            }
        }
        return new ConnectionTestResult(
                true,
                true,
                discovery.models.size(),
                System.currentTimeMillis() - start,
                "Verified custom endpoint (" + discovery.models.size() + " models discovered).",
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
        AIProviderConfigEntity cfg = getConfig(userId);
        if (cfg == null || cfg.endpointUrl.trim().isEmpty()) {
            return AIResponse.failure(
                    AIProviderType.CUSTOM_OPENAI,
                    modelId,
                    AIErrorManager.unconfigured(AIProviderType.CUSTOM_OPENAI.displayName),
                    0L
            );
        }
        AIHttpClient.EndpointValidationResult ep =
                AIHttpClient.validateEndpoint(cfg.endpointUrl, allowLoopbackForTest);
        if (!ep.valid) {
            return AIResponse.failure(
                    AIProviderType.CUSTOM_OPENAI,
                    modelId,
                    new AIErrorManager.AIError(AIErrorManager.ErrorCode.ENDPOINT_INVALID, ep.message, ep.message, 0, false),
                    0L
            );
        }
        return credentialManager.withCredential(userId, AIProviderType.CUSTOM_OPENAI, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return AIResponse.failure(
                        AIProviderType.CUSTOM_OPENAI,
                        modelId,
                        AIErrorManager.unconfigured(cfg.displayName),
                        System.currentTimeMillis() - start
                );
            }
            if (cancellationToken != null && cancellationToken.isCancelled()) {
                return AIResponse.failure(
                        AIProviderType.CUSTOM_OPENAI,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.CANCELLED, "Request cancelled.", "cancelled", 0, false),
                        System.currentTimeMillis() - start
                );
            }
            ModelCapabilities caps = getCapabilities(userId, modelId);
            boolean allowTools = caps != null && caps.functionCallingSupported;
            JSONObject payload = OpenRouterProvider.buildChatPayload(modelId, request, false, allowTools);
            Request.Builder rb = new Request.Builder()
                    .url(ep.normalizedBaseUrl + AIHttpClient.normalizeRelativePath(cfg.chatPath, "/chat/completions"))
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("Authorization", "Bearer " + apiKey);
            applyCustomHeaders(rb, cfg.customHeadersJson);
            try (Response resp = AIHttpClient.getClient().newCall(rb.build()).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return AIResponse.failure(
                            AIProviderType.CUSTOM_OPENAI,
                            modelId,
                            AIErrorManager.fromHttpStatus(resp.code(), cfg.displayName, body),
                            elapsed
                    );
                }
                return AIResponseParser.parseOpenAiChatResponse(AIProviderType.CUSTOM_OPENAI, modelId, body, elapsed);
            } catch (SocketTimeoutException te) {
                return AIResponse.failure(
                        AIProviderType.CUSTOM_OPENAI,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.TIMEOUT, "Custom provider request timed out.", "timeout", 0, true),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return AIResponse.failure(
                        AIProviderType.CUSTOM_OPENAI,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE, "Network error reaching custom endpoint.", ioe.getMessage() != null ? ioe.getMessage() : "io", 0, true),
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
        AIProviderConfigEntity cfg = getConfig(userId);
        if (cfg == null) {
            listener.onError(AIErrorManager.unconfigured(AIProviderType.CUSTOM_OPENAI.displayName));
            return;
        }
        AIHttpClient.EndpointValidationResult ep =
                AIHttpClient.validateEndpoint(cfg.endpointUrl, allowLoopbackForTest);
        if (!ep.valid) {
            listener.onError(new AIErrorManager.AIError(AIErrorManager.ErrorCode.ENDPOINT_INVALID, ep.message, ep.message, 0, false));
            return;
        }
        ModelCapabilities caps = getCapabilities(userId, modelId);
        if (caps != null && !caps.streamingSupported) {
            AIResponse unary = execute(userId, modelId, request, cancellationToken);
            if (unary.success) {
                if (!unary.text.isEmpty()) listener.onChunk(unary.text);
                listener.onComplete(unary);
            } else {
                listener.onError(unary.error != null ? unary.error : AIErrorManager.unconfigured(cfg.displayName));
            }
            return;
        }

        credentialManager.withCredential(userId, AIProviderType.CUSTOM_OPENAI, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                listener.onError(AIErrorManager.unconfigured(cfg.displayName));
                return null;
            }
            boolean allowTools = caps != null && caps.functionCallingSupported;
            JSONObject payload = OpenRouterProvider.buildChatPayload(modelId, request, true, allowTools);
            Request.Builder rb = new Request.Builder()
                    .url(ep.normalizedBaseUrl + AIHttpClient.normalizeRelativePath(cfg.chatPath, "/chat/completions"))
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Accept", "text/event-stream");
            applyCustomHeaders(rb, cfg.customHeadersJson);
            StringBuilder fullText = new StringBuilder();
            try (Response resp = AIHttpClient.getStreamingClient().newCall(rb.build()).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    String errBody = resp.body() != null ? resp.body().string() : "";
                    listener.onError(AIErrorManager.fromHttpStatus(resp.code(), cfg.displayName, errBody));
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
                        AIProviderType.CUSTOM_OPENAI,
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
                        "Custom provider stream interrupted.",
                        e.getMessage() != null ? e.getMessage() : "stream error",
                        0,
                        true
                ));
            }
            return null;
        });
    }

    /**
     * Parses OpenAI-compatible {@code /models} responses with strict pricing inspection:
     * any model lacking explicit zero prompt+completion pricing is marked {@code UNKNOWN_PRICING}
     * and NEVER treated as verified free.
     */
    @NonNull
    public static List<AIModelInfo> parseCustomModels(@NonNull String rawJson) {
        List<AIModelInfo> list = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray data = root.optJSONArray("data");
            if (data == null) data = root.optJSONArray("models");
            if (data == null) return list;
            long now = System.currentTimeMillis();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                String name = item.optString("name", id);
                String description = item.optString("description", "");
                int ctx = item.optInt("context_length", item.optInt("max_context_length", 16384));
                int maxOut = item.optInt("max_output_tokens", 2048);

                JSONObject capsObj = item.optJSONObject("capabilities");
                JSONArray supportedParams = item.optJSONArray("supported_parameters");
                boolean hasToolsParam = arrayContainsIgnoreCase(supportedParams, "tools")
                        || arrayContainsIgnoreCase(supportedParams, "tool_choice");
                boolean hasJsonParam = arrayContainsIgnoreCase(supportedParams, "response_format")
                        || arrayContainsIgnoreCase(supportedParams, "structured_outputs");
                boolean vision = capsObj != null && capsObj.optBoolean("vision", false);
                boolean audio = capsObj != null && capsObj.optBoolean("audio", false);
                boolean tools = capsObj != null
                        ? (capsObj.optBoolean("function_calling", false) || capsObj.optBoolean("tools", false) || hasToolsParam)
                        : hasToolsParam;
                boolean streaming = capsObj == null || capsObj.optBoolean("streaming", true);
                boolean structured = (capsObj != null && capsObj.optBoolean("structured_output", false)) || hasJsonParam;

                PricingInfo pricing = parseCustomPricing(item.optJSONObject("pricing"));
                ModelCapabilities caps = new ModelCapabilities.Builder()
                        .textInput(true)
                        .textOutput(true)
                        .imageUnderstanding(vision)
                        .audioCapabilities(audio)
                        .contextLength(ctx)
                        .maxOutputTokens(maxOut)
                        .streamingSupported(streaming)
                        .functionCallingSupported(tools)
                        .structuredOutputSupported(structured)
                        .pricing(pricing)
                        .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                        .build();
                list.add(new AIModelInfo(AIProviderType.CUSTOM_OPENAI, id, name, description, caps, now));
            }
        } catch (Exception ignored) {}
        return list;
    }

    @NonNull
    private static PricingInfo parseCustomPricing(@Nullable JSONObject pricingObj) {
        if (pricingObj == null) {
            return PricingInfo.unknown("custom_missing_pricing", "Endpoint did not supply pricing metadata");
        }
        if (pricingObj.has("is_free") && !pricingObj.optBoolean("is_free", false)) {
            return PricingInfo.unknown("custom_pricing", "Endpoint reports non-free or metered usage");
        }
        String pRaw = pricingObj.optString("prompt", "").trim();
        String cRaw = pricingObj.optString("completion", "").trim();
        if (pRaw.isEmpty() || cRaw.isEmpty()) {
            return PricingInfo.unknown("custom_incomplete_pricing", "Prompt or completion price omitted");
        }
        try {
            BigDecimal p = new BigDecimal(pRaw);
            BigDecimal c = new BigDecimal(cRaw);
            if (p.compareTo(BigDecimal.ZERO) == 0 && c.compareTo(BigDecimal.ZERO) == 0) {
                return PricingInfo.verifiedFree("custom_endpoint_pricing", "Zero token pricing reported by endpoint");
            }
            if (p.compareTo(BigDecimal.ZERO) < 0 || c.compareTo(BigDecimal.ZERO) < 0) {
                return PricingInfo.unknown("custom_negative_pricing", "Invalid negative pricing metadata");
            }
            return PricingInfo.paid(
                    p.multiply(BigDecimal.valueOf(1_000_000L)).doubleValue(),
                    c.multiply(BigDecimal.valueOf(1_000_000L)).doubleValue(),
                    "custom_endpoint_pricing",
                    null
            );
        } catch (NumberFormatException e) {
            return PricingInfo.unknown("custom_unparseable_pricing", "Unparseable pricing metadata");
        }
    }

    private static void applyCustomHeaders(@NonNull Request.Builder builder, @Nullable String headersJson) {
        if (headersJson == null || headersJson.trim().isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(headersJson);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = obj.optString(k, "").trim();
                if (!k.trim().isEmpty()
                        && !v.isEmpty()
                        && !"authorization".equalsIgnoreCase(k.trim())
                        && !"host".equalsIgnoreCase(k.trim())) {
                    builder.addHeader(k.trim(), v);
                }
            }
        } catch (Exception ignored) {}
    }

    private static boolean arrayContainsIgnoreCase(@Nullable JSONArray arr, @NonNull String target) {
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            if (target.equalsIgnoreCase(arr.optString(i, ""))) return true;
        }
        return false;
    }

    @NonNull
    public static String configId(@NonNull String userId) {
        String clean = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return (clean.isEmpty() ? "guest" : clean) + ":" + AIProviderType.CUSTOM_OPENAI.storageKey;
    }
}
