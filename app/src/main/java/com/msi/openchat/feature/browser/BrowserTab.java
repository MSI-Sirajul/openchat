package com.msi.openchat.feature.browser;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.UUID;

/**
 * State model representing a single tab inside OpenChat's integrated multi-tab browser.
 */
public final class BrowserTab {

    @NonNull public final String id;
    public final boolean isIncognito;

    @NonNull public String url;
    @NonNull public String title;
    @Nullable public String faviconUrl;
    public int progress;
    public boolean isLoading;
    public boolean isDesktopMode;
    public boolean canGoBack;
    public boolean canGoForward;
    @Nullable public String errorMessage;
    public long lastAccessedMs;
    @Nullable public Bundle savedWebState;

    public BrowserTab(@NonNull String url, @Nullable String title, boolean isIncognito, boolean defaultDesktop) {
        this.id = UUID.randomUUID().toString();
        this.url = url;
        this.title = (title == null || title.trim().isEmpty()) ? "New Tab" : title.trim();
        this.isIncognito = isIncognito;
        this.isDesktopMode = defaultDesktop;
        this.progress = 0;
        this.isLoading = false;
        this.lastAccessedMs = System.currentTimeMillis();
    }
}
