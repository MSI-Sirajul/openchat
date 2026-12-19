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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Anthropic Claude Messages API adapter ({@code POST /v1/messages}) using {@code x-api-key}
 * and {@code anthropic-version: 2023-06-01}, supporting streaming SSE and live model discovery
 * with a curated fallback catalog.
 */
public final class AnthropicClaudeProvider implements AIProvider {

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private final AICredentialManager credentialManager;
    private final Map<String, AIModelInfo> modelCache = new ConcurrentHashMap<>();
    private final List<AIModelInfo> curatedModels;
    private volatile String baseUrlOverride;

    public AnthropicClaudeProvider(@NonNull AICredentialManager credentialManager) {
        this.credentialManager = credentialManager;
        this.curatedModels = Collections.unmodifiableList(buildCuratedModels());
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
                : AIProviderType.CLAUDE.defaultBaseUrl;
    }

    @NonNull
    @Override
    public AIProviderType getType() {
        return AIProviderType.CLAUDE;
    }

    @Override
    public boolean isConfigured(@NonNull String userId) {
        return credentialManager.inspectCredential(userId, AIProviderType.CLAUDE).configured;
    }

    @NonNull
    @Override
    public DiscoveryResult discoverModels(@NonNull String userId) {
        long start = System.currentTimeMillis();
        return credentialManager.withCredential(userId, AIProviderType.CLAUDE, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        AIErrorManager.unconfigured(AIProviderType.CLAUDE.displayName),
                        System.currentTimeMillis() - start
                );
            }
            Request req = new Request.Builder()
                    .url(baseUrl() + "/models")
                    .get()
                    .addHeader("x-api-key", apiKey)
                    .addHeader("anthropic-version", ANTHROPIC_VERSION)
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(req).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    if (resp.code() == 401 || resp.code() == 403) {
                        return new DiscoveryResult(
                                false,
                                new ArrayList<>(),
                                AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.CLAUDE.displayName, body),
                                elapsed
                        );
                    }
                    return new DiscoveryResult(true, new ArrayList<>(curatedModels), null, elapsed);
                }
                List<AIModelInfo> parsed = parseModels(body);
                if (parsed.isEmpty()) parsed = new ArrayList<>(curatedModels);
                for (AIModelInfo info : parsed) {
                    modelCache.put(info.modelId, info);
                }
                return new DiscoveryResult(true, parsed, null, elapsed);
            } catch (IOException ioe) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                                "Unable to reach Anthropic Claude API.",
                                ioe.getMessage() != null ? ioe.getMessage() : "io error",
                                0,
                                true
                        ),
                        System.currentTimeMillis() - start
                );
            }
        });
    }

    @NonNull
    @Override
    public ConnectionTestResult testConnection(@NonNull String userId, @Nullable String optionalModelId) {
        long start = System.currentTimeMillis();
        if (!isConfigured(userId)) {
            AIErrorManager.AIError err = AIErrorManager.unconfigured(AIProviderType.CLAUDE.displayName);
            return new ConnectionTestResult(false, false, 0, 0L, err.userMessage, err);
        }
        String targetModel = (optionalModelId != null && !optionalModelId.trim().isEmpty())
                ? optionalModelId.trim()
                : curatedModels.get(0).modelId;
        AIRequest ping = new AIRequest.Builder()
                .userId(userId)
                .stream(false)
                .maxOutputTokens(16)
                .addMessage("user", "Reply with OK.")
                .requestType("TEST")
                .build();
        AIResponse resp = execute(userId, targetModel, ping, null);
        if (!resp.success) {
            return new ConnectionTestResult(
                    resp.error == null || resp.error.code != AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                    resp.error == null || resp.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                    curatedModels.size(),
                    System.currentTimeMillis() - start,
                    resp.error != null ? resp.error.userMessage : "Claude connection failed.",
                    resp.error
            );
        }
        return new ConnectionTestResult(
                true,
                true,
                curatedModels.size(),
                System.currentTimeMillis() - start,
                "Connected to Anthropic Claude (" + targetModel + ").",
                null
        );
    }

    @Nullable
    @Override
    public ModelCapabilities getCapabilities(@NonNull String userId, @NonNull String modelId) {
        AIModelInfo info = modelCache.get(modelId.trim());
        return info != null ? info.capabilities : defaultCapabilities();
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
        return credentialManager.withCredential(userId, AIProviderType.CLAUDE, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return AIResponse.failure(
                        AIProviderType.CLAUDE,
                        modelId,
                        AIErrorManager.unconfigured(AIProviderType.CLAUDE.displayName),
                        System.currentTimeMillis() - start
                );
            }
            JSONObject payload = buildMessagesPayload(modelId, request, false);
            Request httpReq = new Request.Builder()
                    .url(baseUrl() + "/messages")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("x-api-key", apiKey)
                    .addHeader("anthropic-version", ANTHROPIC_VERSION)
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(httpReq).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return AIResponse.failure(
                            AIProviderType.CLAUDE,
                            modelId,
                            AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.CLAUDE.displayName, body),
                            elapsed
                    );
                }
                return parseMessagesResponse(modelId, body, elapsed);
            } catch (SocketTimeoutException te) {
                return AIResponse.failure(
                        AIProviderType.CLAUDE,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.TIMEOUT, "Claude request timed out.", "timeout", 0, true),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return AIResponse.failure(
                        AIProviderType.CLAUDE,
                        modelId,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE, "Network error reaching Anthropic Claude.", ioe.getMessage() != null ? ioe.getMessage() : "io", 0, true),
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
        credentialManager.withCredential(userId, AIProviderType.CLAUDE, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                listener.onError(AIErrorManager.unconfigured(AIProviderType.CLAUDE.displayName));
                return null;
            }
            JSONObject payload = buildMessagesPayload(modelId, request, true);
            Request httpReq = new Request.Builder()
                    .url(baseUrl() + "/messages")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("x-api-key", apiKey)
                    .addHeader("anthropic-version", ANTHROPIC_VERSION)
                    .addHeader("Accept", "text/event-stream")
                    .build();
            StringBuilder fullText = new StringBuilder();
            try (Response resp = AIHttpClient.getStreamingClient().newCall(httpReq).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    String errBody = resp.body() != null ? resp.body().string() : "";
                    listener.onError(AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.CLAUDE.displayName, errBody));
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
                            if (jsonLine.isEmpty()) continue;
                            String delta = extractSseDelta(jsonLine);
                            if (delta != null && !delta.isEmpty()) {
                                fullText.append(delta);
                                listener.onChunk(delta);
                            }
                        }
                    }
                }
                listener.onComplete(AIResponse.success(
                        AIProviderType.CLAUDE,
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
                        "Anthropic Claude stream interrupted.",
                        e.getMessage() != null ? e.getMessage() : "stream error",
                        0,
                        true
                ));
            }
            return null;
        });
    }

    @NonNull
    private static JSONObject buildMessagesPayload(
            @NonNull String modelId,
            @NonNull AIRequest request,
            boolean stream
    ) {
        JSONObject root = new JSONObject();
        try {
            root.put("model", modelId);
            root.put("max_tokens", Math.max(64, request.maxOutputTokens));
            root.put("stream", stream);
            root.put("temperature", request.temperature);
            if (request.systemPrompt != null && !request.systemPrompt.trim().isEmpty()) {
                root.put("system", request.systemPrompt.trim());
            }
            JSONArray messages = new JSONArray();
            for (AIRequest.Message msg : request.messages) {
                String role = "assistant".equalsIgnoreCase(msg.role) ? "assistant" : "user";
                messages.put(new JSONObject()
                        .put("role", role)
                        .put("content", msg.content));
            }
            if (messages.length() == 0) {
                messages.put(new JSONObject().put("role", "user").put("content", "Hello"));
            }
            root.put("messages", messages);
        } catch (Exception ignored) {}
        return root;
    }

    @NonNull
    private static AIResponse parseMessagesResponse(@NonNull String modelId, @NonNull String rawJson, long elapsedMs) {
        try {
            JSONObject root = new JSONObject(rawJson);
            StringBuilder sb = new StringBuilder();
            JSONArray content = root.optJSONArray("content");
            if (content != null) {
                for (int i = 0; i < content.length(); i++) {
                    JSONObject block = content.optJSONObject(i);
                    if (block != null && "text".equals(block.optString("type"))) {
                        sb.append(block.optString("text", ""));
                    }
                }
            }
            int promptTokens = 0;
            int completionTokens = 0;
            JSONObject usage = root.optJSONObject("usage");
            if (usage != null) {
                promptTokens = usage.optInt("input_tokens", 0);
                completionTokens = usage.optInt("output_tokens", 0);
            }
            return AIResponse.success(
                    AIProviderType.CLAUDE,
                    modelId,
                    sb.toString().trim(),
                    new ArrayList<>(),
                    promptTokens,
                    completionTokens,
                    elapsedMs,
                    false
            );
        } catch (Exception e) {
            return AIResponse.failure(
                    AIProviderType.CLAUDE,
                    modelId,
                    new AIErrorManager.AIError(AIErrorManager.ErrorCode.PARSE_ERROR, "Failed parsing Claude response.", e.getMessage() != null ? e.getMessage() : "parse error", 200, false),
                    elapsedMs
            );
        }
    }

    @Nullable
    private static String extractSseDelta(@NonNull String jsonLine) {
        try {
            JSONObject obj = new JSONObject(jsonLine);
            if ("content_block_delta".equals(obj.optString("type"))) {
                JSONObject delta = obj.optJSONObject("delta");
                if (delta != null && "text_delta".equals(delta.optString("type"))) {
                    return delta.optString("text", null);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    @NonNull
    private static List<AIModelInfo> parseModels(@NonNull String rawJson) {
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
                String name = item.optString("display_name", id).trim();
                out.add(new AIModelInfo(AIProviderType.CLAUDE, id, name.isEmpty() ? id : name, "", defaultCapabilities(), now));
            }
        } catch (Exception ignored) {}
        return out;
    }

    @NonNull
    private static List<AIModelInfo> buildCuratedModels() {
        List<String> ids = Arrays.asList(
                "claude-3-7-sonnet-latest",
                "claude-3-5-sonnet-latest",
                "claude-3-5-haiku-latest",
                "claude-3-opus-latest"
        );
        long now = System.currentTimeMillis();
        List<AIModelInfo> out = new ArrayList<>();
        for (String id : ids) {
            out.add(new AIModelInfo(AIProviderType.CLAUDE, id, id, "Anthropic Claude built-in model", defaultCapabilities(), now));
        }
        return out;
    }

    @NonNull
    private static ModelCapabilities defaultCapabilities() {
        return new ModelCapabilities.Builder()
                .textInput(true)
                .textOutput(true)
                .imageUnderstanding(true)
                .audioCapabilities(false)
                .contextLength(200000)
                .maxOutputTokens(8192)
                .streamingSupported(true)
                .functionCallingSupported(false)
                .structuredOutputSupported(false)
                .pricing(PricingInfo.unknown("anthropic_billing", "Usage billed via Anthropic API key"))
                .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                .build();
    }
}
