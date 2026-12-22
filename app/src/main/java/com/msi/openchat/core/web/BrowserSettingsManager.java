package com.msi.openchat.core.web;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Persistent preferences manager for OpenChat's integrated browser, search providers,
 * privacy controls, and universal link/media preview toggles.
 */
public final class BrowserSettingsManager {

    private static final String PREFS_NAME = "openchat_browser_settings";

    private static final String KEY_SEARCH_ENGINE = "search_engine";
    private static final String KEY_CUSTOM_SEARCH_TEMPLATE = "custom_search_template";
    private static final String KEY_HOMEPAGE = "homepage_url";
    private static final String KEY_JS_ENABLED = "js_enabled";
    private static final String KEY_DESKTOP_DEFAULT = "desktop_mode_default";
    private static final String KEY_SAFE_BROWSING = "safe_browsing";
    private static final String KEY_BLOCK_POPUPS = "block_popups";
    private static final String KEY_COOKIES_ENABLED = "cookies_enabled";
    private static final String KEY_THIRD_PARTY_COOKIES = "third_party_cookies";
    private static final String KEY_OPEN_LINKS_IN_APP = "open_links_in_app";
    private static final String KEY_LINK_PREVIEWS = "link_previews_enabled";
    private static final String KEY_MEDIA_PREVIEWS = "media_previews_enabled";
    private static final String KEY_CONFIRM_DOWNLOADS = "confirm_downloads";
    private static final String KEY_DO_NOT_TRACK = "do_not_track";
    private static final String KEY_CLEAR_ON_EXIT = "clear_cache_on_exit";
    private static final String KEY_USE_CUSTOM_TABS = "use_custom_tabs";
    private static final String KEY_HW_ACCEL = "hardware_acceleration_enabled";

    public static final String DEFAULT_HOMEPAGE = "https://www.google.com/";

    public enum SearchEngine {
        GOOGLE("Google", "https://www.google.com/search?q=%s"),
        DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        BING("Bing", "https://www.bing.com/search?q=%s"),
        BRAVE("Brave Search", "https://search.brave.com/search?q=%s"),
        YAHOO("Yahoo", "https://search.yahoo.com/search?p=%s"),
        WIKIPEDIA("Wikipedia", "https://en.wikipedia.org/wiki/Special:Search?search=%s");

        @NonNull public final String displayName;
        @NonNull public final String queryTemplate;

        SearchEngine(@NonNull String displayName, @NonNull String queryTemplate) {
            this.displayName = displayName;
            this.queryTemplate = queryTemplate;
        }

        @NonNull
        public static SearchEngine fromName(@Nullable String raw) {
            if (raw != null) {
                for (SearchEngine e : values()) {
                    if (e.name().equalsIgnoreCase(raw.trim())) {
                        return e;
                    }
                }
            }
            return GOOGLE;
        }

        @NonNull
        public static List<SearchEngine> all() {
            return Collections.unmodifiableList(Arrays.asList(values()));
        }
    }

    private final SharedPreferences prefs;

    public BrowserSettingsManager(@NonNull Context context) {
        Context app = context.getApplicationContext();
        this.prefs = (app != null ? app : context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @NonNull
    public SearchEngine getSearchEngine() {
        return SearchEngine.fromName(prefs.getString(KEY_SEARCH_ENGINE, SearchEngine.GOOGLE.name()));
    }

    public void setSearchEngine(@NonNull SearchEngine engine) {
        prefs.edit().putString(KEY_SEARCH_ENGINE, engine.name()).apply();
    }

    @NonNull
    public String getCustomSearchTemplate() {
        String raw = prefs.getString(KEY_CUSTOM_SEARCH_TEMPLATE, "").trim();
        if (raw.isEmpty() || !raw.contains("%s")) return "";
        return WebSecurityManager.isSafePublicHttpsUrl(raw.replace("%s", "test")) ? raw : "";
    }

    public void setCustomSearchTemplate(@Nullable String template) {
        if (template == null || template.trim().isEmpty()) {
            prefs.edit().remove(KEY_CUSTOM_SEARCH_TEMPLATE).apply();
            return;
        }
        String trimmed = template.trim();
        if (trimmed.contains("%s") && WebSecurityManager.isSafePublicHttpsUrl(trimmed.replace("%s", "test"))) {
            prefs.edit().putString(KEY_CUSTOM_SEARCH_TEMPLATE, trimmed).apply();
        }
    }

    @NonNull
    public String buildSearchUrl(@Nullable String query) {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return getHomepageUrl();
        try {
            String encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name());
            String custom = getCustomSearchTemplate();
            if (!custom.isEmpty() && custom.contains("%s")) {
                return custom.replace("%s", encoded);
            }
            return getSearchEngine().queryTemplate.replace("%s", encoded);
        } catch (Exception ignored) {
            return DEFAULT_HOMEPAGE;
        }
    }

    @NonNull
    public String getHomepageUrl() {
        String raw = prefs.getString(KEY_HOMEPAGE, DEFAULT_HOMEPAGE);
        return WebSecurityManager.isSafePublicHttpsUrl(raw) ? raw : DEFAULT_HOMEPAGE;
    }

    public void setHomepageUrl(@Nullable String url) {
        if (url == null || url.trim().isEmpty()) {
            prefs.edit().putString(KEY_HOMEPAGE, DEFAULT_HOMEPAGE).apply();
            return;
        }
        String candidate = url.trim();
        if (!candidate.startsWith("https://")) {
            candidate = candidate.startsWith("http://")
                    ? "https://" + candidate.substring("http://".length())
                    : "https://" + candidate;
        }
        if (WebSecurityManager.isSafePublicHttpsUrl(candidate)) {
            prefs.edit().putString(KEY_HOMEPAGE, candidate).apply();
        }
    }

    public boolean isJavaScriptEnabled() {
        return prefs.getBoolean(KEY_JS_ENABLED, true);
    }

    public void setJavaScriptEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_JS_ENABLED, enabled).apply();
    }

    public boolean isDesktopModeDefault() {
        return prefs.getBoolean(KEY_DESKTOP_DEFAULT, false);
    }

    public void setDesktopModeDefault(boolean enabled) {
        prefs.edit().putBoolean(KEY_DESKTOP_DEFAULT, enabled).apply();
    }

    public boolean isSafeBrowsingEnabled() {
        return prefs.getBoolean(KEY_SAFE_BROWSING, true);
    }

    public void setSafeBrowsingEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SAFE_BROWSING, enabled).apply();
    }

    public boolean isBlockPopupsEnabled() {
        return prefs.getBoolean(KEY_BLOCK_POPUPS, true);
    }

    public void setBlockPopupsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_BLOCK_POPUPS, enabled).apply();
    }

    public boolean isCookiesEnabled() {
        return prefs.getBoolean(KEY_COOKIES_ENABLED, true);
    }

    public void setCookiesEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_COOKIES_ENABLED, enabled).apply();
    }

    public boolean isThirdPartyCookiesEnabled() {
        return prefs.getBoolean(KEY_THIRD_PARTY_COOKIES, false);
    }

    public void setThirdPartyCookiesEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_THIRD_PARTY_COOKIES, enabled).apply();
    }

    public boolean isOpenLinksInAppBrowser() {
        return prefs.getBoolean(KEY_OPEN_LINKS_IN_APP, true);
    }

    public void setOpenLinksInAppBrowser(boolean enabled) {
        prefs.edit().putBoolean(KEY_OPEN_LINKS_IN_APP, enabled).apply();
    }

    public boolean isLinkPreviewsEnabled() {
        return prefs.getBoolean(KEY_LINK_PREVIEWS, true);
    }

    public void setLinkPreviewsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_LINK_PREVIEWS, enabled).apply();
    }

    public boolean isMediaPreviewsEnabled() {
        return prefs.getBoolean(KEY_MEDIA_PREVIEWS, true);
    }

    public void setMediaPreviewsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_MEDIA_PREVIEWS, enabled).apply();
    }

    public boolean isConfirmDownloadsEnabled() {
        return prefs.getBoolean(KEY_CONFIRM_DOWNLOADS, true);
    }

    public void setConfirmDownloadsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CONFIRM_DOWNLOADS, enabled).apply();
    }

    public boolean isDoNotTrackEnabled() {
        return prefs.getBoolean(KEY_DO_NOT_TRACK, true);
    }

    public void setDoNotTrackEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_DO_NOT_TRACK, enabled).apply();
    }

    public boolean isIncognitoCachingDisabled() {
        return false;
    }

    public boolean isClearCacheOnExitEnabled() {
        return prefs.getBoolean(KEY_CLEAR_ON_EXIT, false);
    }

    public void setClearCacheOnExitEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CLEAR_ON_EXIT, enabled).apply();
    }

    public boolean isCustomTabsPreferred() {
        return prefs.getBoolean(KEY_USE_CUSTOM_TABS, false);
    }

    public void setCustomTabsPreferred(boolean enabled) {
        prefs.edit().putBoolean(KEY_USE_CUSTOM_TABS, enabled).apply();
    }

    public boolean isHardwareAccelerationEnabled() {
        return prefs.getBoolean(KEY_HW_ACCEL, true);
    }

    public void setHardwareAccelerationEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_HW_ACCEL, enabled).apply();
    }

    public void resetDefaults() {
        prefs.edit().clear().apply();
    }
}
