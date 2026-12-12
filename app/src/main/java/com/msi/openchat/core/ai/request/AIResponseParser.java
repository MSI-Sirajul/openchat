package com.msi.openchat.core.ai.request;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.security.AIErrorManager;
import com.msi.openchat.core.ai.tools.AIToolCall;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses Gemini and OpenAI/OpenRouter JSON &amp; SSE streaming payloads into normalized {@link AIResponse}
 * objects and structured {@link AIToolCall} requests.
 */
public final class AIResponseParser {

    private AIResponseParser() {}

    @NonNull
    public static AIResponse parseOpenAiChatResponse(
            @NonNull AIProviderType providerType,
            @NonNull String modelId,
            @NonNull String rawJson,
            long latencyMs
    ) {
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                return AIResponse.failure(
                        providerType,
                        modelId,
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.PARSE_ERROR,
                                "Provider returned no choices.",
                                AIErrorManager.sanitizeMessage(rawJson),
                                200,
                                false
                        ),
                        latencyMs
                );
            }
            JSONObject first = choices.getJSONObject(0);
            JSONObject msg = first.optJSONObject("message");
            String text = "";
            List<AIToolCall> toolCalls = new ArrayList<>();
            if (msg != null) {
                text = msg.optString("content", "");
                if ("null".equals(text)) text = "";
                JSONArray callsArr = msg.optJSONArray("tool_calls");
                if (callsArr != null) {
                    for (int i = 0; i < callsArr.length(); i++) {
                        JSONObject callObj = callsArr.optJSONObject(i);
                        if (callObj == null) continue;
                        String id = callObj.optString("id", "call_" + i);
                        JSONObject fn = callObj.optJSONObject("function");
                        if (fn != null) {
                            String name = fn.optString("name", "");
                            String argsRaw = fn.optString("arguments", "{}");
                            JSONObject argsJson = safeJsonObject(argsRaw);
                            if (!name.isEmpty()) {
                                toolCalls.add(new AIToolCall(id, name, argsJson));
                            }
                        }
                    }
                }
            }
            JSONObject usage = root.optJSONObject("usage");
            int promptTokens = usage != null ? usage.optInt("prompt_tokens", 0) : 0;
            int completionTokens = usage != null ? usage.optInt("completion_tokens", 0) : 0;
            return AIResponse.success(
                    providerType,
                    modelId,
                    text.trim(),
                    toolCalls,
                    promptTokens,
                    completionTokens,
                    latencyMs,
                    false
            );
        } catch (Exception e) {
            return AIResponse.failure(
                    providerType,
                    modelId,
                    new AIErrorManager.AIError(
                            AIErrorManager.ErrorCode.PARSE_ERROR,
                            "Failed parsing response from " + providerType.displayName + ".",
                            e.getMessage() != null ? e.getMessage() : "JSON parse error",
                            200,
                            false
                    ),
                    latencyMs
            );
        }
    }

    @NonNull
    public static AIResponse parseGeminiGenerateResponse(
            @NonNull String modelId,
            @NonNull String rawJson,
            long latencyMs
    ) {
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                return AIResponse.failure(
                        AIProviderType.GEMINI,
                        modelId,
                        new AIErrorManager.AIError(
                                AIErrorManager.ErrorCode.PARSE_ERROR,
                                "Gemini returned no response candidates.",
                                AIErrorManager.sanitizeMessage(rawJson),
                                200,
                                false
                        ),
                        latencyMs
                );
            }
            JSONObject first = candidates.getJSONObject(0);
            JSONObject content = first.optJSONObject("content");
            StringBuilder textOut = new StringBuilder();
            List<AIToolCall> toolCalls = new ArrayList<>();
            if (content != null) {
                JSONArray parts = content.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part == null) continue;
                        if (part.has("text")) {
                            textOut.append(part.optString("text", ""));
                        }
                        if (part.has("functionCall")) {
                            JSONObject fnCall = part.optJSONObject("functionCall");
                            if (fnCall != null) {
                                String name = fnCall.optString("name", "");
                                JSONObject args = fnCall.optJSONObject("args");
                                if (!name.isEmpty()) {
                                    toolCalls.add(new AIToolCall(
                                            "gemini_call_" + i,
                                            name,
                                            args != null ? args : new JSONObject()
                                    ));
                                }
                            }
                        }
                    }
                }
            }
            JSONObject usage = root.optJSONObject("usageMetadata");
            int promptTokens = usage != null ? usage.optInt("promptTokenCount", 0) : 0;
            int completionTokens = usage != null ? usage.optInt("candidatesTokenCount", 0) : 0;
            return AIResponse.success(
                    AIProviderType.GEMINI,
                    modelId,
                    textOut.toString().trim(),
                    toolCalls,
                    promptTokens,
                    completionTokens,
                    latencyMs,
                    false
            );
        } catch (Exception e) {
            return AIResponse.failure(
                    AIProviderType.GEMINI,
                    modelId,
                    new AIErrorManager.AIError(
                            AIErrorManager.ErrorCode.PARSE_ERROR,
                            "Failed parsing response from Google Gemini.",
                            e.getMessage() != null ? e.getMessage() : "JSON parse error",
                            200,
                            false
                    ),
                    latencyMs
            );
        }
    }

    @Nullable
    public static String extractOpenAiSseDeltaText(@NonNull String dataLineJson) {
        try {
            JSONObject root = new JSONObject(dataLineJson);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) return null;
            JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
            if (delta == null || !delta.has("content") || delta.isNull("content")) return null;
            return delta.optString("content", "");
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    public static String extractGeminiSseDeltaText(@NonNull String dataLineJson) {
        try {
            JSONObject root = new JSONObject(dataLineJson);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) return null;
            JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
            if (content == null) return null;
            JSONArray parts = content.optJSONArray("parts");
            if (parts == null || parts.length() == 0) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject p = parts.optJSONObject(i);
                if (p != null && p.has("text")) {
                    sb.append(p.optString("text", ""));
                }
            }
            return sb.length() > 0 ? sb.toString() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    public static JSONObject safeJsonObject(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw.trim());
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }
}
