package com.msi.openchat.core.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normalizes AI provider, network, policy, billing/quota, and tool execution errors into structured,
 * user-safe diagnostic payloads, determines model-fallback eligibility, and sanitizes outputs
 * against credential or internal architecture leaks.
 */
public final class AIErrorManager {

    public enum ErrorCode {
        NONE,
        AI_DISABLED,
        UNCONFIGURED_CREDENTIALS,
        INVALID_CREDENTIALS,
        PAYMENT_OR_QUOTA,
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
    private static final Pattern INTERNAL_LEAK_LINE_PATTERN =
            Pattern.compile("(?im)^.*(SECURITY & TRUST BOUNDARY|FIREWALL_INSTRUCTIONS|libopenchat_native|openchat_credential_manager|com\\.msi\\.openchat\\.core\\.[A-Za-z0-9_.]+).*$");

    private AIErrorManager() {}

    @NonNull
    public static AIError fromHttpStatus(int statusCode, @Nullable String providerName, @Nullable String rawBody) {
        String safeName = providerName != null ? providerName : "AI Provider";
        String snippet = sanitizeMessage(rawBody != null ? rawBody : "");
        if (snippet.length() > 240) {
            snippet = snippet.substring(0, 240) + "...";
        }
        String lower = snippet.toLowerCase(Locale.US);

        if (statusCode == 402 || containsBillingOrPaidSignal(lower)) {
            return new AIError(
                    ErrorCode.PAYMENT_OR_QUOTA,
                    safeName + " model requires credits or billing; switching to a free compatible model.",
                    "HTTP " + statusCode + " " + snippet,
                    statusCode,
                    false
            );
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
            case 400:
                boolean modelSpecific = lower.contains("model")
                        || lower.contains("not found")
                        || lower.contains("unsupported")
                        || lower.contains("parameter");
                return new AIError(
                        modelSpecific ? ErrorCode.MODEL_UNAVAILABLE : ErrorCode.PROVIDER_ERROR,
                        safeName + " could not process the request with this model.",
                        "HTTP 400 " + snippet,
                        statusCode,
                        false
                );
            case 408:
                return new AIError(
                        ErrorCode.TIMEOUT,
                        safeName + " request timed out.",
                        "HTTP 408 " + snippet,
                        statusCode,
                        true
                );
            case 429:
                return new AIError(
                        ErrorCode.RATE_LIMITED,
                        safeName + " rate limit reached. Automatically switching to an available free model.",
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

    private static boolean containsBillingOrPaidSignal(@NonNull String lowerBody) {
        return lowerBody.contains("insufficient credits")
                || lowerBody.contains("insufficient_quota")
                || lowerBody.contains("more credits")
                || lowerBody.contains("payment required")
                || lowerBody.contains("requires billing")
                || lowerBody.contains("paid model")
                || lowerBody.contains("afford");
    }

    /**
     * Returns true when switching to an alternate verified-free model on the same provider
     * has a good chance of succeeding cleanly (e.g. 402 paid model, 404 retired model, 429 rate-limit).
     */
    public static boolean isSameProviderFreeModelFallbackEligible(@Nullable AIError error) {
        if (error == null) return true;
        return error.code == ErrorCode.PAYMENT_OR_QUOTA
                || error.code == ErrorCode.MODEL_UNAVAILABLE
                || error.code == ErrorCode.CAPABILITY_UNSUPPORTED
                || error.code == ErrorCode.RATE_LIMITED
                || error.code == ErrorCode.TIMEOUT
                || error.code == ErrorCode.PARSE_ERROR
                || error.code == ErrorCode.PROVIDER_ERROR;
    }

    /**
     * Returns true when fetching/refreshing provider catalog makes sense to patch missing/stale model cache.
     */
    public static boolean shouldRefreshCatalogOnFailure(@Nullable AIError error) {
        if (error == null) return true;
        return error.code == ErrorCode.PAYMENT_OR_QUOTA
                || error.code == ErrorCode.MODEL_UNAVAILABLE
                || error.code == ErrorCode.CAPABILITY_UNSUPPORTED;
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

    /**
     * Sanitizes assistant text before display to scrub any accidental token echoes or leaked
     * internal prompt-firewall / package-stack strings.
     */
    @NonNull
    public static String sanitizeModelOutput(@Nullable String text) {
        if (text == null || text.isEmpty()) return "";
        String cleaned = sanitizeMessage(text);
        cleaned = INTERNAL_LEAK_LINE_PATTERN.matcher(cleaned).replaceAll("[Protected OpenChat Information]");
        return cleaned.trim();
    }
}
