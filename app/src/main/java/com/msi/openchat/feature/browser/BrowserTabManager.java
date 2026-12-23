package com.msi.openchat.feature.browser;

import android.content.Context;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.web.BrowserSettingsManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages browser tab lifecycle, active tab switching, private/incognito tab isolation,
 * bounded tab count, and leak-free WebView teardown.
 */
public final class BrowserTabManager {

    public static final int MAX_TABS = 16;

    private final List<BrowserTab> tabs = new ArrayList<>();
    private final Map<String, WebView> webViews = new HashMap<>();
    @Nullable private String activeTabId;

    @NonNull
    public List<BrowserTab> getTabs() {
        return Collections.unmodifiableList(tabs);
    }

    public int getTabCount() {
        return tabs.size();
    }

    @Nullable
    public BrowserTab getActiveTab() {
        if (activeTabId == null) return tabs.isEmpty() ? null : tabs.get(0);
        for (BrowserTab tab : tabs) {
            if (tab.id.equals(activeTabId)) return tab;
        }
        return tabs.isEmpty() ? null : tabs.get(0);
    }

    @NonNull
    public BrowserTab createTab(@NonNull String url, @Nullable String title, boolean incognito, boolean desktopDefault) {
        if (tabs.size() >= MAX_TABS) {
            // Recycle the least recently accessed non-active tab cleanly.
            BrowserTab oldest = null;
            for (BrowserTab t : tabs) {
                if (t.id.equals(activeTabId)) continue;
                if (oldest == null || t.lastAccessedMs < oldest.lastAccessedMs) {
                    oldest = t;
                }
            }
            if (oldest != null) {
                closeTab(oldest.id);
            }
        }
        BrowserTab tab = new BrowserTab(url, title, incognito, desktopDefault);
        tabs.add(tab);
        activeTabId = tab.id;
        return tab;
    }

    @Nullable
    public BrowserTab switchToTab(@NonNull String tabId) {
        for (BrowserTab t : tabs) {
            if (t.id.equals(tabId)) {
                activeTabId = t.id;
                t.lastAccessedMs = System.currentTimeMillis();
                return t;
            }
        }
        return getActiveTab();
    }

    @Nullable
    public BrowserTab duplicateTab(@NonNull String tabId) {
        for (BrowserTab t : tabs) {
            if (t.id.equals(tabId)) {
                return createTab(t.url, t.title, t.isIncognito, t.isDesktopMode);
            }
        }
        return null;
    }

    @Nullable
    public WebView getWebView(@NonNull String tabId) {
        return webViews.get(tabId);
    }

    public void attachWebView(@NonNull String tabId, @NonNull WebView webView) {
        WebView existing = webViews.put(tabId, webView);
        if (existing != null && existing != webView) {
            destroyWebViewSafely(existing);
        }
    }

    /**
     * Detaches and destroys a tab's WebView (e.g. after a renderer crash) while keeping
     * the tab metadata intact so Retry/Reload can recreate a fresh WebView cleanly.
     */
    public void detachAndDestroyWebView(@NonNull String tabId) {
        WebView dead = webViews.remove(tabId);
        if (dead != null) {
            destroyWebViewSafely(dead);
        }
    }

    public boolean closeTab(@NonNull String tabId) {
        int index = -1;
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).id.equals(tabId)) {
                index = i;
                break;
            }
        }
        if (index < 0) return false;
        BrowserTab removed = tabs.remove(index);
        WebView wv = webViews.remove(removed.id);
        if (wv != null) {
            if (removed.isIncognito) {
                wv.clearCache(true);
                wv.clearHistory();
                wv.clearFormData();
            }
            destroyWebViewSafely(wv);
        }
        if (removed.id.equals(activeTabId)) {
            if (tabs.isEmpty()) {
                activeTabId = null;
            } else {
                int nextIdx = Math.min(index, tabs.size() - 1);
                activeTabId = tabs.get(nextIdx).id;
            }
        }
        return true;
    }

    public void closeAllTabs() {
        for (WebView wv : webViews.values()) {
            destroyWebViewSafely(wv);
        }
        webViews.clear();
        tabs.clear();
        activeTabId = null;
    }

    public void ensureAtLeastOneTab(@NonNull Context context, @NonNull BrowserSettingsManager settings) {
        if (tabs.isEmpty()) {
            createTab(settings.getHomepageUrl(), "Home", false, settings.isDesktopModeDefault());
        } else if (getActiveTab() == null) {
            activeTabId = tabs.get(0).id;
        }
    }

    public void pauseAll() {
        for (WebView wv : webViews.values()) {
            try {
                wv.onPause();
            } catch (Exception ignored) {}
        }
    }

    public void resumeActive() {
        BrowserTab active = getActiveTab();
        if (active == null) return;
        WebView wv = webViews.get(active.id);
        if (wv != null) {
            try {
                wv.onResume();
            } catch (Exception ignored) {}
        }
    }

    public void applyThemeToAllWebViews(boolean isDarkTheme, int backgroundColor) {
        for (WebView wv : webViews.values()) {
            com.msi.openchat.core.web.ChromiumEngineHelper.setWebViewDarkMode(wv, isDarkTheme, backgroundColor);
        }
    }

    public void destroyAll() {
        closeAllTabs();
    }

    public static void destroyWebViewSafely(@NonNull WebView webView) {
        try {
            webView.stopLoading();
        } catch (Throwable ignored) {}
        try {
            webView.setWebChromeClient(null);
            webView.setDownloadListener(null);
        } catch (Throwable ignored) {}
        try {
            if (webView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.removeAllViews();
        } catch (Throwable ignored) {}
        try {
            webView.destroy();
        } catch (Throwable ignored) {
            // Safe teardown in headless tests, destroyed windows, or crashed renderers.
        }
    }
}
