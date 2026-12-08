package com.msi.openchat.core.privacy;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/**
 * Periodic background worker that executes retention-based local cache cleanup when the user
 * enables Automatic Cache Cleanup in Privacy &amp; Security.
 *
 * <p>Never touches remote Firebase data, user credentials, original user files, or the Private Media Vault.</p>
 */
public final class LocalCleanupWorker extends Worker {

    public LocalCleanupWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        try {
            LocalDataCleanupManager.runAutomaticCleanup(getApplicationContext());
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        }
    }
}
