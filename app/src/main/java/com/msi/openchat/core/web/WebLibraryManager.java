package com.msi.openchat.core.web;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Persistent local library managing Bookmarks, History (recently visited pages),
 * Downloads log, and per-origin Website Permission overrides.
 */
public final class WebLibraryManager {

    private static final String PREFS_NAME = "openchat_web_library";
    private static final String KEY_BOOKMARKS = "bookmarks_json";
    private static final String KEY_HISTORY = "history_json";
    private static final String KEY_DOWNLOADS = "downloads_json";
    private static final String KEY_SITE_PERMISSIONS = "site_permissions_json";

    private static final int MAX_BOOKMARKS = 300;
    private static final int MAX_HISTORY = 400;
    private static final int MAX_DOWNLOADS = 150;

    public static final String PERM_CAMERA = "camera";
    public static final String PERM_MICROPHONE = "microphone";
    public static final String PERM_POPUPS = "popups";
    public static final String PERM_LOCATION = "location";

    public static final class BookmarkEntry {
        @NonNull public final String url;
        @NonNull public final String title;
        @NonNull public final String domain;
        public final long createdAtMs;

        public BookmarkEntry(@NonNull String url, @NonNull String title, @NonNull String domain, long createdAtMs) {
            this.url = url;
            this.title = title;
            this.domain = domain;
            this.createdAtMs = createdAtMs;
        }
    }

    public static final class HistoryEntry {
        @NonNull public final String url;
        @NonNull public final String title;
        @NonNull public final String domain;
        public final long visitedAtMs;
        public final int visitCount;

        public HistoryEntry(@NonNull String url, @NonNull String title, @NonNull String domain, long visitedAtMs, int visitCount) {
            this.url = url;
            this.title = title;
            this.domain = domain;
            this.visitedAtMs = visitedAtMs;
            this.visitCount = visitCount;
        }
    }

    public static final class DownloadEntry {
        public final long id;
        @NonNull public final String filename;
        @NonNull public final String url;
        @NonNull public final String mimeType;
        public final long sizeBytes;
        public final long createdAtMs;
        @NonNull public final String status;

        public DownloadEntry(
                long id,
                @NonNull String filename,
                @NonNull String url,
                @NonNull String mimeType,
                long sizeBytes,
                long createdAtMs,
                @NonNull String status
        ) {
            this.id = id;
            this.filename = filename;
            this.url = url;
            this.mimeType = mimeType;
            this.sizeBytes = sizeBytes;
            this.createdAtMs = createdAtMs;
            this.status = status;
        }
    }

    public static final class SitePermissionEntry {
        @NonNull public final String origin;
        public final boolean allowCamera;
        public final boolean allowMicrophone;
        public final boolean allowPopups;
        public final boolean allowLocation;

        public SitePermissionEntry(
                @NonNull String origin,
                boolean allowCamera,
                boolean allowMicrophone,
                boolean allowPopups,
                boolean allowLocation
        ) {
            this.origin = origin;
            this.allowCamera = allowCamera;
            this.allowMicrophone = allowMicrophone;
            this.allowPopups = allowPopups;
            this.allowLocation = allowLocation;
        }
    }

    private final SharedPreferences prefs;

    public WebLibraryManager(@NonNull Context context) {
        Context app = context.getApplicationContext();
        this.prefs = (app != null ? app : context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    // ---- Bookmarks ----

    @NonNull
    public synchronized List<BookmarkEntry> getBookmarks() {
        List<BookmarkEntry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_BOOKMARKS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String url = o.optString("url", "");
                if (!WebSecurityManager.isSafePublicHttpUrl(url)) continue;
                String domain = o.optString("domain", WebSecurityManager.extractHost(url));
                out.add(new BookmarkEntry(
                        url,
                        o.optString("title", domain),
                        domain,
                        o.optLong("createdAtMs", 0L)
                ));
            }
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
        return out;
    }

    public synchronized boolean isBookmarked(@Nullable String url) {
        if (url == null || url.trim().isEmpty()) return false;
        String target = url.trim();
        for (BookmarkEntry b : getBookmarks()) {
            if (b.url.equalsIgnoreCase(target)) return true;
        }
        return false;
    }

    public synchronized void addOrUpdateBookmark(@NonNull String url, @Nullable String title) {
        if (!WebSecurityManager.isSafePublicHttpUrl(url)) return;
        String cleanUrl = url.trim();
        String domain = WebSecurityManager.extractHost(cleanUrl);
        String cleanTitle = (title == null || title.trim().isEmpty()) ? domain : title.trim();

        List<BookmarkEntry> current = getBookmarks();
        current.removeIf(b -> b.url.equalsIgnoreCase(cleanUrl));
        current.add(0, new BookmarkEntry(cleanUrl, cleanTitle, domain, System.currentTimeMillis()));
        while (current.size() > MAX_BOOKMARKS) {
            current.remove(current.size() - 1);
        }
        saveBookmarks(current);
    }

    public synchronized boolean toggleBookmark(@NonNull String url, @Nullable String title) {
        if (isBookmarked(url)) {
            removeBookmark(url);
            return false;
        }
        addOrUpdateBookmark(url, title);
        return true;
    }

    public synchronized void removeBookmark(@NonNull String url) {
        List<BookmarkEntry> current = getBookmarks();
        if (current.removeIf(b -> b.url.equalsIgnoreCase(url.trim()))) {
            saveBookmarks(current);
        }
    }

    public synchronized void clearBookmarks() {
        prefs.edit().remove(KEY_BOOKMARKS).apply();
    }

    private void saveBookmarks(@NonNull List<BookmarkEntry> list) {
        JSONArray arr = new JSONArray();
        for (BookmarkEntry b : list) {
            try {
                arr.put(new JSONObject()
                        .put("url", b.url)
                        .put("title", b.title)
                        .put("domain", b.domain)
                        .put("createdAtMs", b.createdAtMs));
            } catch (Exception ignored) {}
        }
        prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply();
    }

    // ---- History ----

    @NonNull
    public synchronized List<HistoryEntry> getHistory() {
        List<HistoryEntry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_HISTORY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String url = o.optString("url", "");
                if (!WebSecurityManager.isSafePublicHttpUrl(url)) continue;
                String domain = o.optString("domain", WebSecurityManager.extractHost(url));
                out.add(new HistoryEntry(
                        url,
                        o.optString("title", domain),
                        domain,
                        o.optLong("visitedAtMs", 0L),
                        Math.max(1, o.optInt("visitCount", 1))
                ));
            }
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
        return out;
    }

    @NonNull
    public synchronized List<HistoryEntry> getRecentlyVisited(int limit) {
        List<HistoryEntry> all = getHistory();
        return all.size() <= limit ? all : new ArrayList<>(all.subList(0, limit));
    }

    public synchronized void recordHistory(@NonNull String url, @Nullable String title, boolean isIncognito) {
        if (isIncognito || !WebSecurityManager.isSafePublicHttpUrl(url)) return;
        String cleanUrl = url.trim();
        String domain = WebSecurityManager.extractHost(cleanUrl);
        String cleanTitle = (title == null || title.trim().isEmpty()) ? domain : title.trim();

        List<HistoryEntry> current = getHistory();
        int count = 1;
        Iterator<HistoryEntry> it = current.iterator();
        while (it.hasNext()) {
            HistoryEntry h = it.next();
            if (h.url.equalsIgnoreCase(cleanUrl)) {
                count = h.visitCount + 1;
                if (title == null || title.trim().isEmpty()) {
                    cleanTitle = h.title;
                }
                it.remove();
                break;
            }
        }
        current.add(0, new HistoryEntry(cleanUrl, cleanTitle, domain, System.currentTimeMillis(), count));
        while (current.size() > MAX_HISTORY) {
            current.remove(current.size() - 1);
        }
        saveHistory(current);
    }

    public synchronized void removeHistoryItem(@NonNull String url) {
        List<HistoryEntry> current = getHistory();
        if (current.removeIf(h -> h.url.equalsIgnoreCase(url.trim()))) {
            saveHistory(current);
        }
    }

    public synchronized void clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply();
    }

    private void saveHistory(@NonNull List<HistoryEntry> list) {
        JSONArray arr = new JSONArray();
        for (HistoryEntry h : list) {
            try {
                arr.put(new JSONObject()
                        .put("url", h.url)
                        .put("title", h.title)
                        .put("domain", h.domain)
                        .put("visitedAtMs", h.visitedAtMs)
                        .put("visitCount", h.visitCount));
            } catch (Exception ignored) {}
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply();
    }

    // ---- Downloads ----

    @NonNull
    public synchronized List<DownloadEntry> getDownloads() {
        List<DownloadEntry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_DOWNLOADS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new DownloadEntry(
                        o.optLong("id", 0L),
                        o.optString("filename", "download"),
                        o.optString("url", ""),
                        o.optString("mimeType", "application/octet-stream"),
                        o.optLong("sizeBytes", 0L),
                        o.optLong("createdAtMs", 0L),
                        o.optString("status", "Started")
                ));
            }
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
        return out;
    }

    public synchronized void recordDownload(@NonNull DownloadEntry entry) {
        List<DownloadEntry> current = getDownloads();
        current.removeIf(d -> d.id != 0L && d.id == entry.id);
        current.add(0, entry);
        while (current.size() > MAX_DOWNLOADS) {
            current.remove(current.size() - 1);
        }
        saveDownloads(current);
    }

    public synchronized void removeDownload(long id, @NonNull String filename) {
        List<DownloadEntry> current = getDownloads();
        boolean changed = current.removeIf(d -> (id != 0L && d.id == id) || d.filename.equals(filename));
        if (changed) saveDownloads(current);
    }

    public synchronized void clearDownloads() {
        prefs.edit().remove(KEY_DOWNLOADS).apply();
    }

    private void saveDownloads(@NonNull List<DownloadEntry> list) {
        JSONArray arr = new JSONArray();
        for (DownloadEntry d : list) {
            try {
                arr.put(new JSONObject()
                        .put("id", d.id)
                        .put("filename", d.filename)
                        .put("url", d.url)
                        .put("mimeType", d.mimeType)
                        .put("sizeBytes", d.sizeBytes)
                        .put("createdAtMs", d.createdAtMs)
                        .put("status", d.status));
            } catch (Exception ignored) {}
        }
        prefs.edit().putString(KEY_DOWNLOADS, arr.toString()).apply();
    }

    // ---- Website Permissions ----

    @NonNull
    public synchronized List<SitePermissionEntry> getAllSitePermissions() {
        List<SitePermissionEntry> out = new ArrayList<>();
        try {
            JSONObject map = new JSONObject(prefs.getString(KEY_SITE_PERMISSIONS, "{}"));
            Iterator<String> keys = map.keys();
            while (keys.hasNext()) {
                String origin = keys.next();
                JSONObject o = map.optJSONObject(origin);
                if (o == null) continue;
                out.add(new SitePermissionEntry(
                        origin,
                        o.optBoolean(PERM_CAMERA, false),
                        o.optBoolean(PERM_MICROPHONE, false),
                        o.optBoolean(PERM_POPUPS, false),
                        o.optBoolean(PERM_LOCATION, false)
                ));
            }
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
        return out;
    }

    public synchronized boolean isPermissionAllowed(@Nullable String origin, @NonNull String permissionKey) {
        if (origin == null || origin.trim().isEmpty()) return false;
        String key = origin.trim().toLowerCase(Locale.US);
        try {
            JSONObject map = new JSONObject(prefs.getString(KEY_SITE_PERMISSIONS, "{}"));
            JSONObject site = map.optJSONObject(key);
            return site != null && site.optBoolean(permissionKey, false);
        } catch (Exception ignored) {
            return false;
        }
    }

    public synchronized void setPermissionAllowed(
            @NonNull String origin,
            @NonNull String permissionKey,
            boolean allowed
    ) {
        String key = origin.trim().toLowerCase(Locale.US);
        if (key.isEmpty()) return;
        try {
            JSONObject map = new JSONObject(prefs.getString(KEY_SITE_PERMISSIONS, "{}"));
            JSONObject site = map.optJSONObject(key);
            if (site == null) site = new JSONObject();
            site.put(permissionKey, allowed);
            map.put(key, site);
            prefs.edit().putString(KEY_SITE_PERMISSIONS, map.toString()).apply();
        } catch (Exception ignored) {}
    }

    public synchronized void removeSitePermissions(@NonNull String origin) {
        String key = origin.trim().toLowerCase(Locale.US);
        try {
            JSONObject map = new JSONObject(prefs.getString(KEY_SITE_PERMISSIONS, "{}"));
            map.remove(key);
            prefs.edit().putString(KEY_SITE_PERMISSIONS, map.toString()).apply();
        } catch (Exception ignored) {}
    }

    public synchronized void clearAllSitePermissions() {
        prefs.edit().remove(KEY_SITE_PERMISSIONS).apply();
    }
}
