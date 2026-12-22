package com.msi.openchat.core.web;

import android.content.Context;
import android.util.LruCache;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Bounded memory + disk TTL cache for link previews, search results, and webpage metadata.
 * Also provides centralized clearing for WebView cache, cookies, and site storage.
 */
public final class WebCacheManager {

    private static final String CACHE_DIR_NAME = "openchat_web_cache";
    private static final long DEFAULT_TTL_MS = 24L * 60L * 60L * 1000L; // 24 hours
    private static final long SEARCH_TTL_MS = 5L * 60L * 1000L; // 5 minutes
    private static final int MAX_MEMORY_ENTRIES = 120;
    private static final long MAX_DISK_ENTRY_BYTES = 128L * 1024L;

    private static final class CacheEntry {
        final String payload;
        final long expiresAtMs;

        CacheEntry(String payload, long expiresAtMs) {
            this.payload = payload;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private final LruCache<String, CacheEntry> memoryCache = new LruCache<>(MAX_MEMORY_ENTRIES);
    @Nullable private final File diskDir;

    public WebCacheManager(@Nullable Context context) {
        File dir = null;
        if (context != null) {
            File base = context.getApplicationContext() != null
                    ? context.getApplicationContext().getCacheDir()
                    : context.getCacheDir();
            if (base != null) {
                dir = new File(base, CACHE_DIR_NAME);
                if (!dir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                }
            }
        }
        this.diskDir = dir;
    }

    @Nullable
    public String get(@NonNull String namespace, @NonNull String key) {
        String fullKey = buildKey(namespace, key);
        long now = System.currentTimeMillis();
        CacheEntry mem = memoryCache.get(fullKey);
        if (mem != null) {
            if (mem.expiresAtMs > now) {
                return mem.payload;
            }
            memoryCache.remove(fullKey);
        }

        if (diskDir == null) return null;
        File f = new File(diskDir, hashKey(fullKey) + ".json");
        if (!f.exists() || !f.isFile() || f.length() > MAX_DISK_ENTRY_BYTES) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int read = 0;
            while (read < data.length) {
                int r = fis.read(data, read, data.length - read);
                if (r < 0) break;
                read += r;
            }
            String raw = new String(data, 0, read, StandardCharsets.UTF_8);
            int nl = raw.indexOf('\n');
            if (nl <= 0) return null;
            long expiresAt = Long.parseLong(raw.substring(0, nl).trim());
            if (expiresAt <= now) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                return null;
            }
            String payload = raw.substring(nl + 1);
            memoryCache.put(fullKey, new CacheEntry(payload, expiresAt));
            return payload;
        } catch (Exception ignored) {
            return null;
        }
    }

    public void put(@NonNull String namespace, @NonNull String key, @NonNull String payload) {
        put(namespace, key, payload, "search".equals(namespace) ? SEARCH_TTL_MS : DEFAULT_TTL_MS);
    }

    public void put(@NonNull String namespace, @NonNull String key, @NonNull String payload, long ttlMs) {
        if (ttlMs <= 0L || payload.length() > MAX_DISK_ENTRY_BYTES) return;
        String fullKey = buildKey(namespace, key);
        long expiresAt = System.currentTimeMillis() + ttlMs;
        memoryCache.put(fullKey, new CacheEntry(payload, expiresAt));

        if (diskDir == null) return;
        try {
            if (!diskDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                diskDir.mkdirs();
            }
            File f = new File(diskDir, hashKey(fullKey) + ".json");
            byte[] bytes = (expiresAt + "\n" + payload).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_DISK_ENTRY_BYTES) return;
            try (FileOutputStream fos = new FileOutputStream(f, false)) {
                fos.write(bytes);
            }
        } catch (Exception ignored) {
            // Best-effort disk cache.
        }
    }

    public void clearMemoryAndDiskCache() {
        memoryCache.evictAll();
        if (diskDir != null && diskDir.exists()) {
            File[] files = diskDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    public long getDiskCacheSizeBytes() {
        if (diskDir == null || !diskDir.exists()) return 0L;
        long total = 0L;
        File[] files = diskDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile()) total += f.length();
            }
        }
        return total;
    }

    public void clearWebViewCache(@Nullable Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        Runnable wipe = () -> {
            try {
                WebView temp = new WebView(app);
                temp.clearCache(true);
                temp.clearFormData();
                temp.clearHistory();
                temp.destroy();
            } catch (Throwable ignored) {
                // Headless unit tests or restricted WebView providers may not support WebView creation.
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            wipe.run();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(wipe);
        }
    }

    public void clearCookies() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Exception ignored) {
            // Best-effort cookie wipe.
        }
    }

    public void clearWebsiteStorage() {
        try {
            WebStorage.getInstance().deleteAllData();
        } catch (Exception ignored) {
            // Best-effort storage wipe.
        }
    }

    public void clearOriginData(@NonNull String origin) {
        try {
            WebStorage.getInstance().deleteOrigin(origin);
        } catch (Exception ignored) {
            // Best-effort origin wipe.
        }
    }

    @NonNull
    private static String buildKey(@NonNull String namespace, @NonNull String key) {
        return namespace.toLowerCase(Locale.US) + ":" + key.trim();
    }

    @NonNull
    private static String hashKey(@NonNull String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b));
            }
            return sb.toString().substring(0, 32);
        } catch (Exception ignored) {
            return String.valueOf(Math.abs(raw.hashCode()));
        }
    }
}
