package com.msi.openchat.core.web;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.tools.AISearchIntentResolver;
import com.msi.openchat.core.ai.tools.AIWebToolsHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Unified real-time web, news, video, image, and audio search & webpage extraction manager.
 * Delegates live network calls to OpenChat's existing SSRF-hardened AIWebToolsHelper —
 * never fabricates or simulates search results.
 */
public final class WebSearchManager {

    public static final class SearchSourceItem {
        @NonNull public final String title;
        @NonNull public final String url;
        @NonNull public final String domain;
        @NonNull public final String snippet;
        @NonNull public final String sourceType;
        @Nullable public final String thumbnailUrl;

        public SearchSourceItem(
                @NonNull String title,
                @NonNull String url,
                @NonNull String domain,
                @NonNull String snippet,
                @NonNull String sourceType,
                @Nullable String thumbnailUrl
        ) {
            this.title = title;
            this.url = url;
            this.domain = domain;
            this.snippet = snippet;
            this.sourceType = sourceType;
            this.thumbnailUrl = thumbnailUrl;
        }
    }

    private final WebCacheManager cacheManager;

    public WebSearchManager(@NonNull WebCacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    @NonNull
    public List<SearchSourceItem> extractSourcesFromBundle(@Nullable JSONObject bundle) {
        List<SearchSourceItem> out = new ArrayList<>();
        if (bundle == null) return out;
        addArray(out, bundle.optJSONArray("videos"), "video");
        addArray(out, bundle.optJSONArray("news"), "news");
        addArray(out, bundle.optJSONArray("web"), "web");
        addArray(out, bundle.optJSONArray("images"), "image");
        addArray(out, bundle.optJSONArray("audio"), "audio");
        return out;
    }

    private void addArray(
            @NonNull List<SearchSourceItem> out,
            @Nullable JSONArray arr,
            @NonNull String defaultType
    ) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String url = o.optString("url", o.optString("link", "")).trim();
            if (!WebSecurityManager.isSafePublicHttpUrl(url)) continue;
            String title = o.optString("title", o.optString("name", "")).trim();
            String domain = WebSecurityManager.extractHost(url);
            if (title.isEmpty()) title = domain;
            String snippet = o.optString("snippet", o.optString("description", "")).trim();
            String thumb = o.optString("thumbnail", o.optString("imageUrl", "")).trim();
            if (thumb.isEmpty()) {
                MediaPreviewEngine.MediaDescriptor desc = MediaPreviewEngine.classify(url);
                if (desc != null && desc.suggestedThumbnailUrl != null) {
                    thumb = desc.suggestedThumbnailUrl;
                }
            }
            if (!thumb.isEmpty() && !WebSecurityManager.isSafePublicHttpUrl(thumb)) {
                thumb = "";
            }
            out.add(new SearchSourceItem(
                    title,
                    url,
                    domain,
                    snippet,
                    o.optString("type", defaultType),
                    thumb.isEmpty() ? null : thumb
            ));
        }
    }

    @Nullable
    public JSONObject runGlobalSearch(
            @NonNull AISearchIntentResolver.SearchPlan plan,
            boolean allowWeb,
            boolean allowVideo,
            boolean allowImage,
            boolean allowAudio,
            int maxPerCategory
    ) {
        String cacheKey = plan.getDistilledQuery() + "|" + allowWeb + allowVideo + allowImage + allowAudio + "|" + maxPerCategory;
        String cached = cacheManager.get("search", cacheKey);
        if (cached != null) {
            try {
                return new JSONObject(cached);
            } catch (Exception ignored) {}
        }
        JSONObject bundle = AIWebToolsHelper.runSmartGlobalSearch(
                plan,
                allowWeb,
                allowVideo,
                allowImage,
                allowAudio,
                maxPerCategory
        );
        if (bundle != null && bundle.optInt("count", 0) > 0) {
            cacheManager.put("search", cacheKey, bundle.toString());
        }
        return bundle;
    }

    @NonNull
    public JSONObject fetchWebpageText(@NonNull String rawUrl) {
        if (!WebSecurityManager.isSafePublicHttpsUrl(rawUrl)) {
            try {
                return new JSONObject()
                        .put("ok", false)
                        .put("error", "Only public HTTPS webpages can be read.");
            } catch (Exception ignored) {
                return new JSONObject();
            }
        }
        try {
            return AIWebToolsHelper.readWebsite(rawUrl);
        } catch (Exception e) {
            try {
                return new JSONObject()
                        .put("ok", false)
                        .put("error", e.getMessage() != null ? e.getMessage() : "Could not read webpage.");
            } catch (Exception ignored) {
                return new JSONObject();
            }
        }
    }
}
