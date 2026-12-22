package com.msi.openchat.core.web;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.msi.openchat.core.ai.provider.AIHttpClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Unified, SSRF-hardened OpenGraph & metadata link preview engine shared across
 * all conversations (1-to-1 chats & AI chats) and the integrated browser.
 * Supports titles, descriptions, favicons, thumbnails, media classification, and TTL caching.
 */
public final class LinkPreviewEngine {

    public enum PreviewStatus {
        LOADING,
        READY,
        UNAVAILABLE,
        INVALID
    }

    public static final class LinkPreviewResult {
        @NonNull public final PreviewStatus status;
        @NonNull public final String url;
        @NonNull public final String domain;
        @NonNull public final String title;
        @Nullable public final String description;
        @Nullable public final String imageUrl;
        @Nullable public final String faviconUrl;
        @NonNull public final MediaPreviewEngine.MediaKind mediaKind;

        public LinkPreviewResult(
                @NonNull PreviewStatus status,
                @NonNull String url,
                @NonNull String domain,
                @NonNull String title,
                @Nullable String description,
                @Nullable String imageUrl,
                @Nullable String faviconUrl,
                @NonNull MediaPreviewEngine.MediaKind mediaKind
        ) {
            this.status = status;
            this.url = url;
            this.domain = domain;
            this.title = title;
            this.description = description;
            this.imageUrl = imageUrl;
            this.faviconUrl = faviconUrl;
            this.mediaKind = mediaKind;
        }

        @NonNull
        public String toJson() {
            try {
                JSONObject o = new JSONObject();
                o.put("status", status.name());
                o.put("url", url);
                o.put("domain", domain);
                o.put("title", title);
                o.put("description", description == null ? JSONObject.NULL : description);
                o.put("imageUrl", imageUrl == null ? JSONObject.NULL : imageUrl);
                o.put("faviconUrl", faviconUrl == null ? JSONObject.NULL : faviconUrl);
                o.put("mediaKind", mediaKind.name());
                return o.toString();
            } catch (Exception ignored) {
                return "{}";
            }
        }

        @Nullable
        public static LinkPreviewResult fromJson(@Nullable String raw) {
            if (raw == null || raw.trim().isEmpty()) return null;
            try {
                JSONObject o = new JSONObject(raw);
                String url = o.optString("url", "");
                String domain = o.optString("domain", "");
                if (url.isEmpty() || domain.isEmpty() || !WebSecurityManager.isSafePublicHttpUrl(url)) return null;
                PreviewStatus status = PreviewStatus.valueOf(o.optString("status", PreviewStatus.READY.name()));
                MediaPreviewEngine.MediaKind kind = MediaPreviewEngine.MediaKind.valueOf(
                        o.optString("mediaKind", MediaPreviewEngine.MediaKind.WEBSITE.name())
                );
                String desc = o.isNull("description") ? null : o.optString("description", null);
                String img = o.isNull("imageUrl") ? null : o.optString("imageUrl", null);
                if (img != null && !WebSecurityManager.isSafePublicHttpUrl(img)) img = null;
                String fav = o.isNull("faviconUrl") ? null : o.optString("faviconUrl", null);
                if (fav != null && !WebSecurityManager.isSafePublicHttpUrl(fav)) fav = null;
                return new LinkPreviewResult(
                        status,
                        url,
                        domain,
                        o.optString("title", domain),
                        desc,
                        img,
                        fav,
                        kind
                );
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    public interface PreviewCallback {
        void onResult(@NonNull LinkPreviewResult result);
    }

    private static final String CACHE_NAMESPACE = "link_preview";
    private static final int MAX_HTML_BYTES = 160 * 1024;
    private static final int MAX_REDIRECTS = 3;

    private static final Pattern URL_EXTRACT_PATTERN = Pattern.compile(
            "(?i)\\b(https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+)"
    );
    private static final Pattern BARE_DOMAIN_PATTERN = Pattern.compile(
            "(?i)(?:^|[\\s(\\[\"'<])((?:www\\.)?[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\\.([a-z]{2,24})(?::\\d{2,5})?(?:/[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]*)?)"
    );
    private static final Set<String> NON_DOMAIN_FILE_EXTENSIONS = new HashSet<>(Arrays.asList(
            "txt", "pdf", "png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "ico",
            "mp3", "mp4", "wav", "ogg", "m4a", "mkv", "mov", "avi", "webm", "flac", "aac",
            "zip", "rar", "tar", "gz", "apk", "aab", "dex", "jar", "exe", "dll", "so",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "log", "md", "rtf",
            "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "env",
            "java", "kt", "kts", "py", "js", "ts", "jsx", "tsx", "css", "scss", "html", "htm",
            "cpp", "hpp", "swift", "rs", "rb", "php", "sql", "sh", "bat", "gradle", "properties"
    ));
    private static final Pattern TITLE_PATTERN = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern META_TAG_PATTERN = Pattern.compile("(?is)<meta\\s+([^>]+)>");
    private static final Pattern LINK_TAG_PATTERN = Pattern.compile("(?is)<link\\s+([^>]+)>");
    private static final Pattern ATTR_PATTERN = Pattern.compile(
            "(?is)([a-zA-Z0-9:_-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))"
    );

    private final WebCacheManager cacheManager;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public LinkPreviewEngine(@NonNull WebCacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    @NonNull
    public static List<String> extractUrls(@Nullable String text) {
        if (text == null || text.trim().isEmpty()) return new ArrayList<>();
        Set<String> found = new LinkedHashSet<>();
        Set<String> seenNormalizedKeys = new HashSet<>();

        // 1. Explicit http:// or https:// URLs
        Matcher matcher = URL_EXTRACT_PATTERN.matcher(text);
        while (matcher.find()) {
            String candidate = stripTrailingPunctuation(matcher.group(1));
            if (WebSecurityManager.isSafePublicHttpUrl(candidate)) {
                String key = normalizeDedupKey(candidate);
                if (seenNormalizedKeys.add(key)) {
                    found.add(candidate);
                }
            }
        }

        // 2. Bare domains (e.g., example.com, www.example.com, github.com/android)
        Matcher bareMatcher = BARE_DOMAIN_PATTERN.matcher(text);
        while (bareMatcher.find()) {
            int groupStart = bareMatcher.start(1);
            if (groupStart > 0) {
                char prev = text.charAt(groupStart - 1);
                // Reject emails (user@example.com), scheme paths, or embedded tokens.
                if (prev == '@' || prev == '/' || prev == ':') {
                    continue;
                }
            }
            String rawCandidate = stripTrailingPunctuation(bareMatcher.group(1));
            String tld = bareMatcher.group(2);
            if (rawCandidate.isEmpty() || tld == null) continue;
            if (NON_DOMAIN_FILE_EXTENSIONS.contains(tld.toLowerCase(Locale.US))
                    && !rawCandidate.contains("/")
                    && !rawCandidate.toLowerCase(Locale.US).startsWith("www.")) {
                continue;
            }
            String normalized = "https://" + rawCandidate;
            if (WebSecurityManager.isSafePublicHttpsUrl(normalized)) {
                String key = normalizeDedupKey(normalized);
                if (seenNormalizedKeys.add(key)) {
                    found.add(normalized);
                }
            }
        }
        return new ArrayList<>(found);
    }

    @NonNull
    private static String normalizeDedupKey(@NonNull String url) {
        String lower = url.toLowerCase(Locale.US).trim();
        if (lower.startsWith("https://")) lower = lower.substring(8);
        else if (lower.startsWith("http://")) lower = lower.substring(7);
        if (lower.startsWith("www.")) lower = lower.substring(4);
        while (lower.endsWith("/")) lower = lower.substring(0, lower.length() - 1);
        return lower;
    }

    @Nullable
    public static String firstSafeUrl(@Nullable String text) {
        List<String> urls = extractUrls(text);
        return urls.isEmpty() ? null : urls.get(0);
    }

    @Nullable
    public LinkPreviewResult getCached(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return null;
        return LinkPreviewResult.fromJson(cacheManager.get(CACHE_NAMESPACE, rawUrl.trim()));
    }

    public void fetchPreviewAsync(@Nullable Context context, @Nullable String rawUrl, @NonNull PreviewCallback callback) {
        if (!WebSecurityManager.isSafePublicHttpUrl(rawUrl)) {
            mainHandler.post(() -> callback.onResult(new LinkPreviewResult(
                    PreviewStatus.INVALID,
                    rawUrl == null ? "" : rawUrl.trim(),
                    "",
                    "Invalid link",
                    null,
                    null,
                    null,
                    MediaPreviewEngine.MediaKind.WEBSITE
            )));
            return;
        }
        final String cleanUrl = rawUrl.trim();
        LinkPreviewResult cached = getCached(cleanUrl);
        if (cached != null) {
            mainHandler.post(() -> callback.onResult(cached));
            return;
        }
        mainHandler.post(() -> callback.onResult(new LinkPreviewResult(
                PreviewStatus.LOADING,
                cleanUrl,
                WebSecurityManager.extractHost(cleanUrl),
                WebSecurityManager.extractHost(cleanUrl),
                null,
                null,
                null,
                MediaPreviewEngine.MediaKind.WEBSITE
        )));
        executor.execute(() -> {
            LinkPreviewResult result = fetchPreviewBlocking(cleanUrl);
            mainHandler.post(() -> callback.onResult(result));
        });
    }

    @NonNull
    public LinkPreviewResult fetchPreviewBlocking(@Nullable String rawUrl) {
        if (!WebSecurityManager.isSafePublicHttpUrl(rawUrl)) {
            return new LinkPreviewResult(
                    PreviewStatus.INVALID,
                    rawUrl == null ? "" : rawUrl.trim(),
                    "",
                    "Invalid link",
                    null,
                    null,
                    null,
                    MediaPreviewEngine.MediaKind.WEBSITE
            );
        }
        String url = rawUrl.trim();
        LinkPreviewResult cached = getCached(url);
        if (cached != null) return cached;

        MediaPreviewEngine.MediaDescriptor descriptor = MediaPreviewEngine.classify(url);
        MediaPreviewEngine.MediaKind kind = descriptor != null ? descriptor.kind : MediaPreviewEngine.MediaKind.WEBSITE;
        String domain = descriptor != null ? descriptor.domain : WebSecurityManager.extractHost(url);

        if (kind == MediaPreviewEngine.MediaKind.IMAGE) {
            LinkPreviewResult imgRes = new LinkPreviewResult(
                    PreviewStatus.READY,
                    url,
                    domain,
                    domain.isEmpty() ? "Image" : domain,
                    null,
                    url,
                    buildDefaultFaviconUrl(url),
                    MediaPreviewEngine.MediaKind.IMAGE
            );
            cacheManager.put(CACHE_NAMESPACE, url, imgRes.toJson());
            return imgRes;
        }
        if (kind == MediaPreviewEngine.MediaKind.AUDIO || kind == MediaPreviewEngine.MediaKind.VIDEO) {
            String fallbackTitle = kind == MediaPreviewEngine.MediaKind.VIDEO ? "Video • " + domain : "Audio • " + domain;
            LinkPreviewResult mediaRes = new LinkPreviewResult(
                    PreviewStatus.READY,
                    url,
                    domain,
                    fallbackTitle,
                    null,
                    null,
                    buildDefaultFaviconUrl(url),
                    kind
            );
            cacheManager.put(CACHE_NAMESPACE, url, mediaRes.toJson());
            return mediaRes;
        }

        String html = fetchHtmlWithSafeRedirects(url);
        if (html == null || html.trim().isEmpty()) {
            String thumb = descriptor != null ? descriptor.suggestedThumbnailUrl : null;
            return new LinkPreviewResult(
                    thumb != null ? PreviewStatus.READY : PreviewStatus.UNAVAILABLE,
                    url,
                    domain,
                    kind == MediaPreviewEngine.MediaKind.YOUTUBE ? "YouTube Video" : domain,
                    null,
                    thumb,
                    buildDefaultFaviconUrl(url),
                    kind
            );
        }

        LinkPreviewResult parsed = parseHtmlMetadata(url, html, kind, descriptor != null ? descriptor.suggestedThumbnailUrl : null);
        cacheManager.put(CACHE_NAMESPACE, url, parsed.toJson());
        return parsed;
    }

    @VisibleForTesting
    @NonNull
    public static LinkPreviewResult parseHtmlMetadata(
            @NonNull String url,
            @NonNull String html,
            @NonNull MediaPreviewEngine.MediaKind kind,
            @Nullable String fallbackThumbnail
    ) {
        String domain = WebSecurityManager.extractHost(url);
        String ogTitle = null;
        String ogDesc = null;
        String ogImage = null;
        String ogSite = null;
        String twitterTitle = null;
        String twitterDesc = null;
        String twitterImage = null;
        String metaDesc = null;
        String favicon = null;

        Matcher metaMatcher = META_TAG_PATTERN.matcher(html);
        while (metaMatcher.find()) {
            String attrs = metaMatcher.group(1);
            String key = extractAttr(attrs, "property");
            if (key == null) key = extractAttr(attrs, "name");
            String content = extractAttr(attrs, "content");
            if (key == null || content == null || content.trim().isEmpty()) continue;
            String lk = key.toLowerCase(Locale.US);
            String clean = decodeEntities(content.trim());
            switch (lk) {
                case "og:title": ogTitle = clean; break;
                case "og:description": ogDesc = clean; break;
                case "og:image": ogImage = resolveSafeRelative(url, clean); break;
                case "og:site_name": ogSite = clean; break;
                case "twitter:title": twitterTitle = clean; break;
                case "twitter:description": twitterDesc = clean; break;
                case "twitter:image": twitterImage = resolveSafeRelative(url, clean); break;
                case "description": metaDesc = clean; break;
                default: break;
            }
        }

        Matcher linkMatcher = LINK_TAG_PATTERN.matcher(html);
        while (linkMatcher.find()) {
            String attrs = linkMatcher.group(1);
            String rel = extractAttr(attrs, "rel");
            String href = extractAttr(attrs, "href");
            if (rel == null || href == null) continue;
            String lr = rel.toLowerCase(Locale.US);
            if (lr.contains("icon") || lr.contains("apple-touch-icon")) {
                String resolved = resolveSafeRelative(url, href.trim());
                if (resolved != null) {
                    favicon = resolved;
                    break;
                }
            }
        }

        String titleTag = null;
        Matcher titleMatcher = TITLE_PATTERN.matcher(html);
        if (titleMatcher.find()) {
            titleTag = decodeEntities(titleMatcher.group(1).replaceAll("\\s+", " ").trim());
        }

        String resolvedTitle = firstNonBlank(ogTitle, twitterTitle, titleTag, ogSite, domain);
        String resolvedDesc = firstNonBlankNullable(ogDesc, twitterDesc, metaDesc);
        String resolvedImg = firstNonBlankNullable(ogImage, twitterImage, fallbackThumbnail);
        String resolvedFav = favicon != null ? favicon : buildDefaultFaviconUrl(url);

        if (resolvedTitle.length() > 140) {
            resolvedTitle = resolvedTitle.substring(0, 137).trim() + "…";
        }
        String resolvedDomain = ogSite != null && !ogSite.trim().isEmpty() ? ogSite.trim() : domain;
        if (resolvedDomain.length() > 80) {
            resolvedDomain = resolvedDomain.substring(0, 77).trim() + "…";
        }
        if (resolvedDesc != null && resolvedDesc.length() > 180) {
            resolvedDesc = resolvedDesc.substring(0, 177).trim() + "…";
        }
        return new LinkPreviewResult(
                PreviewStatus.READY,
                url,
                resolvedDomain,
                resolvedTitle,
                resolvedDesc,
                resolvedImg,
                resolvedFav,
                kind
        );
    }

    @Nullable
    private String fetchHtmlWithSafeRedirects(@NonNull String startUrl) {
        OkHttpClient client = AIHttpClient.getClient();
        String current = startUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!WebSecurityManager.isSafePublicHttpUrl(current)) return null;
            Request req = new Request.Builder()
                    .url(current)
                    .header("User-Agent", "OpenChat-WebPreview/1.0")
                    .header("Accept", "text/html,application/xhtml+xml")
                    .get()
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isRedirect()) {
                    String location = resp.header("Location");
                    if (location == null || location.trim().isEmpty()) return null;
                    String next = resolveSafeRelative(current, location.trim());
                    if (next == null) return null;
                    current = next;
                    continue;
                }
                if (!resp.isSuccessful()) return null;
                String ct = resp.header("Content-Type", "");
                if (ct != null && !ct.toLowerCase(Locale.US).contains("html") && !ct.toLowerCase(Locale.US).contains("xml")) {
                    return null;
                }
                ResponseBody body = resp.body();
                if (body == null) return null;
                return readBoundedString(body.byteStream(), MAX_HTML_BYTES);
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    @NonNull
    private static String readBoundedString(@NonNull InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16384));
        byte[] buf = new byte[4096];
        int total = 0;
        int read;
        while ((read = is.read(buf)) != -1 && total < maxBytes) {
            int toWrite = Math.min(read, maxBytes - total);
            out.write(buf, 0, toWrite);
            total += toWrite;
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    @Nullable
    private static String resolveSafeRelative(@NonNull String baseUrl, @NonNull String ref) {
        try {
            URI base = URI.create(baseUrl);
            URI resolved = base.resolve(ref);
            String str = resolved.toString();
            return WebSecurityManager.isSafePublicHttpUrl(str) ? str : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static String buildDefaultFaviconUrl(@NonNull String url) {
        String host = WebSecurityManager.extractHost(url);
        if (host.isEmpty()) return null;
        return "https://" + host + "/favicon.ico";
    }

    @Nullable
    private static String extractAttr(@NonNull String attrs, @NonNull String targetName) {
        Matcher m = ATTR_PATTERN.matcher(attrs);
        while (m.find()) {
            if (targetName.equalsIgnoreCase(m.group(1))) {
                if (m.group(2) != null) return m.group(2);
                if (m.group(3) != null) return m.group(3);
                if (m.group(4) != null) return m.group(4);
            }
        }
        return null;
    }

    @NonNull
    private static String stripTrailingPunctuation(@NonNull String raw) {
        String s = raw.trim();
        while (!s.isEmpty()) {
            char last = s.charAt(s.length() - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':' || last == '!' || last == '?' || last == ')' || last == ']' || last == '>') {
                s = s.substring(0, s.length() - 1);
            } else {
                break;
            }
        }
        return s;
    }

    @NonNull
    private static String decodeEntities(@NonNull String s) {
        return s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
                .trim();
    }

    @NonNull
    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.trim().isEmpty()) return c.trim();
        }
        return "Link";
    }

    @Nullable
    private static String firstNonBlankNullable(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.trim().isEmpty()) return c.trim();
        }
        return null;
    }
}
