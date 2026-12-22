package com.msi.openchat.core.web;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.msi.openchat.core.ai.provider.AIHttpClient;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Central security gatekeeper for OpenChat's Universal Web Engine & Integrated Browser.
 * Enforces HTTPS-first navigation, SSRF/private-network host blocking, restricted WebView
 * permissions, safe download validation, and SSL certificate warning formatting.
 */
public final class WebSecurityManager {

    private static final int MAX_URL_LENGTH = 4096;
    private static final int MAX_FILENAME_LENGTH = 96;

    private static final Pattern SAFE_HOST_PATTERN = Pattern.compile("^[a-z0-9.-]+$");
    private static final Pattern IPV4_LITERAL = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");
    private static final Pattern UNSAFE_FILENAME_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\x00-\\x1F\\x7F]+");

    private static final Set<String> BLOCKED_DOWNLOAD_EXTENSIONS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "apk", "aab", "apkm", "xapk", "dex", "jar", "so", "sh", "bat",
                    "cmd", "exe", "msi", "scr", "vbs", "ps1", "hta", "dll", "elf"
            ))
    );

    private static final Set<String> ALLOWED_EXTERNAL_SCHEMES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("https", "http", "mailto", "tel"))
    );

    private static volatile boolean allowLoopbackForTests = false;

    private WebSecurityManager() {}

    @VisibleForTesting
    public static void setAllowLoopbackForTests(boolean allow) {
        allowLoopbackForTests = allow;
    }

    public static final class UrlCheckResult {
        public final boolean allowed;
        @NonNull public final String normalizedUrl;
        @NonNull public final String host;
        @NonNull public final String reason;

        public UrlCheckResult(boolean allowed, @NonNull String normalizedUrl, @NonNull String host, @NonNull String reason) {
            this.allowed = allowed;
            this.normalizedUrl = normalizedUrl;
            this.host = host;
            this.reason = reason;
        }
    }

    /**
     * Validates a URL strictly for background fetches (link previews, search readers, favicons)
     * and browser navigation. Blocks dangerous schemes, embedded credentials, localhost,
     * loopback, private RFC1918, link-local, CGNAT, and cloud metadata endpoints.
     */
    @NonNull
    public static UrlCheckResult validatePublicUrl(@Nullable String rawUrl, boolean requireHttps) {
        if (rawUrl == null) {
            return new UrlCheckResult(false, "", "", "Empty URL");
        }
        String candidate = CONTROL_CHARS.matcher(rawUrl.trim()).replaceAll("");
        if (candidate.isEmpty() || candidate.length() > MAX_URL_LENGTH) {
            return new UrlCheckResult(false, "", "", "Invalid URL length");
        }
        if ("about:blank".equalsIgnoreCase(candidate)) {
            return new UrlCheckResult(false, "about:blank", "", "Blank page");
        }

        try {
            URI uri = URI.create(candidate);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);
            if (!"https".equals(scheme) && !"http".equals(scheme)) {
                return new UrlCheckResult(false, "", "", "Unsupported or unsafe URL scheme");
            }
            if (requireHttps && !"https".equals(scheme)) {
                if (!(allowLoopbackForTests && "http".equals(scheme))) {
                    return new UrlCheckResult(false, "", "", "Only secure HTTPS URLs are allowed");
                }
            }
            if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) {
                return new UrlCheckResult(false, "", "", "Embedded credentials in URL are blocked");
            }
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                return new UrlCheckResult(false, "", "", "Missing host");
            }
            String lowerHost = host.trim().toLowerCase(Locale.US);
            if (!allowLoopbackForTests && isBlockedHost(lowerHost)) {
                return new UrlCheckResult(false, "", lowerHost, "Local or private network address is blocked");
            }
            return new UrlCheckResult(true, uri.toString(), lowerHost, "OK");
        } catch (Exception e) {
            return new UrlCheckResult(false, "", "", "Malformed URL");
        }
    }

    public static boolean isSafePublicHttpUrl(@Nullable String rawUrl) {
        return validatePublicUrl(rawUrl, false).allowed;
    }

    public static boolean isSafePublicHttpsUrl(@Nullable String rawUrl) {
        return validatePublicUrl(rawUrl, true).allowed;
    }

    public static boolean isBlockedHost(@Nullable String rawHost) {
        if (rawHost == null || rawHost.trim().isEmpty()) return true;
        String h = rawHost.trim().toLowerCase(Locale.US);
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
                || "0.0.0.0".equals(h)
                || "::1".equals(h)
                || "0:0:0:0:0:0:0:1".equals(h)
                || "metadata.google.internal".equals(h)) {
            return true;
        }
        if (IPV4_LITERAL.matcher(h).matches()) {
            String[] parts = h.split("\\.");
            if (parts.length == 4) {
                try {
                    int b0 = Integer.parseInt(parts[0]);
                    int b1 = Integer.parseInt(parts[1]);
                    if (b0 == 0 || b0 == 10 || b0 == 127) return true;
                    if (b0 == 169 && b1 == 254) return true;
                    if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;
                    if (b0 == 192 && b1 == 168) return true;
                    if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;
                    if (b0 >= 224) return true;
                } catch (NumberFormatException ignored) {
                    return true;
                }
            }
        }
        return AIHttpClient.isDisallowedHost(h);
    }

    /**
     * Resolves user input in the browser address bar into either a safe HTTPS URL or a search URL
     * using the user's configured search provider.
     */
    @NonNull
    public static String resolveAddressBarInput(@Nullable String rawInput, @NonNull BrowserSettingsManager settings) {
        if (rawInput == null) return settings.getHomepageUrl();
        String trimmed = CONTROL_CHARS.matcher(rawInput.trim()).replaceAll("");
        if (trimmed.isEmpty()) return settings.getHomepageUrl();
        if ("about:blank".equalsIgnoreCase(trimmed)) return "about:blank";

        String lower = trimmed.toLowerCase(Locale.US);
        // Explicitly reject dangerous schemes immediately by turning nothing executable.
        if (lower.startsWith("javascript:")
                || lower.startsWith("data:")
                || lower.startsWith("file:")
                || lower.startsWith("content:")
                || lower.startsWith("vbscript:")
                || lower.startsWith("intent:")
                || lower.startsWith("blob:")) {
            return settings.buildSearchUrl(trimmed);
        }

        if (lower.startsWith("https://")) {
            UrlCheckResult res = validatePublicUrl(trimmed, true);
            return res.allowed ? res.normalizedUrl : settings.buildSearchUrl(trimmed);
        }
        if (lower.startsWith("http://")) {
            // Upgrade cleartext to HTTPS because usesCleartextTraffic is disabled app-wide.
            String upgraded = "https://" + trimmed.substring("http://".length());
            UrlCheckResult res = validatePublicUrl(upgraded, true);
            return res.allowed ? res.normalizedUrl : settings.buildSearchUrl(trimmed);
        }

        boolean looksLikeDomain = !trimmed.contains(" ")
                && trimmed.contains(".")
                && !trimmed.startsWith(".")
                && !trimmed.endsWith(".");
        if (looksLikeDomain) {
            String hostPart = trimmed.split("[/?#]", 2)[0].toLowerCase(Locale.US);
            if (hostPart.contains(":")) {
                hostPart = hostPart.substring(0, hostPart.indexOf(':'));
            }
            if (SAFE_HOST_PATTERN.matcher(hostPart).matches() && !isBlockedHost(hostPart)) {
                String candidate = "https://" + trimmed;
                UrlCheckResult res = validatePublicUrl(candidate, true);
                if (res.allowed) return res.normalizedUrl;
            }
        }
        return settings.buildSearchUrl(trimmed);
    }

    @NonNull
    public static String extractHost(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        try {
            URI uri = URI.create(rawUrl.trim());
            String host = uri.getHost();
            if (host == null) return "";
            String lower = host.toLowerCase(Locale.US);
            return lower.startsWith("www.") ? lower.substring(4) : lower;
        } catch (Exception ignored) {
            return "";
        }
    }

    @NonNull
    public static String extractOrigin(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return "";
            return scheme.toLowerCase(Locale.US) + "://" + host.toLowerCase(Locale.US);
        } catch (Exception ignored) {
            return "";
        }
    }

    public static boolean isSecureUrl(@Nullable String rawUrl) {
        return rawUrl != null && rawUrl.trim().toLowerCase(Locale.US).startsWith("https://");
    }

    /**
     * Checks whether a download URL and filename are safe to pass to DownloadManager.
     */
    public static boolean isSafeDownload(@Nullable String url, @Nullable String filename) {
        if (url == null || url.trim().isEmpty()) return false;
        UrlCheckResult check = validatePublicUrl(url, true);
        if (!check.allowed) return false;
        if (hasBlockedExtension(filename)) return false;
        String safe = sanitizeDownloadFilename(filename, "download");
        return !hasBlockedExtension(safe);
    }

    private static boolean hasBlockedExtension(@Nullable String rawName) {
        if (rawName == null) return false;
        String name = rawName.trim();
        int q = name.indexOf('?');
        if (q >= 0) name = name.substring(0, q);
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0 && slash < name.length() - 1) {
            name = name.substring(slash + 1);
        }
        name = CONTROL_CHARS.matcher(name).replaceAll("").trim();
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String ext = name.substring(dot + 1).trim().toLowerCase(Locale.US);
            return BLOCKED_DOWNLOAD_EXTENSIONS.contains(ext);
        }
        return false;
    }

    @NonNull
    public static String sanitizeDownloadFilename(@Nullable String rawName, @NonNull String fallback) {
        String name = rawName == null ? "" : rawName.trim();
        // Strip query fragments and directory components.
        int q = name.indexOf('?');
        if (q >= 0) name = name.substring(0, q);
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0 && slash < name.length() - 1) {
            name = name.substring(slash + 1);
        }
        name = UNSAFE_FILENAME_CHARS.matcher(name).replaceAll("_").replace("..", "_").trim();
        while (name.startsWith(".")) {
            name = name.substring(1).trim();
        }
        if (name.isEmpty()) name = fallback;
        if (name.length() > MAX_FILENAME_LENGTH) {
            int dot = name.lastIndexOf('.');
            if (dot > 0 && dot > name.length() - 12) {
                String ext = name.substring(dot);
                name = name.substring(0, MAX_FILENAME_LENGTH - ext.length()) + ext;
            } else {
                name = name.substring(0, MAX_FILENAME_LENGTH);
            }
        }
        return name;
    }

    /**
     * Applies hardened defaults to any System WebView managed by OpenChat.
     * Never exposes addJavascriptInterface or local file/content URI access.
     */
    @SuppressWarnings("deprecation")
    public static void configureHardenedWebView(
            @NonNull WebView webView,
            @NonNull BrowserSettingsManager settings,
            boolean desktopMode
    ) {
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(settings.isJavaScriptEnabled());
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(false);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setGeolocationEnabled(false);
        ws.setSaveFormData(false);
        ws.setSavePassword(false);
        ws.setMediaPlaybackRequiresUserGesture(true);
        ws.setSupportMultipleWindows(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(!settings.isBlockPopupsEnabled());
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setSupportZoom(true);
        ws.setCacheMode(settings.isIncognitoCachingDisabled()
                ? WebSettings.LOAD_NO_CACHE
                : WebSettings.LOAD_DEFAULT);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ws.setSafeBrowsingEnabled(settings.isSafeBrowsingEnabled());
        }
        applyDesktopMode(ws, desktopMode);
    }

    public static void applyDesktopMode(@NonNull WebSettings ws, boolean desktopMode) {
        String defaultUa = ws.getUserAgentString();
        if (desktopMode) {
            ws.setUserAgentString(
                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            );
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(true);
        } else if (defaultUa != null && defaultUa.contains("X11; Linux x86_64")) {
            ws.setUserAgentString(null); // Restores System WebView default mobile UA.
        }
    }

    @NonNull
    public static String describeSslError(@NonNull SslError error) {
        switch (error.getPrimaryError()) {
            case SslError.SSL_UNTRUSTED:
                return "The certificate authority is not trusted.";
            case SslError.SSL_EXPIRED:
                return "The site's security certificate has expired.";
            case SslError.SSL_IDMISMATCH:
                return "The certificate hostname does not match this website.";
            case SslError.SSL_NOTYETVALID:
                return "The site's security certificate is not yet valid.";
            case SslError.SSL_DATE_INVALID:
                return "The certificate date is invalid.";
            default:
                return "The website's security certificate could not be verified.";
        }
    }

    public static void openExternalSafe(@NonNull Context context, @Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return;
        String trimmed = CONTROL_CHARS.matcher(rawUrl.trim()).replaceAll("");
        try {
            Uri uri = Uri.parse(trimmed);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);
            if (!ALLOWED_EXTERNAL_SCHEMES.contains(scheme)) {
                Toast.makeText(context, "Blocked unsafe link", Toast.LENGTH_SHORT).show();
                return;
            }
            if (("http".equals(scheme) || "https".equals(scheme)) && !isSafePublicHttpUrl(trimmed)) {
                Toast.makeText(context, "Blocked local or unsafe address", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(context, "No app available to open this link", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(context, "Unable to open link", Toast.LENGTH_SHORT).show();
        }
    }
}
