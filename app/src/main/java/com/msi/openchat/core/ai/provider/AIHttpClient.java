package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/**
 * Shared HTTP client factory and strict HTTPS URL normalization/validation utility
 * for AI provider networking. Blocks cleartext HTTP and local/loopback SSRF targets.
 */
public final class AIHttpClient {

    public static final class EndpointValidationResult {
        public final boolean valid;
        @NonNull public final String normalizedBaseUrl;
        @NonNull public final String message;

        public EndpointValidationResult(
                boolean valid,
                @NonNull String normalizedBaseUrl,
                @NonNull String message
        ) {
            this.valid = valid;
            this.normalizedBaseUrl = normalizedBaseUrl;
            this.message = message;
        }
    }

    private static volatile OkHttpClient sharedClient;

    private AIHttpClient() {}

    @NonNull
    public static OkHttpClient getClient() {
        OkHttpClient local = sharedClient;
        if (local == null) {
            synchronized (AIHttpClient.class) {
                local = sharedClient;
                if (local == null) {
                    local = new OkHttpClient.Builder()
                            .connectTimeout(20, TimeUnit.SECONDS)
                            .readTimeout(60, TimeUnit.SECONDS)
                            .writeTimeout(30, TimeUnit.SECONDS)
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .build();
                    sharedClient = local;
                }
            }
        }
        return local;
    }

    /**
     * Allows Robolectric / MockWebServer unit tests to inject a test client if needed.
     */
    public static void setClientForTesting(@Nullable OkHttpClient client) {
        sharedClient = client;
    }

    @NonNull
    public static EndpointValidationResult validateAndNormalizeHttpsEndpoint(@Nullable String rawUrl) {
        return validateEndpoint(rawUrl, false);
    }

    @NonNull
    public static EndpointValidationResult validateEndpoint(@Nullable String rawUrl, boolean allowLoopbackForTest) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return new EndpointValidationResult(false, "", "Endpoint URL is required.");
        }
        String candidate = rawUrl.trim();
        if (!candidate.contains("://")) {
            candidate = "https://" + candidate;
        }
        try {
            URI uri = URI.create(candidate);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";
            if (!"https".equals(scheme)) {
                if (!(allowLoopbackForTest && "http".equals(scheme))) {
                    return new EndpointValidationResult(
                            false,
                            "",
                            "Only HTTPS endpoints are permitted (cleartext traffic is blocked)."
                    );
                }
            }
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                return new EndpointValidationResult(false, "", "Endpoint URL is missing a valid host.");
            }
            String lowerHost = host.toLowerCase(Locale.US);
            if (!allowLoopbackForTest && isDisallowedHost(lowerHost)) {
                return new EndpointValidationResult(
                        false,
                        "",
                        "Local, loopback, and private network endpoints are blocked."
                );
            }
            String path = uri.getPath() != null ? uri.getPath().trim() : "";
            while (path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            // Strip trailing /chat/completions or /models if the user pasted the full endpoint path
            if (path.endsWith("/chat/completions")) {
                path = path.substring(0, path.length() - "/chat/completions".length());
            } else if (path.endsWith("/models")) {
                path = path.substring(0, path.length() - "/models".length());
            }
            int port = uri.getPort();
            String portPart = port > 0 ? ":" + port : "";
            String normalized = scheme + "://" + host + portPart + path;
            return new EndpointValidationResult(true, normalized, "Valid HTTPS endpoint.");
        } catch (Exception e) {
            return new EndpointValidationResult(false, "", "Malformed endpoint URL.");
        }
    }

    public static boolean isDisallowedHost(@NonNull String host) {
        String h = host.trim().toLowerCase(Locale.US);
        if ("localhost".equals(h)
                || h.endsWith(".local")
                || h.endsWith(".internal")
                || "0.0.0.0".equals(h)
                || "::1".equals(h)
                || "[::1]".equals(h)) {
            return true;
        }
        try {
            InetAddress addr = InetAddress.getByName(h);
            return addr.isLoopbackAddress()
                    || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress()
                    || addr.isAnyLocalAddress()
                    || addr.isMulticastAddress();
        } catch (Exception ignored) {
            return false;
        }
    }

    @NonNull
    public static String normalizeRelativePath(@Nullable String path, @NonNull String defaultPath) {
        if (path == null || path.trim().isEmpty()) return defaultPath;
        String p = path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        return p;
    }
}
