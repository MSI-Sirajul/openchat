package com.msi.openchat.feature.voice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.service.call.AudioSwitchManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Single native Java voice recording and preview-playback engine for OpenChat.
 * <p>
 * Responsibilities:
 * <ul>
 *   <li>Runs all {@link MediaRecorder} operations, amplitude sampling, duration tracking,
 *       and snapshot preparation on a dedicated background {@link HandlerThread}.</li>
 *   <li>Dispatches all state, waveform, timer, playback progress, and error callbacks onto
 *       the main thread.</li>
 *   <li>Uses {@code AAC_ADTS} (.aac) so a single {@link MediaRecorder} session supports native
 *       API 24+ {@link MediaRecorder#pause()} / {@link MediaRecorder#resume()} AND immediate
 *       read-only snapshot preview playback while paused without corrupting or closing the
 *       active recording session.</li>
 *   <li>Provides {@link MediaPlayer} preview playback with seek support and
 *       0.5x, 1x, 1.5x, 2x speed controls.</li>
 * </ul>
 */
public class VoiceRecordingManager {

    private static final String TAG = "VoiceRecordingManager";

    public static final long AMPLITUDE_SAMPLE_INTERVAL_MS = 60L;
    public static final long PLAYBACK_PROGRESS_INTERVAL_MS = 50L;
    public static final long MIN_VALID_DURATION_MS = 600L;
    public static final long MIN_VALID_FILE_BYTES = 128L;
    public static final int MAX_RECORDING_DURATION_MS = 10 * 60 * 1000; // 10 min safety cap

    public static final float[] SUPPORTED_SPEEDS = new float[]{0.5f, 1.0f, 1.5f, 2.0f};

    public enum State {
        IDLE,
        RECORDING,
        PAUSED
    }

    public static final class RecordedResult {
        @NonNull
        public final File file;
        public final long durationMs;
        public final int durationSeconds;
        @NonNull
        public final float[] waveform;

        public RecordedResult(@NonNull File file, long durationMs, int durationSeconds, @NonNull float[] waveform) {
            this.file = file;
            this.durationMs = durationMs;
            this.durationSeconds = durationSeconds;
            this.waveform = waveform;
        }
    }

    public interface Listener {
        void onStateChanged(@NonNull State state);

        void onAmplitudeSample(float normalizedAmplitude, @NonNull float[] waveformSnapshot);

        void onDurationUpdated(long elapsedMs, int elapsedSeconds);

        void onPreviewPlaybackStateChanged(boolean isPlaying, float progress, long positionMs, long durationMs);

        void onPlaybackSpeedChanged(float speed);

        void onError(@NonNull String message);
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();

    @Nullable
    private HandlerThread workerThread;
    @Nullable
    private Handler workerHandler;

    @Nullable
    private MediaRecorder mediaRecorder;
    @Nullable
    private File currentOutputFile;
    @Nullable
    private File previewSnapshotFile;
    @Nullable
    private MediaPlayer previewPlayer;

    private volatile State state = State.IDLE;
    private volatile boolean previewPlaying = false;
    private volatile boolean sessionFinalizedForPreview = false;
    private volatile float playbackSpeed = 1.0f;
    private volatile float previewProgress = 0f;
    private volatile long accumulatedDurationMs = 0L;
    private volatile long segmentStartedElapsedRealtime = 0L;
    private volatile int lastReportedSeconds = 0;
    private volatile boolean bluetoothMicEnabled = false;
    private float smoothedAmplitude = 0f;
    private long pendingSeekPositionMs = -1L;

    private final List<Float> waveformSamples = new ArrayList<>();

    @Nullable
    private Listener listener;

    private final Runnable sampleRunnable = new Runnable() {
        @Override
        public void run() {
            final MediaRecorder recorder;
            final boolean isRec;
            synchronized (lock) {
                recorder = mediaRecorder;
                isRec = (state == State.RECORDING);
            }
            if (!isRec || recorder == null) {
                return;
            }

            long elapsedMs = getElapsedMs();
            if (elapsedMs >= MAX_RECORDING_DURATION_MS) {
                pauseRecording();
                return;
            }

            int rawAmp = 0;
            try {
                rawAmp = recorder.getMaxAmplitude();
            } catch (Exception ignored) {
                rawAmp = 0;
            }

            float normalized = normalizeAmplitude(rawAmp);
            smoothedAmplitude = smoothedAmplitude * 0.30f + normalized * 0.70f;
            float[] snapshot;
            synchronized (lock) {
                waveformSamples.add(smoothedAmplitude);
                snapshot = copyWaveformLocked();
            }

            int seconds = (int) (elapsedMs / 1000L);
            boolean secChanged = (seconds != lastReportedSeconds);
            lastReportedSeconds = seconds;

            final float ampToEmit = smoothedAmplitude;
            final long msToEmit = elapsedMs;
            final int secToEmit = seconds;
            final boolean emitSec = secChanged;

            postToMain(() -> {
                Listener l = listener;
                if (l != null) {
                    l.onAmplitudeSample(ampToEmit, snapshot);
                    if (emitSec) {
                        l.onDurationUpdated(msToEmit, secToEmit);
                    }
                }
            });

            Handler wh = getWorkerHandler();
            if (wh != null && state == State.RECORDING) {
                wh.postDelayed(this, AMPLITUDE_SAMPLE_INTERVAL_MS);
            }
        }
    };

    private final Runnable playbackProgressRunnable = new Runnable() {
        @Override
        public void run() {
            final MediaPlayer mp;
            final boolean playing;
            synchronized (lock) {
                mp = previewPlayer;
                playing = previewPlaying;
            }
            if (mp == null || !playing) {
                return;
            }
            try {
                if (mp.isPlaying()) {
                    long pos = Math.max(0L, mp.getCurrentPosition());
                    long total = resolvePreviewTotalDurationMs(mp);
                    float prog = total > 0L ? clamp((float) pos / (float) total, 0f, 1f) : 0f;
                    previewProgress = prog;
                    final long posEmit = pos;
                    final long totalEmit = total;
                    postToMain(() -> {
                        Listener l = listener;
                        if (l != null) {
                            l.onPreviewPlaybackStateChanged(true, prog, posEmit, totalEmit);
                        }
                    });
                    mainHandler.postDelayed(this, PLAYBACK_PROGRESS_INTERVAL_MS);
                }
            } catch (IllegalStateException ignored) {
                stopPreviewInternal(true);
            }
        }
    };

    public VoiceRecordingManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    @NonNull
    public State getState() {
        return state;
    }

    public boolean isRecording() {
        return state == State.RECORDING;
    }

    public boolean isPaused() {
        return state == State.PAUSED;
    }

    public boolean hasActiveSession() {
        return state != State.IDLE;
    }

    public boolean isPreviewPlaying() {
        return previewPlaying;
    }

    public float getPlaybackSpeed() {
        return playbackSpeed;
    }

    public float getPreviewProgress() {
        return previewProgress;
    }

    public long getElapsedMs() {
        synchronized (lock) {
            if (state == State.RECORDING && segmentStartedElapsedRealtime > 0L) {
                long delta = SystemClock.elapsedRealtime() - segmentStartedElapsedRealtime;
                return Math.max(0L, accumulatedDurationMs + delta);
            }
            return Math.max(0L, accumulatedDurationMs);
        }
    }

    public int getElapsedSeconds() {
        return (int) (getElapsedMs() / 1000L);
    }

    @NonNull
    public float[] getWaveformSnapshot() {
        synchronized (lock) {
            return copyWaveformLocked();
        }
    }

    public void startRecording() {
        ensureWorker();
        Handler wh = workerHandler;
        if (wh == null) {
            notifyError("Unable to initialize audio recorder thread");
            return;
        }
        wh.post(this::startRecordingOnWorker);
    }

    public void pauseRecording() {
        ensureWorker();
        Handler wh = workerHandler;
        if (wh == null) return;
        wh.post(this::pauseRecordingOnWorker);
    }

    public void resumeRecording() {
        ensureWorker();
        Handler wh = workerHandler;
        if (wh == null) return;
        wh.post(this::resumeRecordingOnWorker);
    }

    public void togglePreviewPlayback() {
        if (state == State.IDLE) return;
        if (previewPlaying) {
            pausePreviewPlayback();
        } else if (state == State.RECORDING) {
            // Pause active recording first on worker, then begin preview playback
            ensureWorker();
            Handler wh = workerHandler;
            if (wh != null) {
                wh.post(() -> {
                    pauseRecordingOnWorker();
                    if (state == State.PAUSED) {
                        postToMain(this::startOrResumePreviewPlayback);
                    }
                });
            }
        } else {
            startOrResumePreviewPlayback();
        }
    }

    public void startOrResumePreviewPlayback() {
        if (state != State.PAUSED) return;

        synchronized (lock) {
            if (previewPlayer != null && !previewPlaying) {
                try {
                    applyPlaybackSpeed(previewPlayer, playbackSpeed);
                    if (pendingSeekPositionMs >= 0L) {
                        previewPlayer.seekTo((int) pendingSeekPositionMs);
                        pendingSeekPositionMs = -1L;
                    }
                    previewPlayer.start();
                    previewPlaying = true;
                    long pos = Math.max(0L, previewPlayer.getCurrentPosition());
                    long total = resolvePreviewTotalDurationMs(previewPlayer);
                    float prog = total > 0L ? clamp((float) pos / (float) total, 0f, 1f) : 0f;
                    previewProgress = prog;
                    mainHandler.removeCallbacks(playbackProgressRunnable);
                    mainHandler.post(playbackProgressRunnable);
                    postToMain(() -> {
                        Listener l = listener;
                        if (l != null) {
                            l.onPreviewPlaybackStateChanged(true, prog, pos, total);
                        }
                    });
                    return;
                } catch (Exception e) {
                    Log.w(TAG, "Resuming existing preview player failed, recreating: " + e.getMessage());
                    releasePreviewPlayerLocked();
                }
            }
        }

        ensureWorker();
        Handler wh = workerHandler;
        if (wh == null) return;
        wh.post(this::prepareAndPlayPreviewOnWorker);
    }

    public void pausePreviewPlayback() {
        mainHandler.removeCallbacks(playbackProgressRunnable);
        long pos = 0L;
        long total = getElapsedMs();
        float prog = previewProgress;
        synchronized (lock) {
            if (previewPlayer != null) {
                try {
                    if (previewPlayer.isPlaying()) {
                        previewPlayer.pause();
                    }
                    pos = Math.max(0L, previewPlayer.getCurrentPosition());
                    total = resolvePreviewTotalDurationMs(previewPlayer);
                    prog = total > 0L ? clamp((float) pos / (float) total, 0f, 1f) : previewProgress;
                } catch (IllegalStateException ignored) {
                    releasePreviewPlayerLocked();
                }
            }
            previewPlaying = false;
            previewProgress = prog;
        }
        final long posEmit = pos;
        final long totalEmit = total;
        final float progEmit = prog;
        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onPreviewPlaybackStateChanged(false, progEmit, posEmit, totalEmit);
            }
        });
    }

    public void seekPreviewToFraction(float fraction) {
        float clamped = clamp(fraction, 0f, 1f);
        previewProgress = clamped;
        long total = getElapsedMs();
        long targetMs = (long) (total * clamped);
        synchronized (lock) {
            if (previewPlayer != null) {
                try {
                    long mpTotal = resolvePreviewTotalDurationMs(previewPlayer);
                    targetMs = (long) (mpTotal * clamped);
                    previewPlayer.seekTo((int) targetMs);
                    total = mpTotal;
                } catch (IllegalStateException e) {
                    pendingSeekPositionMs = targetMs;
                }
            } else {
                pendingSeekPositionMs = targetMs;
            }
        }
        final long finalPos = targetMs;
        final long finalTotal = total;
        final boolean isPlayingNow = previewPlaying;
        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onPreviewPlaybackStateChanged(isPlayingNow, clamped, finalPos, finalTotal);
            }
        });
    }

    public float cyclePlaybackSpeed() {
        float next = nextSpeedAfter(playbackSpeed);
        setPlaybackSpeed(next);
        return next;
    }

    public void setPlaybackSpeed(float speed) {
        float normalized = normalizeSpeed(speed);
        playbackSpeed = normalized;
        synchronized (lock) {
            if (previewPlayer != null) {
                applyPlaybackSpeed(previewPlayer, normalized);
            }
        }
        final float emitSpeed = normalized;
        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onPlaybackSpeedChanged(emitSpeed);
            }
        });
    }

    public interface StopCallback {
        void onStopped(@Nullable RecordedResult result);
    }

    public void stopAndFinalize(@Nullable StopCallback callback) {
        ensureWorker();
        Handler wh = workerHandler;
        if (wh == null) {
            if (callback != null) postToMain(() -> callback.onStopped(null));
            return;
        }
        wh.post(() -> {
            RecordedResult result = stopRecordingOnWorker(false);
            if (callback != null) {
                postToMain(() -> callback.onStopped(result));
            }
        });
    }

    public void cancelAndDiscard() {
        ensureWorker();
        Handler wh = workerHandler;
        if (wh == null) {
            cleanupSynchronously();
            return;
        }
        wh.post(() -> stopRecordingOnWorker(true));
    }

    public void release() {
        mainHandler.removeCallbacks(playbackProgressRunnable);
        Handler wh = workerHandler;
        if (wh != null) {
            wh.removeCallbacks(sampleRunnable);
            wh.post(() -> {
                stopRecordingOnWorker(true);
                quitWorkerThread();
            });
        } else {
            cleanupSynchronously();
        }
    }

    // -------------------------------------------------------------------------
    // Worker-thread recording operations
    // -------------------------------------------------------------------------

    private void startRecordingOnWorker() {
        synchronized (lock) {
            if (state != State.IDLE || mediaRecorder != null) {
                stopRecordingOnWorker(true);
            }
        }

        File outFile = new File(appContext.getCacheDir(), "voice_rec_" + System.currentTimeMillis() + ".aac");
        MediaRecorder recorder = null;
        try {
            AudioDeviceInfo preferredMic = AudioSwitchManager.Companion.resolvePreferredInputDevice(appContext);
            boolean useBtMic = preferredMic != null && (
                    preferredMic.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                            && preferredMic.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET)
            );
            if (useBtMic) {
                AudioSwitchManager.Companion.setBluetoothMicCaptureEnabled(appContext, true);
                bluetoothMicEnabled = true;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                recorder = new MediaRecorder(appContext);
            } else {
                recorder = createLegacyMediaRecorder();
            }

            recorder.setAudioSource(
                    useBtMic ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : MediaRecorder.AudioSource.MIC
            );
            // AAC_ADTS produces self-contained frames so paused snapshots can be previewed cleanly
            // while preserving the SAME MediaRecorder session for native pause/resume.
            recorder.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioEncodingBitRate(96000);
            recorder.setAudioSamplingRate(useBtMic ? 16000 : 44100);
            recorder.setOutputFile(outFile.getAbsolutePath());

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && preferredMic != null) {
                try {
                    recorder.setPreferredDevice(preferredMic);
                } catch (Exception e) {
                    Log.w(TAG, "Preferred mic fallback: " + e.getMessage());
                }
            }

            recorder.prepare();
            recorder.start();

            synchronized (lock) {
                mediaRecorder = recorder;
                currentOutputFile = outFile;
                sessionFinalizedForPreview = false;
                waveformSamples.clear();
                smoothedAmplitude = 0f;
                accumulatedDurationMs = 0L;
                segmentStartedElapsedRealtime = SystemClock.elapsedRealtime();
                lastReportedSeconds = 0;
                previewProgress = 0f;
                pendingSeekPositionMs = -1L;
                state = State.RECORDING;
            }

            postToMain(() -> {
                Listener l = listener;
                if (l != null) {
                    l.onStateChanged(State.RECORDING);
                    l.onDurationUpdated(0L, 0);
                    l.onPreviewPlaybackStateChanged(false, 0f, 0L, 0L);
                }
            });

            Handler wh = getWorkerHandler();
            if (wh != null) {
                wh.removeCallbacks(sampleRunnable);
                wh.postDelayed(sampleRunnable, AMPLITUDE_SAMPLE_INTERVAL_MS);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to start MediaRecorder: " + e.getMessage(), e);
            safeReleaseRecorder(recorder);
            disableBluetoothMicIfNeeded();
            safeDelete(outFile);
            synchronized (lock) {
                mediaRecorder = null;
                currentOutputFile = null;
                state = State.IDLE;
            }
            postToMain(() -> {
                Listener l = listener;
                if (l != null) {
                    l.onStateChanged(State.IDLE);
                    l.onError(e.getMessage() != null ? e.getMessage() : "Could not start audio recording");
                }
            });
        }
    }

    private void pauseRecordingOnWorker() {
        Handler wh = getWorkerHandler();
        if (wh != null) {
            wh.removeCallbacks(sampleRunnable);
        }

        final MediaRecorder recorder;
        synchronized (lock) {
            if (state != State.RECORDING || mediaRecorder == null) {
                return;
            }
            recorder = mediaRecorder;
            long delta = Math.max(0L, SystemClock.elapsedRealtime() - segmentStartedElapsedRealtime);
            accumulatedDurationMs += delta;
            segmentStartedElapsedRealtime = 0L;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                recorder.pause();
                synchronized (lock) {
                    state = State.PAUSED;
                    previewProgress = 0f;
                    pendingSeekPositionMs = -1L;
                }
            } catch (Exception e) {
                Log.w(TAG, "MediaRecorder.pause() failed, finalizing for preview: " + e.getMessage());
                finalizeRecorderKeepFileForPreviewLocked(recorder);
            }
        } else {
            // Safe pre-API 24 compatibility fallback: finalize current recording for preview/send
            finalizeRecorderKeepFileForPreviewLocked(recorder);
        }

        final long totalMs = getElapsedMs();
        final int totalSec = (int) (totalMs / 1000L);
        final float[] waveSnap;
        synchronized (lock) {
            waveSnap = copyWaveformLocked();
        }
        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onStateChanged(State.PAUSED);
                l.onDurationUpdated(totalMs, totalSec);
                l.onAmplitudeSample(0f, waveSnap);
                l.onPreviewPlaybackStateChanged(false, 0f, 0L, totalMs);
            }
        });
    }

    private void resumeRecordingOnWorker() {
        // Stop any active preview playback and release snapshot before resuming recorder
        stopPreviewInternal(false);
        deletePreviewSnapshot();

        final MediaRecorder recorder;
        final boolean finalized;
        synchronized (lock) {
            if (state != State.PAUSED) {
                return;
            }
            recorder = mediaRecorder;
            finalized = sessionFinalizedForPreview;
        }

        if (finalized || recorder == null) {
            notifyError("Resume is unavailable on this device version");
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                recorder.resume();
                synchronized (lock) {
                    segmentStartedElapsedRealtime = SystemClock.elapsedRealtime();
                    previewProgress = 0f;
                    pendingSeekPositionMs = -1L;
                    state = State.RECORDING;
                }

                final long totalMs = getElapsedMs();
                final int totalSec = (int) (totalMs / 1000L);
                postToMain(() -> {
                    Listener l = listener;
                    if (l != null) {
                        l.onPreviewPlaybackStateChanged(false, 0f, 0L, totalMs);
                        l.onStateChanged(State.RECORDING);
                        l.onDurationUpdated(totalMs, totalSec);
                    }
                });

                Handler wh = getWorkerHandler();
                if (wh != null) {
                    wh.removeCallbacks(sampleRunnable);
                    wh.postDelayed(sampleRunnable, AMPLITUDE_SAMPLE_INTERVAL_MS);
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to resume MediaRecorder: " + e.getMessage(), e);
                notifyError("Unable to resume recording");
            }
        } else {
            notifyError("Resume requires Android 7.0 or newer");
        }
    }

    private void prepareAndPlayPreviewOnWorker() {
        File sourceFile;
        boolean finalized;
        synchronized (lock) {
            if (state != State.PAUSED || currentOutputFile == null) {
                return;
            }
            sourceFile = currentOutputFile;
            finalized = sessionFinalizedForPreview;
        }

        if (!sourceFile.exists() || sourceFile.length() < MIN_VALID_FILE_BYTES) {
            notifyError("Recording is too short to preview");
            return;
        }

        File fileToPlay = sourceFile;
        if (!finalized) {
            File snapshot = copyFileToPreviewSnapshot(sourceFile);
            if (snapshot != null && snapshot.exists() && snapshot.length() >= MIN_VALID_FILE_BYTES) {
                fileToPlay = snapshot;
            }
        }

        final File finalPlayFile = fileToPlay;
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(
                    new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
            );
            mp.setDataSource(finalPlayFile.getAbsolutePath());
            mp.setOnPreparedListener(player -> {
                synchronized (lock) {
                    if (state != State.PAUSED || previewPlayer != player) {
                        try {
                            player.release();
                        } catch (Exception ignored) {}
                        return;
                    }
                }
                applyPlaybackSpeed(player, playbackSpeed);
                if (pendingSeekPositionMs >= 0L) {
                    try {
                        long dur = resolvePreviewTotalDurationMs(player);
                        player.seekTo((int) Math.min(pendingSeekPositionMs, dur));
                    } catch (Exception ignored) {}
                    pendingSeekPositionMs = -1L;
                }
                player.start();
                previewPlaying = true;
                long total = resolvePreviewTotalDurationMs(player);
                long pos = Math.max(0L, player.getCurrentPosition());
                float prog = total > 0L ? clamp((float) pos / (float) total, 0f, 1f) : 0f;
                previewProgress = prog;
                mainHandler.removeCallbacks(playbackProgressRunnable);
                mainHandler.post(playbackProgressRunnable);
                Listener l = listener;
                if (l != null) {
                    l.onPreviewPlaybackStateChanged(true, prog, pos, total);
                }
            });
            mp.setOnCompletionListener(player -> stopPreviewInternal(true));
            mp.setOnErrorListener((player, what, extra) -> {
                Log.w(TAG, "Preview MediaPlayer error what=" + what + " extra=" + extra);
                stopPreviewInternal(true);
                notifyError("Unable to play audio preview");
                return true;
            });

            synchronized (lock) {
                releasePreviewPlayerLocked();
                previewPlayer = mp;
            }
            mp.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "Failed to prepare preview playback: " + e.getMessage(), e);
            synchronized (lock) {
                releasePreviewPlayerLocked();
            }
            notifyError("Unable to preview recording");
        }
    }

    @Nullable
    private RecordedResult stopRecordingOnWorker(boolean discard) {
        Handler wh = getWorkerHandler();
        if (wh != null) {
            wh.removeCallbacks(sampleRunnable);
        }
        mainHandler.removeCallbacks(playbackProgressRunnable);

        MediaRecorder recorder;
        File output;
        long totalMs;
        float[] waveSnap;
        synchronized (lock) {
            releasePreviewPlayerLocked();
            previewPlaying = false;
            previewProgress = 0f;
            pendingSeekPositionMs = -1L;

            if (state == State.RECORDING && segmentStartedElapsedRealtime > 0L) {
                accumulatedDurationMs += Math.max(0L, SystemClock.elapsedRealtime() - segmentStartedElapsedRealtime);
                segmentStartedElapsedRealtime = 0L;
            }

            recorder = mediaRecorder;
            output = currentOutputFile;
            totalMs = Math.max(0L, accumulatedDurationMs);
            waveSnap = copyWaveformLocked();

            mediaRecorder = null;
            currentOutputFile = null;
            sessionFinalizedForPreview = false;
            accumulatedDurationMs = 0L;
            segmentStartedElapsedRealtime = 0L;
            lastReportedSeconds = 0;
            smoothedAmplitude = 0f;
            waveformSamples.clear();
            state = State.IDLE;
        }

        if (recorder != null) {
            try {
                recorder.stop();
            } catch (Exception e) {
                Log.w(TAG, "MediaRecorder.stop() warning: " + e.getMessage());
            } finally {
                safeReleaseRecorder(recorder);
            }
        }
        disableBluetoothMicIfNeeded();
        deletePreviewSnapshot();

        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onPreviewPlaybackStateChanged(false, 0f, 0L, 0L);
                l.onStateChanged(State.IDLE);
            }
        });

        if (discard || output == null) {
            safeDelete(output);
            return null;
        }

        if (!output.exists() || output.length() < MIN_VALID_FILE_BYTES || totalMs < MIN_VALID_DURATION_MS) {
            safeDelete(output);
            return null;
        }

        int durationSec = Math.max(1, Math.round(totalMs / 1000f));
        return new RecordedResult(output, totalMs, durationSec, waveSnap);
    }

    private void finalizeRecorderKeepFileForPreviewLocked(@NonNull MediaRecorder recorder) {
        try {
            recorder.stop();
        } catch (Exception e) {
            Log.w(TAG, "Fallback stop warning: " + e.getMessage());
        } finally {
            safeReleaseRecorder(recorder);
        }
        disableBluetoothMicIfNeeded();
        synchronized (lock) {
            mediaRecorder = null;
            sessionFinalizedForPreview = true;
            state = State.PAUSED;
            previewProgress = 0f;
            pendingSeekPositionMs = -1L;
        }
    }

    private void stopPreviewInternal(boolean resetProgress) {
        mainHandler.removeCallbacks(playbackProgressRunnable);
        synchronized (lock) {
            releasePreviewPlayerLocked();
            previewPlaying = false;
            if (resetProgress) {
                previewProgress = 0f;
                pendingSeekPositionMs = -1L;
            }
        }
        final long totalMs = getElapsedMs();
        final float progEmit = resetProgress ? 0f : previewProgress;
        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onPreviewPlaybackStateChanged(false, progEmit, 0L, totalMs);
            }
        });
    }

    private void releasePreviewPlayerLocked() {
        MediaPlayer mp = previewPlayer;
        previewPlayer = null;
        if (mp != null) {
            try {
                if (mp.isPlaying()) {
                    mp.stop();
                }
            } catch (Exception ignored) {}
            try {
                mp.release();
            } catch (Exception ignored) {}
        }
    }

    @Nullable
    private File copyFileToPreviewSnapshot(@NonNull File source) {
        deletePreviewSnapshot();
        File snapshot = new File(appContext.getCacheDir(), "voice_preview_" + System.currentTimeMillis() + ".aac");
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(snapshot)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
            previewSnapshotFile = snapshot;
            return snapshot;
        } catch (IOException e) {
            Log.w(TAG, "Failed to create preview snapshot: " + e.getMessage());
            safeDelete(snapshot);
            return null;
        }
    }

    private void deletePreviewSnapshot() {
        File snap = previewSnapshotFile;
        previewSnapshotFile = null;
        safeDelete(snap);
    }

    private void cleanupSynchronously() {
        synchronized (lock) {
            releasePreviewPlayerLocked();
            safeReleaseRecorder(mediaRecorder);
            mediaRecorder = null;
            safeDelete(currentOutputFile);
            currentOutputFile = null;
            deletePreviewSnapshot();
            state = State.IDLE;
            previewPlaying = false;
            waveformSamples.clear();
            accumulatedDurationMs = 0L;
            segmentStartedElapsedRealtime = 0L;
        }
        disableBluetoothMicIfNeeded();
    }

    private void disableBluetoothMicIfNeeded() {
        if (bluetoothMicEnabled) {
            bluetoothMicEnabled = false;
            try {
                AudioSwitchManager.Companion.setBluetoothMicCaptureEnabled(appContext, false);
            } catch (Exception ignored) {}
        }
    }

    private void ensureWorker() {
        synchronized (lock) {
            if (workerThread == null || !workerThread.isAlive()) {
                workerThread = new HandlerThread("OpenChatVoiceRecorder");
                workerThread.start();
                workerHandler = new Handler(workerThread.getLooper());
            }
        }
    }

    @Nullable
    private Handler getWorkerHandler() {
        synchronized (lock) {
            return workerHandler;
        }
    }

    private void quitWorkerThread() {
        synchronized (lock) {
            HandlerThread ht = workerThread;
            workerThread = null;
            workerHandler = null;
            if (ht != null) {
                ht.quitSafely();
            }
        }
    }

    private long resolvePreviewTotalDurationMs(@NonNull MediaPlayer mp) {
        long mpDur = 0L;
        try {
            mpDur = mp.getDuration();
        } catch (Exception ignored) {}
        long tracked = getElapsedMs();
        return mpDur > 0L ? Math.max(mpDur, tracked > 0L ? tracked / 2L : mpDur) : tracked;
    }

    private void applyPlaybackSpeed(@NonNull MediaPlayer mp, float speed) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                PlaybackParams params = mp.getPlaybackParams();
                params.setSpeed(speed);
                mp.setPlaybackParams(params);
            } catch (Exception e) {
                Log.w(TAG, "PlaybackParams speed update skipped: " + e.getMessage());
            }
        }
    }

    @NonNull
    private float[] copyWaveformLocked() {
        float[] copy = new float[waveformSamples.size()];
        for (int i = 0; i < waveformSamples.size(); i++) {
            copy[i] = waveformSamples.get(i);
        }
        return copy;
    }

    private void notifyError(@NonNull String message) {
        postToMain(() -> {
            Listener l = listener;
            if (l != null) {
                l.onError(message);
            }
        });
    }

    private void postToMain(@NonNull Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            mainHandler.post(runnable);
        }
    }

    private static void safeReleaseRecorder(@Nullable MediaRecorder recorder) {
        if (recorder != null) {
            try {
                recorder.reset();
            } catch (Exception ignored) {}
            try {
                recorder.release();
            } catch (Exception ignored) {}
        }
    }

    private static void safeDelete(@Nullable File file) {
        if (file != null && file.exists()) {
            try {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            } catch (Exception ignored) {}
        }
    }

    @SuppressWarnings("deprecation")
    private static MediaRecorder createLegacyMediaRecorder() {
        return new MediaRecorder();
    }

    // -------------------------------------------------------------------------
    // Pure static utilities (directly unit-testable)
    // -------------------------------------------------------------------------

    public static float normalizeAmplitude(int rawAmplitude) {
        if (rawAmplitude <= 0) {
            return 0f;
        }
        // Apply gentle square-root curve so conversational speech reads clearly on compact bars
        float linear = clamp(rawAmplitude / 18000f, 0f, 1f);
        return clamp((float) Math.pow(linear, 0.72), 0f, 1f);
    }

    public static float normalizeSpeed(float speed) {
        float closest = 1.0f;
        float minDiff = Float.MAX_VALUE;
        for (float candidate : SUPPORTED_SPEEDS) {
            float diff = Math.abs(candidate - speed);
            if (diff < minDiff) {
                minDiff = diff;
                closest = candidate;
            }
        }
        return closest;
    }

    public static float nextSpeedAfter(float currentSpeed) {
        float normalized = normalizeSpeed(currentSpeed);
        for (int i = 0; i < SUPPORTED_SPEEDS.length; i++) {
            if (Math.abs(SUPPORTED_SPEEDS[i] - normalized) < 0.05f) {
                return SUPPORTED_SPEEDS[(i + 1) % SUPPORTED_SPEEDS.length];
            }
        }
        return 1.0f;
    }

    @NonNull
    public static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return minutes + ":" + (seconds < 10 ? "0" + seconds : String.valueOf(seconds));
    }

    @NonNull
    public static String formatSpeedLabel(float speed) {
        float normalized = normalizeSpeed(speed);
        if (Math.abs(normalized - Math.round(normalized)) < 0.01f) {
            return Math.round(normalized) + "x";
        }
        return normalized + "x";
    }

    public static boolean isValidAudioFile(@Nullable File file, long durationMs) {
        return file != null
                && file.exists()
                && file.length() >= MIN_VALID_FILE_BYTES
                && durationMs >= MIN_VALID_DURATION_MS;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
