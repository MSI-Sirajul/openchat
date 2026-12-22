package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;

/**
 * Shared HTTP client factory (pooled connections + streaming variant) and strict HTTPS URL
 * normalization/validation utility for AI provider networking.
 * Blocks cleartext HTTP and local/loopback/private/CGNAT SSRF targets.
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
    private static volatile OkHttpClient sharedStreamingClient;
    private static volatile boolean isTestClientOverride = false;

    private AIHttpClient() {}

    @NonNull
    public static OkHttpClient getClient() {
        OkHttpClient local = sharedClient;
        if (local == null) {
            synchronized (AIHttpClient.class) {
                local = sharedClient;
                if (local == null) {
                    Dispatcher dispatcher = new Dispatcher();
                    dispatcher.setMaxRequests(32);
                    dispatcher.setMaxRequestsPerHost(10);
                    local = new OkHttpClient.Builder()
                            .dispatcher(dispatcher)
                            .connectionPool(new ConnectionPool(8, 5, TimeUnit.MINUTES))
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(60, TimeUnit.SECONDS)
                            .writeTimeout(30, TimeUnit.SECONDS)
                            .callTimeout(75, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(true)
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .build();
                    sharedClient = local;
                }
            }
        }
        return local;
    }

    @NonNull
    public static OkHttpClient getStreamingClient() {
        if (isTestClientOverride && sharedClient != null) {
            return sharedClient;
        }
        OkHttpClient local = sharedStreamingClient;
        if (local == null) {
            synchronized (AIHttpClient.class) {
                local = sharedStreamingClient;
                if (local == null) {
                    local = getClient().newBuilder()
                            .readTimeout(90, TimeUnit.SECONDS)
                            .callTimeout(120, TimeUnit.SECONDS)
                            .build();
                    sharedStreamingClient = local;
                }
            }
        }
        return local;
    }

    /**
     * Allows Robolectric / MockWebServer unit tests to inject a test client cleanly.
     */
    public static void setClientForTesting(@Nullable OkHttpClient client) {
        synchronized (AIHttpClient.class) {
            sharedClient = client;
            sharedStreamingClient = client;
            isTestClientOverride = (client != null);
        }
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
            if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) {
                return new EndpointValidationResult(false, "", "Embedded URL credentials are not permitted.");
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
            if (port != -1 && (port < 1 || port > 65535)) {
                return new EndpointValidationResult(false, "", "Endpoint port is out of valid range.");
            }
            String portPart = port > 0 ? ":" + port : "";
            String normalizedHost = host;
            while (normalizedHost.endsWith(".")) {
                normalizedHost = normalizedHost.substring(0, normalizedHost.length() - 1);
            }
            String normalized = scheme + "://" + normalizedHost + portPart + path;
            return new EndpointValidationResult(true, normalized, "Valid HTTPS endpoint.");
        } catch (Exception e) {
            return new EndpointValidationResult(false, "", "Malformed endpoint URL.");
        }
    }

    public static boolean isDisallowedHost(@NonNull String host) {
        String h = host.trim().toLowerCase(Locale.US);
        if (h.startsWith("[") && h.endsWith("]") && h.length() > 2) {
            h = h.substring(1, h.length() - 1);
        }
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.isEmpty()) return true;
        if ("localhost".equals(h)
                || h.endsWith(".localhost")
                || h.endsWith(".local")
                || h.endsWith(".internal")
                || h.endsWith(".home.arpa")
                || "metadata.google.internal".equals(h)
                || "0.0.0.0".equals(h)
                || "::1".equals(h)
                || "0:0:0:0:0:0:0:1".equals(h)) {
            return true;
        }
        try {
            InetAddress[] addrs = InetAddress.getAllByName(h);
            for (InetAddress addr : addrs) {
                if (addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress()
                        || addr.isAnyLocalAddress()
                        || addr.isMulticastAddress()) {
                    return true;
                }
                byte[] bytes = addr.getAddress();
                if (bytes.length == 4) {
                    int b0 = bytes[0] & 0xFF;
                    int b1 = bytes[1] & 0xFF;
                    // Block 0.0.0.0/8, 10.0.0.0/8, 127.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (cloud metadata)
                    if (b0 == 0 || b0 == 10 || b0 == 127) return true;
                    if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return true;
                    if (b0 == 169 && b1 == 254) return true;
                } else if (bytes.length == 16) {
                    int first = bytes[0] & 0xFF;
                    int second = bytes[1] & 0xFF;
                    // Unique local IPv6 fc00::/7 and link-local fe80::/10
                    if ((first & 0xFE) == 0xFC) return true;
                    if (first == 0xFE && (second & 0xC0) == 0x80) return true;
                }
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    @NonNull
    public static String normalizeRelativePath(@Nullable String path, @NonNull String defaultPath) {
        if (path == null || path.trim().isEmpty()) return defaultPath;
        String p = path.trim();
        int qIdx = p.indexOf('?');
        if (qIdx >= 0) p = p.substring(0, qIdx);
        while (p.startsWith("//")) p = p.substring(1);
        if (!p.startsWith("/")) p = "/" + p;
        return p;
    }
}
