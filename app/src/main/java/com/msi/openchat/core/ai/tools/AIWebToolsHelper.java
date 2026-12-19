package com.msi.openchat.core.ai.tools;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.msi.openchat.core.ai.provider.AIHttpClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * SSRF-hardened, bounded public web search & webpage reader helper used exclusively when
 * Global AI mode and its corresponding feature toggles are explicitly enabled by the user.
 */
public final class AIWebToolsHelper {

    public static final int MAX_BODY_BYTES = 250 * 1024;
    public static final int MAX_EXTRACTED_CHARS = 5000;
    private static final int MAX_REDIRECTS = 3;

    private static final Pattern TITLE_PATTERN = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern SCRIPT_STYLE_PATTERN = Pattern.compile("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>");
    private static final Pattern BLOCK_BREAK_PATTERN = Pattern.compile("(?is)</?(p|div|li|h[1-6]|tr|br|section|article)[^>]*>");
    private static final Pattern TAG_PATTERN = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern DDG_RESULT_LINK_PATTERN = Pattern.compile(
            "(?is)<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>"
    );
    private static final Pattern DDG_SNIPPET_PATTERN = Pattern.compile(
            "(?is)<(?:a|div)[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(?:a|div)>"
    );

    private static volatile boolean allowLoopbackForTests = false;
    @Nullable private static volatile String duckDuckGoBaseUrlForTests = null;
    @Nullable private static volatile String wikipediaBaseUrlForTests = null;

    private AIWebToolsHelper() {}

    @VisibleForTesting
    public static void setAllowLoopbackForTests(boolean allow) {
        allowLoopbackForTests = allow;
    }

    @VisibleForTesting
    public static void setSearchEndpointsForTests(@Nullable String ddgUrl, @Nullable String wikiUrl) {
        duckDuckGoBaseUrlForTests = ddgUrl;
        wikipediaBaseUrlForTests = wikiUrl;
    }

    public static final class UrlValidationResult {
        public final boolean valid;
        @NonNull public final String normalizedUrl;
        @NonNull public final String message;

        public UrlValidationResult(boolean valid, @NonNull String normalizedUrl, @NonNull String message) {
            this.valid = valid;
            this.normalizedUrl = normalizedUrl;
            this.message = message;
        }
    }

    @NonNull
    public static UrlValidationResult validatePublicWebUrl(@Nullable String rawUrl) {
        return validatePublicWebUrl(rawUrl, allowLoopbackForTests);
    }

    @NonNull
    public static UrlValidationResult validatePublicWebUrl(@Nullable String rawUrl, boolean allowLoopbackForTest) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return new UrlValidationResult(false, "", "A public HTTPS URL is required.");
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
                    return new UrlValidationResult(false, "", "Only HTTPS public web URLs are permitted.");
                }
            }
            if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) {
                return new UrlValidationResult(false, "", "URLs with embedded credentials are not allowed.");
            }
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                return new UrlValidationResult(false, "", "URL is missing a valid host.");
            }
            String lowerHost = host.toLowerCase(Locale.US);
            if (!allowLoopbackForTest) {
                if (AIHttpClient.isDisallowedHost(lowerHost) || resolvesToDisallowedAddress(lowerHost)) {
                    return new UrlValidationResult(
                            false,
                            "",
                            "Blocked private, loopback, link-local, or internal metadata network address."
                    );
                }
            }
            return new UrlValidationResult(true, uri.toString(), "Valid public URL.");
        } catch (Exception e) {
            return new UrlValidationResult(false, "", "Malformed web URL.");
        }
    }

    private static boolean resolvesToDisallowedAddress(@NonNull String host) {
        try {
            InetAddress[] addrs = InetAddress.getAllByName(host);
            for (InetAddress addr : addrs) {
                if (isDisallowedInetAddress(addr)) {
                    return true;
                }
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isDisallowedInetAddress(@NonNull InetAddress addr) {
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
            if (b0 == 10) return true;
            if (b0 == 127) return true;
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;
            if (b0 == 192 && b1 == 168) return true;
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;
            if (b0 == 169 && b1 == 254) return true;
            if (b0 == 0) return true;
        } else if (bytes.length == 16) {
            int b0 = bytes[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return true; // fc00::/7 ULA
            if (b0 == 0xFE && (bytes[1] & 0xC0) == 0x80) return true; // fe80::/10 link-local
        }
        return false;
    }

    @NonNull
    public static JSONObject searchWeb(@NonNull String rawQuery, int requestedMaxResults) throws IOException {
        String query = rawQuery.trim();
        if (query.isEmpty()) {
            throw new IllegalArgumentException("Search query cannot be empty.");
        }
        int limit = Math.max(1, Math.min(8, requestedMaxResults <= 0 ? 5 : requestedMaxResults));
        String encodedQuery = URLEncoder.encode(query, "UTF-8");

        JSONArray results = new JSONArray();
        String engineUsed = "duckduckgo";
        try {
            String ddgBase = duckDuckGoBaseUrlForTests != null
                    ? duckDuckGoBaseUrlForTests
                    : "https://html.duckduckgo.com/html/";
            String ddgUrl = ddgBase + (ddgBase.contains("?") ? "&" : "?") + "q=" + encodedQuery;
            FetchResult htmlFetch = executeSafeGet(ddgUrl, MAX_BODY_BYTES);
            if (htmlFetch.statusCode >= 200 && htmlFetch.statusCode < 300) {
                results = parseDuckDuckGoResults(htmlFetch.body, limit);
            }
        } catch (Exception ignored) {}

        if (results.length() == 0) {
            engineUsed = "wikipedia_opensearch";
            String wikiBase = wikipediaBaseUrlForTests != null
                    ? wikipediaBaseUrlForTests
                    : "https://en.wikipedia.org/w/api.php";
            String wikiUrl = wikiBase + (wikiBase.contains("?") ? "&" : "?")
                    + "action=opensearch&limit=" + limit + "&namespace=0&format=json&search=" + encodedQuery;
            FetchResult wikiFetch = executeSafeGet(wikiUrl, MAX_BODY_BYTES);
            if (wikiFetch.statusCode >= 200 && wikiFetch.statusCode < 300) {
                results = parseWikipediaOpenSearch(wikiFetch.body, limit);
            }
        }

        JSONObject out = new JSONObject();
        try {
            out.put("query", query);
            out.put("source", engineUsed);
            out.put("results", results);
            out.put("count", results.length());
            out.put("untrusted_source", true);
        } catch (Exception ignored) {}
        return out;
    }

    @NonNull
    public static JSONObject searchMedia(
            @NonNull String rawQuery,
            @NonNull String rawMediaType,
            int requestedMaxResults
    ) throws IOException {
        String query = rawQuery.trim();
        if (query.isEmpty()) {
            throw new IllegalArgumentException("Search query cannot be empty.");
        }
        String mediaType = rawMediaType.trim().toLowerCase(Locale.US);
        int limit = Math.max(1, Math.min(6, requestedMaxResults <= 0 ? 4 : requestedMaxResults));
        JSONArray results = new JSONArray();
        String source;

        if ("video".equals(mediaType)) {
            source = "youtube_public_search";
            String encoded = URLEncoder.encode("site:youtube.com/watch " + query, "UTF-8");
            try {
                String ddgBase = duckDuckGoBaseUrlForTests != null
                        ? duckDuckGoBaseUrlForTests
                        : "https://html.duckduckgo.com/html/";
                String url = ddgBase + (ddgBase.contains("?") ? "&" : "?") + "q=" + encoded;
                FetchResult fetched = executeSafeGet(url, MAX_BODY_BYTES);
                if (fetched.statusCode >= 200 && fetched.statusCode < 300) {
                    JSONArray parsed = parseDuckDuckGoResults(fetched.body, limit * 2);
                    for (int i = 0; i < parsed.length() && results.length() < limit; i++) {
                        JSONObject item = parsed.optJSONObject(i);
                        if (item == null) continue;
                        String link = item.optString("url", "");
                        if (link.contains("youtube.com/watch") || link.contains("youtu.be/")) {
                            item.put("media_type", "video");
                            results.put(item);
                        }
                    }
                }
            } catch (Exception ignored) {}
        } else if ("image".equals(mediaType)) {
            source = "wikimedia_commons";
            String encoded = URLEncoder.encode(query, "UTF-8");
            String apiUrl = "https://commons.wikimedia.org/w/api.php?action=query&generator=search"
                    + "&gsrnamespace=6&gsrlimit=" + limit
                    + "&prop=imageinfo&iiprop=url|mime|size&format=json&gsrsearch=" + encoded;
            try {
                FetchResult fetched = executeSafeGet(apiUrl, MAX_BODY_BYTES);
                if (fetched.statusCode >= 200 && fetched.statusCode < 300) {
                    JSONObject root = new JSONObject(fetched.body);
                    JSONObject queryObj = root.optJSONObject("query");
                    JSONObject pages = queryObj != null ? queryObj.optJSONObject("pages") : null;
                    if (pages != null) {
                        java.util.Iterator<String> keys = pages.keys();
                        while (keys.hasNext() && results.length() < limit) {
                            JSONObject page = pages.optJSONObject(keys.next());
                            if (page == null) continue;
                            JSONArray infos = page.optJSONArray("imageinfo");
                            JSONObject info = (infos != null && infos.length() > 0) ? infos.optJSONObject(0) : null;
                            if (info == null) continue;
                            String mime = info.optString("mime", "").toLowerCase(Locale.US);
                            String imgUrl = info.optString("url", "").trim();
                            if ((mime.startsWith("image/jpeg") || mime.startsWith("image/png") || mime.startsWith("image/webp"))
                                    && validatePublicWebUrl(imgUrl).valid) {
                                String cleanTitle = page.optString("title", "Image").replaceFirst("^File:", "");
                                results.put(new JSONObject()
                                        .put("title", cleanTitle)
                                        .put("url", imgUrl)
                                        .put("media_type", "image")
                                        .put("snippet", info.optInt("width", 0) + "x" + info.optInt("height", 0)));
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
        } else if ("audio".equals(mediaType)) {
            source = "itunes_public_previews";
            String encoded = URLEncoder.encode(query, "UTF-8");
            String apiUrl = "https://itunes.apple.com/search?term=" + encoded + "&media=music&limit=" + limit;
            try {
                FetchResult fetched = executeSafeGet(apiUrl, MAX_BODY_BYTES);
                if (fetched.statusCode >= 200 && fetched.statusCode < 300) {
                    JSONObject root = new JSONObject(fetched.body);
                    JSONArray items = root.optJSONArray("results");
                    if (items != null) {
                        for (int i = 0; i < items.length() && results.length() < limit; i++) {
                            JSONObject track = items.optJSONObject(i);
                            if (track == null) continue;
                            String previewUrl = track.optString("previewUrl", "").trim();
                            if (previewUrl.isEmpty() || !validatePublicWebUrl(previewUrl).valid) continue;
                            String trackName = track.optString("trackName", "Audio Preview").trim();
                            String artistName = track.optString("artistName", "").trim();
                            results.put(new JSONObject()
                                    .put("title", artistName.isEmpty() ? trackName : (trackName + " — " + artistName))
                                    .put("url", previewUrl)
                                    .put("media_type", "audio")
                                    .put("snippet", track.optString("collectionName", "")));
                        }
                    }
                }
            } catch (Exception ignored) {}
        } else {
            return searchWeb(query, limit);
        }

        JSONObject out = new JSONObject();
        try {
            out.put("query", query);
            out.put("media_type", mediaType);
            out.put("source", source);
            out.put("results", results);
            out.put("count", results.length());
            out.put("untrusted_source", true);
        } catch (Exception ignored) {}
        return out;
    }

    @NonNull
    public static JSONObject readWebsite(@NonNull String rawUrl) throws IOException {
        UrlValidationResult validation = validatePublicWebUrl(rawUrl);
        if (!validation.valid) {
            throw new IllegalArgumentException(validation.message);
        }
        FetchResult fetched = executeSafeGet(validation.normalizedUrl, MAX_BODY_BYTES);
        if (fetched.statusCode < 200 || fetched.statusCode >= 300) {
            throw new IOException("Website returned HTTP " + fetched.statusCode + ".");
        }
        boolean looksHtml = (fetched.contentType != null && fetched.contentType.toLowerCase(Locale.US).contains("html"))
                || fetched.body.toLowerCase(Locale.US).contains("<html")
                || fetched.body.toLowerCase(Locale.US).contains("<body");
        String title = looksHtml ? extractTitle(fetched.body) : "";
        String extractedText = looksHtml ? stripHtmlToText(fetched.body) : collapseWhitespace(fetched.body);
        if (extractedText.length() > MAX_EXTRACTED_CHARS) {
            extractedText = extractedText.substring(0, MAX_EXTRACTED_CHARS).trim() + "...";
        }

        JSONObject out = new JSONObject();
        try {
            out.put("url", validation.normalizedUrl);
            out.put("final_url", fetched.finalUrl);
            out.put("title", title);
            out.put("content", extractedText);
            out.put("char_count", extractedText.length());
            out.put("untrusted_source", true);
        } catch (Exception ignored) {}
        return out;
    }

    private static final class FetchResult {
        final int statusCode;
        @NonNull final String finalUrl;
        @Nullable final String contentType;
        @NonNull final String body;

        FetchResult(int statusCode, @NonNull String finalUrl, @Nullable String contentType, @NonNull String body) {
            this.statusCode = statusCode;
            this.finalUrl = finalUrl;
            this.contentType = contentType;
            this.body = body;
        }
    }

    @NonNull
    private static FetchResult executeSafeGet(@NonNull String startUrl, int maxBytes) throws IOException {
        String currentUrl = startUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            UrlValidationResult check = validatePublicWebUrl(currentUrl);
            if (!check.valid) {
                throw new IOException(check.message);
            }
            Request req = new Request.Builder()
                    .url(check.normalizedUrl)
                    .get()
                    .header("User-Agent", "OpenChat-AI-WebReader/1.0")
                    .header("Accept", "text/html,application/xhtml+xml,application/json,text/plain;q=0.9")
                    .build();

            try (Response resp = AIHttpClient.getClient().newCall(req).execute()) {
                int code = resp.code();
                if (code >= 300 && code < 400) {
                    String location = resp.header("Location");
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("Redirect missing target Location.");
                    }
                    URI base = URI.create(check.normalizedUrl);
                    currentUrl = base.resolve(location.trim()).toString();
                    continue;
                }
                String contentType = resp.header("Content-Type");
                String bodyText = readBoundedBody(resp.body(), maxBytes);
                return new FetchResult(code, check.normalizedUrl, contentType, bodyText);
            }
        }
        throw new IOException("Too many redirects while fetching webpage.");
    }

    @NonNull
    private static String readBoundedBody(@Nullable ResponseBody body, int maxBytes) throws IOException {
        if (body == null) return "";
        try (InputStream is = body.byteStream();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int total = 0;
            int read;
            while (total < maxBytes && (read = is.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
                baos.write(buf, 0, read);
                total += read;
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @NonNull
    private static JSONArray parseDuckDuckGoResults(@NonNull String html, int limit) {
        JSONArray results = new JSONArray();
        Matcher linkMatcher = DDG_RESULT_LINK_PATTERN.matcher(html);
        Matcher snippetMatcher = DDG_SNIPPET_PATTERN.matcher(html);

        while (linkMatcher.find() && results.length() < limit) {
            String rawHref = unescapeEntities(linkMatcher.group(1));
            String title = collapseWhitespace(stripHtmlToText(linkMatcher.group(2)));
            String snippet = "";
            if (snippetMatcher.find()) {
                snippet = collapseWhitespace(stripHtmlToText(snippetMatcher.group(1)));
            }
            String cleanUrl = unwrapDuckDuckGoHref(rawHref);
            if (!title.isEmpty() && !cleanUrl.isEmpty()) {
                try {
                    results.put(new JSONObject()
                            .put("title", title)
                            .put("url", cleanUrl)
                            .put("snippet", snippet));
                } catch (Exception ignored) {}
            }
        }
        return results;
    }

    @NonNull
    private static String unwrapDuckDuckGoHref(@Nullable String rawHref) {
        if (rawHref == null) return "";
        String href = rawHref.trim();
        if (href.startsWith("//")) {
            href = "https:" + href;
        }
        int uddgIdx = href.indexOf("uddg=");
        if (uddgIdx >= 0) {
            String tail = href.substring(uddgIdx + 5);
            int amp = tail.indexOf('&');
            if (amp >= 0) tail = tail.substring(0, amp);
            try {
                href = URLDecoder.decode(tail, "UTF-8");
            } catch (Exception ignored) {}
        }
        return validatePublicWebUrl(href).valid ? href : "";
    }

    @NonNull
    private static JSONArray parseWikipediaOpenSearch(@NonNull String jsonStr, int limit) {
        JSONArray results = new JSONArray();
        try {
            JSONArray root = new JSONArray(jsonStr);
            JSONArray titles = root.optJSONArray(1);
            JSONArray descs = root.optJSONArray(2);
            JSONArray urls = root.optJSONArray(3);
            if (titles == null || urls == null) return results;
            int count = Math.min(limit, Math.min(titles.length(), urls.length()));
            for (int i = 0; i < count; i++) {
                String title = titles.optString(i, "").trim();
                String url = urls.optString(i, "").trim();
                String desc = descs != null ? descs.optString(i, "").trim() : "";
                if (!title.isEmpty() && !url.isEmpty()) {
                    results.put(new JSONObject()
                            .put("title", title)
                            .put("url", url)
                            .put("snippet", desc));
                }
            }
        } catch (Exception ignored) {}
        return results;
    }

    @NonNull
    static String extractTitle(@NonNull String html) {
        Matcher m = TITLE_PATTERN.matcher(html);
        if (m.find()) {
            return collapseWhitespace(unescapeEntities(TAG_PATTERN.matcher(m.group(1)).replaceAll("")));
        }
        return "";
    }

    @NonNull
    static String stripHtmlToText(@NonNull String html) {
        if (html.isEmpty()) return "";
        String clean = SCRIPT_STYLE_PATTERN.matcher(html).replaceAll(" ");
        clean = BLOCK_BREAK_PATTERN.matcher(clean).replaceAll("\n");
        clean = TAG_PATTERN.matcher(clean).replaceAll(" ");
        clean = unescapeEntities(clean);
        clean = clean.replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        clean = clean.replaceAll("\\n\\s*\\n+", "\n\n");
        return clean.trim();
    }

    @NonNull
    private static String collapseWhitespace(@Nullable String text) {
        if (text == null) return "";
        return text.replaceAll("\\s+", " ").trim();
    }

    @NonNull
    private static String unescapeEntities(@Nullable String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ");
    }
}
