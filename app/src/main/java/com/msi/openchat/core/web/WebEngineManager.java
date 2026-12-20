package com.msi.openchat.core.web;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.motion.AppMotion;
import com.msi.openchat.feature.browser.BrowserActivity;
import com.msi.openchat.feature.browser.BrowserLibraryActivity;

/**
 * Unified singleton facade for OpenChat's Universal Web Engine & Integrated Browser.
 * Owns reusable managers for security, caching, settings, library, search, and link previews.
 */
public final class WebEngineManager {

    private static volatile WebEngineManager instance;

    private final WebCacheManager cacheManager;
    private final BrowserSettingsManager settingsManager;
    private final WebLibraryManager libraryManager;
    private final LinkPreviewEngine linkPreviewEngine;
    private final WebSearchManager searchManager;

    private WebEngineManager(@NonNull Context context) {
        Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.cacheManager = new WebCacheManager(appCtx);
        this.settingsManager = new BrowserSettingsManager(appCtx);
        this.libraryManager = new WebLibraryManager(appCtx);
        this.linkPreviewEngine = new LinkPreviewEngine(cacheManager);
        this.searchManager = new WebSearchManager(cacheManager);
    }

    @NonNull
    public static WebEngineManager getInstance(@NonNull Context context) {
        WebEngineManager local = instance;
        if (local == null) {
            synchronized (WebEngineManager.class) {
                local = instance;
                if (local == null) {
                    local = new WebEngineManager(context);
                    instance = local;
                }
            }
        }
        return local;
    }

    @NonNull public WebCacheManager getCacheManager() { return cacheManager; }
    @NonNull public BrowserSettingsManager getSettingsManager() { return settingsManager; }
    @NonNull public WebLibraryManager getLibraryManager() { return libraryManager; }
    @NonNull public LinkPreviewEngine getLinkPreviewEngine() { return linkPreviewEngine; }
    @NonNull public WebSearchManager getSearchManager() { return searchManager; }

    /**
     * Opens a safe public URL in OpenChat's integrated multi-tab browser (or external app if
     * the user disabled in-app browsing in Web Browser Settings).
     */
    public void openUrl(@NonNull Context context, @Nullable String rawUrl, @Nullable String title) {
        openUrl(context, rawUrl, title, false);
    }

    public void openUrl(@NonNull Context context, @Nullable String rawUrl, @Nullable String title, boolean forceInApp) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            openBrowserHome(context);
            return;
        }
        if (!WebSecurityManager.isSafePublicHttpUrl(rawUrl)) {
            WebSecurityManager.openExternalSafe(context, rawUrl);
            return;
        }
        if (!forceInApp && !settingsManager.isOpenLinksInAppBrowser()) {
            WebSecurityManager.openExternalSafe(context, rawUrl);
            return;
        }
        if (!forceInApp && settingsManager.isCustomTabsPreferred()) {
            com.msi.openchat.core.theme.ResolvedTheme resolved =
                    com.msi.openchat.core.theme.ThemeRuntime.Companion.current(context);
            com.msi.openchat.core.theme.ResolvedGlobalTheme g = resolved.getGlobal();
            if (ChromiumEngineHelper.openInCustomTab(
                    context,
                    rawUrl.trim(),
                    g.getSurface(),
                    g.getBackground(),
                    resolved.isDark()
            )) {
                return;
            }
        }
        Intent intent = new Intent(context, BrowserActivity.class);
        intent.putExtra(BrowserActivity.EXTRA_URL, rawUrl.trim());
        if (title != null && !title.trim().isEmpty()) {
            intent.putExtra(BrowserActivity.EXTRA_TITLE, title.trim());
        }
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (context instanceof Activity) {
            AppMotion.startActivityAnimated((Activity) context, intent);
        } else {
            context.startActivity(intent);
        }
    }

    public void openBrowserHome(@NonNull Context context) {
        Intent intent = new Intent(context, BrowserActivity.class);
        intent.putExtra(BrowserActivity.EXTRA_URL, settingsManager.getHomepageUrl());
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (context instanceof Activity) {
            AppMotion.startActivityAnimated((Activity) context, intent);
        } else {
            context.startActivity(intent);
        }
    }

    public void openSearch(@NonNull Context context, @NonNull String query) {
        Intent intent = new Intent(context, BrowserActivity.class);
        intent.putExtra(BrowserActivity.EXTRA_SEARCH_QUERY, query);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (context instanceof Activity) {
            AppMotion.startActivityAnimated((Activity) context, intent);
        } else {
            context.startActivity(intent);
        }
    }

    public void openLibrary(@NonNull Context context, int initialTab) {
        Intent intent = new Intent(context, BrowserLibraryActivity.class);
        intent.putExtra(BrowserLibraryActivity.EXTRA_INITIAL_TAB, initialTab);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (context instanceof Activity) {
            AppMotion.startActivityAnimated((Activity) context, intent);
        } else {
            context.startActivity(intent);
        }
    }

    public void clearAllBrowsingData(@NonNull Context context, boolean clearBookmarks) {
        cacheManager.clearMemoryAndDiskCache();
        cacheManager.clearWebViewCache(context);
        cacheManager.clearCookies();
        cacheManager.clearWebsiteStorage();
        libraryManager.clearHistory();
        if (clearBookmarks) {
            libraryManager.clearBookmarks();
        }
    }
}
