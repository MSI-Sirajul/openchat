package com.msi.openchat.core.privacy;

import android.content.Context;
import android.text.format.Formatter;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.msi.openchat.data.local.OfflineMediaManager;

import java.io.File;
import java.util.concurrent.TimeUnit;

/**
 * Local-only automatic and manual cache/data cleanup manager.
 *
 * <p>Strictly cleans only app-owned temporary/cache locations selected by the user:
 * <ul>
 *     <li>Temporary files in {@code cacheDir} (excluding {@code openchat_image_cache} when thumbnail cleanup is unchecked)</li>
 *     <li>Coil image thumbnail disk cache ({@code cacheDir/openchat_image_cache})</li>
 *     <li>App-owned cached chat media ({@link OfflineMediaManager#getMediaDirectory(Context)})</li>
 *     <li>App-owned temporary downloads ({@code filesDir/downloads} &amp; {@code externalCacheDir})</li>
 *     <li>Selected local security/session caches (unlocked chat sessions &amp; temporary security flags; never credentials or PIN hashes)</li>
 * </ul>
 * Never deletes original user gallery files, Firebase Realtime Database messages, authentication
 * credentials, or encrypted Private Media Vault content (unless explicitly wiped by the user).</p>
 */
public final class LocalDataCleanupManager {

    public static final String UNIQUE_WORK_NAME = "openchat_local_privacy_cleanup";
    public static final String IMAGE_CACHE_DIR = "openchat_image_cache";
    private static final long MS_PER_DAY = 24L * 60L * 60L * 1000L;

    public static final class CleanupResult {
        public final int deletedFiles;
        public final long freedBytes;
        public final boolean clearedSessionCaches;

        public CleanupResult(int deletedFiles, long freedBytes, boolean clearedSessionCaches) {
            this.deletedFiles = deletedFiles;
            this.freedBytes = freedBytes;
            this.clearedSessionCaches = clearedSessionCaches;
        }
    }

    private LocalDataCleanupManager() {}

    /**
     * Estimates total reclaimable bytes across currently enabled cleanup categories (immediate mode).
     */
    public static long estimateReclaimableBytes(@NonNull Context context, @NonNull PrivacyConfig config) {
        Context appCtx = context.getApplicationContext();
        long total = 0L;
        if (config.cleanupTempFiles) {
            total += measureTempCacheExcludingImages(appCtx.getCacheDir());
        }
        if (config.cleanupThumbnails) {
            total += measureDirBytes(new File(appCtx.getCacheDir(), IMAGE_CACHE_DIR));
        }
        if (config.cleanupCachedMedia) {
            total += measureDirBytes(OfflineMediaManager.INSTANCE.getMediaDirectory(appCtx));
        }
        if (config.cleanupDownloads) {
            total += measureDirBytes(new File(appCtx.getFilesDir(), "downloads"));
            File extCache = appCtx.getExternalCacheDir();
            if (extCache != null) {
                total += measureDirBytes(extCache);
            }
        }
        return total;
    }

    /**
     * Runs an immediate manual cleanup across all user-selected categories (cutoff = {@code now}).
     */
    @NonNull
    public static CleanupResult runManualCleanup(@NonNull Context context) {
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        return executeCleanup(context, cfg, 0L, System.currentTimeMillis());
    }

    /**
     * Runs retention-based automatic cleanup (deletes only files older than {@code cleanupRetentionDays}).
     */
    @NonNull
    public static CleanupResult runAutomaticCleanup(@NonNull Context context) {
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        if (!cfg.autoCleanupEnabled) {
            return new CleanupResult(0, 0L, false);
        }
        long now = System.currentTimeMillis();
        long cutoff = now - (Math.max(1, cfg.cleanupRetentionDays) * MS_PER_DAY);
        return executeCleanup(context, cfg, cutoff, now);
    }

    /**
     * Runs immediate local cleanup during user logout if {@code cleanupOnLogout} is enabled.
     * Always preserves encrypted Private Media Vault content unless explicitly wiped by the user.
     */
    @NonNull
    public static CleanupResult runLogoutCleanupIfEnabled(@NonNull Context context) {
        ChatPrivacyManager.relockAllConversations();
        PrivacyConfig cfg = PrivacyRepository.getInstance(context).getConfig();
        if (!cfg.cleanupOnLogout) {
            return new CleanupResult(0, 0L, false);
        }
        return executeCleanup(context, cfg, 0L, System.currentTimeMillis());
    }

    /**
     * Core cleanup executor with injectable {@code cutoffLastModifiedMs} ({@code 0L} means delete
     * all matching files regardless of age).
     */
    @NonNull
    public static CleanupResult executeCleanup(
            @NonNull Context context,
            @NonNull PrivacyConfig config,
            long cutoffLastModifiedMs,
            long nowMs
    ) {
        Context appCtx = context.getApplicationContext();
        int[] stats = new int[1]; // deleted file count
        long[] freed = new long[1];

        File cacheDir = appCtx.getCacheDir();
        if (config.cleanupTempFiles && cacheDir != null && cacheDir.exists()) {
            File[] children = cacheDir.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (IMAGE_CACHE_DIR.equals(child.getName())) continue;
                    deleteMatching(child, cutoffLastModifiedMs, false, stats, freed);
                }
            }
        }

        if (config.cleanupThumbnails && cacheDir != null) {
            File imageCache = new File(cacheDir, IMAGE_CACHE_DIR);
            if (imageCache.exists()) {
                deleteChildrenMatching(imageCache, cutoffLastModifiedMs, stats, freed);
            }
        }

        if (config.cleanupCachedMedia) {
            File mediaDir = OfflineMediaManager.INSTANCE.getMediaDirectory(appCtx);
            if (mediaDir.exists()) {
                deleteChildrenMatching(mediaDir, cutoffLastModifiedMs, stats, freed);
            }
        }

        if (config.cleanupDownloads) {
            File downloadsDir = new File(appCtx.getFilesDir(), "downloads");
            if (downloadsDir.exists()) {
                deleteChildrenMatching(downloadsDir, cutoffLastModifiedMs, stats, freed);
            }
            File extCache = appCtx.getExternalCacheDir();
            if (extCache != null && extCache.exists()) {
                deleteChildrenMatching(extCache, cutoffLastModifiedMs, stats, freed);
            }
        }

        boolean clearedSession = false;
        if (config.cleanupSecurityCaches) {
            ChatPrivacyManager.relockAllConversations();
            clearedSession = true;
        }

        PrivacyRepository.getInstance(appCtx).update(b -> b.lastCleanupAtMs = nowMs);
        return new CleanupResult(stats[0], freed[0], clearedSession);
    }

    /**
     * Schedules or cancels periodic WorkManager local cache cleanup based on {@link PrivacyConfig}.
     */
    public static void syncScheduledCleanup(@NonNull Context context, @NonNull PrivacyConfig config) {
        try {
            WorkManager wm = WorkManager.getInstance(context.getApplicationContext());
            if (!config.autoCleanupEnabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME);
                return;
            }
            long intervalHours = config.cleanupRetentionDays <= 1 ? 12L : 24L;
            Constraints constraints = new Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .build();
            PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(
                    LocalCleanupWorker.class,
                    intervalHours,
                    TimeUnit.HOURS
            )
                    .setConstraints(constraints)
                    .build();
            wm.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    req
            );
        } catch (Exception ignored) {
            // WorkManager may not be initialized in bare unit test processes.
        }
    }

    @NonNull
    public static String formatSize(@NonNull Context context, long bytes) {
        return Formatter.formatShortFileSize(context, Math.max(0L, bytes));
    }

    private static long measureTempCacheExcludingImages(File cacheDir) {
        if (cacheDir == null || !cacheDir.exists() || !cacheDir.isDirectory()) return 0L;
        File[] children = cacheDir.listFiles();
        if (children == null) return 0L;
        long total = 0L;
        for (File child : children) {
            if (IMAGE_CACHE_DIR.equals(child.getName())) continue;
            total += measureDirBytes(child);
        }
        return total;
    }

    private static long measureDirBytes(File file) {
        if (file == null || !file.exists()) return 0L;
        if (file.isFile()) return Math.max(0L, file.length());
        File[] children = file.listFiles();
        if (children == null) return 0L;
        long total = 0L;
        for (File c : children) {
            total += measureDirBytes(c);
        }
        return total;
    }

    private static void deleteChildrenMatching(
            @NonNull File root,
            long cutoffMs,
            @NonNull int[] stats,
            @NonNull long[] freed
    ) {
        File[] children = root.listFiles();
        if (children == null) return;
        for (File child : children) {
            deleteMatching(child, cutoffMs, true, stats, freed);
        }
    }

    private static void deleteMatching(
            @NonNull File target,
            long cutoffMs,
            boolean removeEmptyDir,
            @NonNull int[] stats,
            @NonNull long[] freed
    ) {
        if (!target.exists()) return;
        // Defensive guard: never touch private vault directory under any circumstance
        if (PrivateMediaVaultManager.VAULT_DIR_NAME.equals(target.getName())) return;

        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteMatching(c, cutoffMs, true, stats, freed);
                }
            }
            if (removeEmptyDir) {
                File[] remaining = target.listFiles();
                if (remaining == null || remaining.length == 0) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                }
            }
            return;
        }

        boolean eligible = cutoffMs <= 0L || target.lastModified() <= cutoffMs;
        if (eligible) {
            long size = Math.max(0L, target.length());
            if (target.delete()) {
                stats[0]++;
                freed[0] += size;
            }
        }
    }
}
