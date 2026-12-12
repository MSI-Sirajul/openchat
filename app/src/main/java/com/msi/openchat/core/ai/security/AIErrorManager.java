package com.msi.openchat.core.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.regex.Pattern;

/**
 * Normalizes AI provider, network, policy, and tool execution errors into structured,
 * user-safe diagnostic payloads while redacting any potential secret tokens.
 */
public final class AIErrorManager {

    public enum ErrorCode {
        NONE,
        AI_DISABLED,
        UNCONFIGURED_CREDENTIALS,
        INVALID_CREDENTIALS,
        ENDPOINT_INVALID,
        NETWORK_UNAVAILABLE,
        TIMEOUT,
        RATE_LIMITED,
        PROVIDER_ERROR,
        MODEL_UNAVAILABLE,
        CAPABILITY_UNSUPPORTED,
        PERMISSION_DENIED,
        CONFIRMATION_REQUIRED,
        VALIDATION_FAILED,
        LOOP_OR_STEP_LIMIT,
        CANCELLED,
        PARSE_ERROR,
        UNKNOWN
    }

    public static final class AIError {
        @NonNull public final ErrorCode code;
        @NonNull public final String userMessage;
        @NonNull public final String technicalDetail;
        public final int httpStatus;
        public final boolean retryable;

        public AIError(
                @NonNull ErrorCode code,
                @NonNull String userMessage,
                @NonNull String technicalDetail,
                int httpStatus,
                boolean retryable
        ) {
            this.code = code;
            this.userMessage = sanitizeMessage(userMessage);
            this.technicalDetail = sanitizeMessage(technicalDetail);
            this.httpStatus = httpStatus;
            this.retryable = retryable;
        }
    }

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-]{8,}");
    private static final Pattern KEY_TOKEN_PATTERN =
            Pattern.compile("(AIza[0-9A-Za-z_\\-]{16,}|sk-[A-Za-z0-9_\\-]{12,}|sk-or-[A-Za-z0-9_\\-]{12,}|key=[A-Za-z0-9_\\-]{12,})");

    private AIErrorManager() {}

    @NonNull
    public static AIError fromHttpStatus(int statusCode, @Nullable String providerName, @Nullable String rawBody) {
        String safeName = providerName != null ? providerName : "AI Provider";
        String snippet = sanitizeMessage(rawBody != null ? rawBody : "");
        if (snippet.length() > 220) {
            snippet = snippet.substring(0, 220) + "...";
        }
        switch (statusCode) {
            case 401:
            case 403:
                return new AIError(
                        ErrorCode.INVALID_CREDENTIALS,
                        safeName + " rejected the API credential or authorization header.",
                        "HTTP " + statusCode + " " + snippet,
                        statusCode,
                        false
                );
            case 404:
                return new AIError(
                        ErrorCode.MODEL_UNAVAILABLE,
                        "Selected model or endpoint was not found on " + safeName + ".",
                        "HTTP 404 " + snippet,
                        statusCode,
                        false
                );
            case 429:
                return new AIError(
                        ErrorCode.RATE_LIMITED,
                        safeName + " rate limit reached. Please wait a moment or switch models.",
                        "HTTP 429 " + snippet,
                        statusCode,
                        true
                );
            default:
                if (statusCode >= 500) {
                    return new AIError(
                            ErrorCode.PROVIDER_ERROR,
                            safeName + " is temporarily unavailable (HTTP " + statusCode + ").",
                            "HTTP " + statusCode + " " + snippet,
                            statusCode,
                            true
                    );
                }
                return new AIError(
                        ErrorCode.PROVIDER_ERROR,
                        safeName + " returned an error (HTTP " + statusCode + ").",
                        "HTTP " + statusCode + " " + snippet,
                        statusCode,
                        false
                );
        }
    }

    @NonNull
    public static AIError unconfigured(@NonNull String providerName) {
        return new AIError(
                ErrorCode.UNCONFIGURED_CREDENTIALS,
                providerName + " credentials are not configured on this build.",
                "Missing native C++ JNI or encrypted local API credential for " + providerName,
                0,
                false
        );
    }

    @NonNull
    public static AIError capabilityUnsupported(@NonNull String featureName, @NonNull String modelName) {
        return new AIError(
                ErrorCode.CAPABILITY_UNSUPPORTED,
                featureName + " is not supported by " + modelName + ".",
                "Model capability check failed: " + featureName,
                0,
                false
        );
    }

    @NonNull
    public static String sanitizeMessage(@Nullable String input) {
        if (input == null) return "";
        String masked = BEARER_PATTERN.matcher(input).replaceAll("$1[REDACTED]");
        return KEY_TOKEN_PATTERN.matcher(masked).replaceAll("[REDACTED]");
    }
}
