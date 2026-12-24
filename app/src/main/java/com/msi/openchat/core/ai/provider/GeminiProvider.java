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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Default Google Gemini provider adapter using Gemini REST APIs, dynamic model discovery,
 * capability detection, SSE streaming, function calling, and credential retrieval via
 * OpenChat's C++ JNI / encrypted Credential Manager.
 */
public final class GeminiProvider implements AIProvider {

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    private final AICredentialManager credentialManager;
    private final Map<String, AIModelInfo> modelCache = new ConcurrentHashMap<>();
    private volatile String baseUrlOverride;

    public GeminiProvider(@NonNull AICredentialManager credentialManager) {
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
                : AIProviderType.GEMINI.defaultBaseUrl;
    }

    @NonNull
    @Override
    public AIProviderType getType() {
        return AIProviderType.GEMINI;
    }

    @Override
    public boolean isConfigured(@NonNull String userId) {
        return credentialManager.inspectCredential(userId, AIProviderType.GEMINI).configured;
    }

    @NonNull
    @Override
    public DiscoveryResult discoverModels(@NonNull String userId) {
        long start = System.currentTimeMillis();
        return credentialManager.withCredential(userId, AIProviderType.GEMINI, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        AIErrorManager.unconfigured(AIProviderType.GEMINI.displayName),
                        System.currentTimeMillis() - start
                );
            }
            Request req = new Request.Builder()
                    .url(baseUrl() + "/v1beta/models?pageSize=100")
                    .get()
                    .addHeader("x-goog-api-key", apiKey)
                    .build();
            try (Response resp = AIHttpClient.getClient().newCall(req).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return new DiscoveryResult(
                            false,
                            new ArrayList<>(),
                            AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.GEMINI.displayName, body),
                            elapsed
                    );
                }
                List<AIModelInfo> parsed = parseGeminiModels(body);
                modelCache.clear();
                for (AIModelInfo info : parsed) {
                    modelCache.put(info.modelId, info);
                }
                return new DiscoveryResult(true, parsed, null, elapsed);
            } catch (SocketTimeoutException te) {
                return new DiscoveryResult(
                        false,
                        new ArrayList<>(),
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.TIMEOUT,
                                "Timed out discovering Google Gemini models.",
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
                                "Unable to reach Google Gemini API.",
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
            AIErrorManager.AIError err = AIErrorManager.unconfigured(AIProviderType.GEMINI.displayName);
            return new ConnectionTestResult(false, false, 0, 0L, err.userMessage, err);
        }
        DiscoveryResult discovery = discoverModels(userId);
        if (!discovery.success) {
            return new ConnectionTestResult(
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE,
                    discovery.error == null || discovery.error.code != AIErrorManager.ErrorCode.INVALID_CREDENTIALS,
                    0,
                    discovery.latencyMs,
                    discovery.error != null ? discovery.error.userMessage : "Gemini connection failed.",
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
                        resp.error != null ? resp.error.userMessage : "Model test failed.",
                        resp.error
                );
            }
        }
        return new ConnectionTestResult(
                true,
                true,
                discovery.models.size(),
                System.currentTimeMillis() - start,
                "Connected to Google Gemini (" + discovery.models.size() + " models discovered).",
                null
        );
    }

    @Nullable
    @Override
    public ModelCapabilities getCapabilities(@NonNull String userId, @NonNull String modelId) {
        AIModelInfo cached = modelCache.get(normalizeModelId(modelId));
        if (cached != null) return cached.capabilities;
        return inferCapabilities(modelId, null, 1_048_576, 8192, true);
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
        String cleanModel = normalizeModelId(modelId);
        return credentialManager.withCredential(userId, AIProviderType.GEMINI, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                return AIResponse.failure(
                        AIProviderType.GEMINI,
                        cleanModel,
                        AIErrorManager.unconfigured(AIProviderType.GEMINI.displayName),
                        System.currentTimeMillis() - start
                );
            }
            if (cancellationToken != null && cancellationToken.isCancelled()) {
                return AIResponse.failure(
                        AIProviderType.GEMINI,
                        cleanModel,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.CANCELLED, "Request cancelled.", "cancelled", 0, false),
                        System.currentTimeMillis() - start
                );
            }
            JSONObject payload = buildGeminiPayload(request);
            String url = baseUrl() + "/v1beta/models/" + cleanModel + ":generateContent";
            Request httpReq = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("x-goog-api-key", apiKey)
                    .build();
            OkHttpClient client = AIHttpClient.getClient();
            try (Response resp = client.newCall(httpReq).execute()) {
                long elapsed = System.currentTimeMillis() - start;
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return AIResponse.failure(
                            AIProviderType.GEMINI,
                            cleanModel,
                            AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.GEMINI.displayName, body),
                            elapsed
                    );
                }
                return AIResponseParser.parseGeminiGenerateResponse(cleanModel, body, elapsed);
            } catch (SocketTimeoutException te) {
                return AIResponse.failure(
                        AIProviderType.GEMINI,
                        cleanModel,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.TIMEOUT, "Google Gemini request timed out.", "timeout", 0, true),
                        System.currentTimeMillis() - start
                );
            } catch (IOException ioe) {
                return AIResponse.failure(
                        AIProviderType.GEMINI,
                        cleanModel,
                        new AIErrorManager.AIError(AIErrorManager.ErrorCode.NETWORK_UNAVAILABLE, "Network error reaching Google Gemini.", ioe.getMessage() != null ? ioe.getMessage() : "io", 0, true),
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
        String cleanModel = normalizeModelId(modelId);
        ModelCapabilities caps = getCapabilities(userId, cleanModel);
        if (caps != null && !caps.streamingSupported) {
            AIResponse unary = execute(userId, cleanModel, request, cancellationToken);
            if (unary.success) {
                if (!unary.text.isEmpty()) listener.onChunk(unary.text);
                listener.onComplete(unary);
            } else {
                listener.onError(unary.error != null ? unary.error : AIErrorManager.unconfigured("Gemini"));
            }
            return;
        }

        credentialManager.withCredential(userId, AIProviderType.GEMINI, apiKey -> {
            if (apiKey == null || apiKey.isEmpty()) {
                listener.onError(AIErrorManager.unconfigured(AIProviderType.GEMINI.displayName));
                return null;
            }
            JSONObject payload = buildGeminiPayload(request);
            String url = baseUrl() + "/v1beta/models/" + cleanModel + ":streamGenerateContent?alt=sse";
            Request httpReq = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                    .addHeader("x-goog-api-key", apiKey)
                    .addHeader("Accept", "text/event-stream")
                    .build();

            StringBuilder fullText = new StringBuilder();
            try (Response resp = AIHttpClient.getStreamingClient().newCall(httpReq).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    String errBody = resp.body() != null ? resp.body().string() : "";
                    listener.onError(AIErrorManager.fromHttpStatus(resp.code(), AIProviderType.GEMINI.displayName, errBody));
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
                            String delta = AIResponseParser.extractGeminiSseDeltaText(jsonLine);
                            if (delta != null && !delta.isEmpty()) {
                                fullText.append(delta);
                                listener.onChunk(delta);
                            }
                        }
                    }
                }
                listener.onComplete(AIResponse.success(
                        AIProviderType.GEMINI,
                        cleanModel,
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
                        "Gemini stream interrupted.",
                        e.getMessage() != null ? e.getMessage() : "stream error",
                        0,
                        true
                ));
            }
            return null;
        });
    }

    @NonNull
    public static List<AIModelInfo> parseGeminiModels(@NonNull String rawJson) {
        List<AIModelInfo> result = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray models = root.optJSONArray("models");
            if (models == null) return result;
            long now = System.currentTimeMillis();
            for (int i = 0; i < models.length(); i++) {
                JSONObject m = models.optJSONObject(i);
                if (m == null) continue;
                String rawName = m.optString("name", "");
                String modelId = normalizeModelId(rawName);
                if (modelId.isEmpty()) continue;

                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                boolean supportsGenerate = false;
                boolean supportsStream = false;
                if (methods != null) {
                    for (int j = 0; j < methods.length(); j++) {
                        String method = methods.optString(j, "");
                        if ("generateContent".equals(method)) supportsGenerate = true;
                        if ("streamGenerateContent".equals(method)) supportsStream = true;
                    }
                }
                if (!supportsGenerate) continue;
                String lowerId = modelId.toLowerCase(Locale.US);
                if (lowerId.contains("embedding")
                        || lowerId.contains("aqa")
                        || lowerId.contains("imagen")
                        || lowerId.contains("veo")
                        || lowerId.contains("tts")
                        || lowerId.contains("robotics")
                        || lowerId.contains("bisheng")) {
                    continue;
                }

                String displayName = m.optString("displayName", modelId);
                String description = m.optString("description", "");
                int inputLimit = m.optInt("inputTokenLimit", 32768);
                int outputLimit = m.optInt("outputTokenLimit", 8192);
                ModelCapabilities caps = inferCapabilities(modelId, description, inputLimit, outputLimit, supportsStream);
                result.add(new AIModelInfo(
                        AIProviderType.GEMINI,
                        modelId,
                        displayName,
                        description,
                        caps,
                        now
                ));
            }
        } catch (Exception ignored) {}
        return result;
    }

    @NonNull
    private static ModelCapabilities inferCapabilities(
            @NonNull String modelId,
            @Nullable String description,
            int inputLimit,
            int outputLimit,
            boolean supportsStream
    ) {
        String lower = modelId.toLowerCase(Locale.US);
        boolean supportsVision = lower.contains("gemini-4")
                || lower.contains("gemini-3")
                || lower.contains("gemini-2")
                || lower.contains("gemini-1.5")
                || lower.contains("vision");
        boolean supportsAudio = lower.contains("gemini-4")
                || lower.contains("gemini-3")
                || lower.contains("gemini-2")
                || lower.contains("gemini-1.5");
        boolean supportsTools = !lower.contains("embedding") && !lower.contains("aqa");
        boolean deprecated = lower.contains("gemini-1.0")
                || lower.contains("gemini-1.5")
                || lower.contains("gemini-2.0")
                || (description != null && description.toLowerCase(Locale.US).contains("deprecated"));
        return new ModelCapabilities.Builder()
                .textInput(true)
                .textOutput(true)
                .imageUnderstanding(supportsVision)
                .audioCapabilities(supportsAudio)
                .contextLength(inputLimit)
                .maxOutputTokens(outputLimit)
                .streamingSupported(supportsStream)
                .functionCallingSupported(supportsTools)
                .structuredOutputSupported(supportsTools)
                .pricing(PricingInfo.unknown("gemini_api", "Usage governed by configured Google Gemini credential"))
                .availabilityStatus(deprecated ? ModelAvailabilityStatus.DEPRECATED : ModelAvailabilityStatus.AVAILABLE)
                .build();
    }

    @NonNull
    private static String normalizeModelId(@NonNull String raw) {
        String clean = raw.trim();
        if (clean.startsWith("models/")) {
            clean = clean.substring("models/".length());
        }
        return clean;
    }

    @NonNull
    private static JSONObject buildGeminiPayload(@NonNull AIRequest request) {
        JSONObject root = new JSONObject();
        try {
            if (request.systemPrompt != null && !request.systemPrompt.trim().isEmpty()) {
                JSONObject sys = new JSONObject();
                JSONArray sysParts = new JSONArray();
                sysParts.put(new JSONObject().put("text", request.systemPrompt.trim()));
                sys.put("parts", sysParts);
                root.put("systemInstruction", sys);
            }
            JSONArray contents = new JSONArray();
            for (AIRequest.Message msg : request.messages) {
                String role = "assistant".equalsIgnoreCase(msg.role) || "model".equalsIgnoreCase(msg.role)
                        ? "model"
                        : "user";
                JSONObject item = new JSONObject();
                item.put("role", role);
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("text", msg.content));
                item.put("parts", parts);
                contents.put(item);
            }
            root.put("contents", contents);

            JSONObject genConfig = new JSONObject();
            genConfig.put("maxOutputTokens", request.maxOutputTokens);
            genConfig.put("temperature", request.temperature);
            if (request.requireJsonOutput) {
                genConfig.put("responseMimeType", "application/json");
            }
            root.put("generationConfig", genConfig);

            if (!request.tools.isEmpty()) {
                JSONArray declarations = new JSONArray();
                for (AIToolDefinition def : request.tools) {
                    declarations.put(def.toGeminiFunctionDeclarationJson());
                }
                JSONArray toolsArr = new JSONArray();
                toolsArr.put(new JSONObject().put("functionDeclarations", declarations));
                root.put("tools", toolsArr);
            }
        } catch (Exception ignored) {}
        return root;
    }
}
