package com.msi.openchat.feature.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Native Java Canvas-based waveform visualizer for WhatsApp-style voice recording and preview playback.
 * <p>
 * Supports two rendering modes:
 * <ul>
 *   <li><b>Live recording mode</b>: scrolls recorded amplitude bars from right to left using
 *       real-time samples pushed from {@code MediaRecorder.getMaxAmplitude()}.</li>
 *   <li><b>Playback / paused preview mode</b>: resamples the entire retained recording session
 *       across the full view width with fine capsule bars, silence dots, played/unplayed colors,
 *       and an interactive circular scrubber thumb that supports tap and horizontal drag seeking.</li>
 * </ul>
 */
public class AudioWaveformView extends View {

    public interface OnSeekListener {
        void onSeekChanged(float fraction);

        void onSeekFinished(float fraction);
    }

    private static final int MAX_LIVE_SAMPLES = 1800; // ~108s at 60ms interval, then downsampled safely
    private static final float SILENCE_THRESHOLD = 0.045f;

    private final float density;
    private final float barWidthPx;
    private final float barGapPx;
    private final float dotRadiusPx;
    private final float thumbRadiusPx;
    private final float thumbHaloRadiusPx;
    private final float cornerRadiusPx;
    private final RectF barRect = new RectF();

    private final Paint playedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unplayedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final List<Float> recordedSamples = new ArrayList<>();
    private float[] cachedResampled = new float[0];
    private int cachedSlotCount = -1;
    private boolean liveMode = true;
    private float progress = 0f;
    private boolean isDragging = false;
    private boolean seekEnabled = false;

    @Nullable
    private OnSeekListener onSeekListener;

    public AudioWaveformView(@NonNull Context context) {
        this(context, null);
    }

    public AudioWaveformView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AudioWaveformView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        barWidthPx = 2.2f * density;
        barGapPx = 2.4f * density;
        dotRadiusPx = 1.15f * density;
        thumbRadiusPx = 4.8f * density;
        thumbHaloRadiusPx = 9.0f * density;
        cornerRadiusPx = 999f;

        int accentColor = ContextCompat.getColor(context, R.color.color_composer_action_bg);
        int mutedColor = ColorUtils.setAlphaComponent(
                ContextCompat.getColor(context, R.color.color_composer_hint),
                128
        );

        playedPaint.setStyle(Paint.Style.FILL);
        playedPaint.setColor(accentColor);

        unplayedPaint.setStyle(Paint.Style.FILL);
        unplayedPaint.setColor(mutedColor);

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(accentColor);

        thumbHaloPaint.setStyle(Paint.Style.FILL);
        thumbHaloPaint.setColor(ColorUtils.setAlphaComponent(accentColor, 56));

        setFocusable(true);
        setClickable(true);
        setContentDescription(context.getString(R.string.chat_voice_waveform_cd));
    }

    public void setOnSeekListener(@Nullable OnSeekListener listener) {
        this.onSeekListener = listener;
    }

    public void setColors(@ColorInt int playedColor, @ColorInt int unplayedColor) {
        setColors(playedColor, unplayedColor, playedColor);
    }

    public void setColors(@ColorInt int playedColor, @ColorInt int unplayedColor, @ColorInt int thumbColor) {
        boolean changed = playedPaint.getColor() != playedColor
                || unplayedPaint.getColor() != unplayedColor
                || thumbPaint.getColor() != thumbColor;
        if (changed) {
            playedPaint.setColor(playedColor);
            unplayedPaint.setColor(unplayedColor);
            thumbPaint.setColor(thumbColor);
            thumbHaloPaint.setColor(ColorUtils.setAlphaComponent(thumbColor, 56));
            invalidate();
        }
    }

    /**
     * Switches between scrolling live capture mode and full-session playback scrubber mode.
     */
    public void setLiveMode(boolean liveMode) {
        if (this.liveMode != liveMode) {
            this.liveMode = liveMode;
            this.seekEnabled = !liveMode;
            invalidateCache();
            invalidate();
        }
    }

    public boolean isLiveMode() {
        return liveMode;
    }

    public void setSeekEnabled(boolean enabled) {
        this.seekEnabled = enabled;
    }

    public float getProgress() {
        return progress;
    }

    public void setProgress(float value) {
        float clamped = clamp(value, 0f, 1f);
        if (Math.abs(progress - clamped) > 0.001f) {
            progress = clamped;
            invalidate();
        }
    }

    public void pushAmplitude(float normalized) {
        float clamped = clamp(normalized, 0f, 1f);
        if (recordedSamples.size() >= MAX_LIVE_SAMPLES) {
            compressHistoryInHalf();
        }
        recordedSamples.add(clamped);
        invalidateCache();
        invalidate();
    }

    public void setWaveformData(@Nullable float[] samples) {
        recordedSamples.clear();
        if (samples != null) {
            for (float s : samples) {
                recordedSamples.add(clamp(s, 0f, 1f));
            }
        }
        invalidateCache();
        invalidate();
    }

    public void setWaveformData(@Nullable List<Float> samples) {
        recordedSamples.clear();
        if (samples != null) {
            for (Float s : samples) {
                if (s != null) {
                    recordedSamples.add(clamp(s, 0f, 1f));
                }
            }
        }
        invalidateCache();
        invalidate();
    }

    public int sampleCount() {
        return recordedSamples.size();
    }

    @NonNull
    public float[] getSamplesSnapshot() {
        float[] copy = new float[recordedSamples.size()];
        for (int i = 0; i < recordedSamples.size(); i++) {
            copy[i] = recordedSamples.get(i);
        }
        return copy;
    }

    public void reset() {
        recordedSamples.clear();
        progress = 0f;
        isDragging = false;
        invalidateCache();
        invalidate();
    }

    private void compressHistoryInHalf() {
        int newSize = recordedSamples.size() / 2;
        List<Float> compacted = new ArrayList<>(newSize);
        for (int i = 0; i < newSize; i++) {
            float a = recordedSamples.get(i * 2);
            float b = (i * 2 + 1 < recordedSamples.size()) ? recordedSamples.get(i * 2 + 1) : a;
            compacted.add(Math.max(a, b));
        }
        recordedSamples.clear();
        recordedSamples.addAll(compacted);
    }

    private void invalidateCache() {
        cachedSlotCount = -1;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);

        int padLeft = getPaddingLeft();
        int padRight = getPaddingRight();
        int padTop = getPaddingTop();
        int padBottom = getPaddingBottom();

        float availableWidth = getWidth() - padLeft - padRight;
        float availableHeight = getHeight() - padTop - padBottom;
        if (availableWidth <= 0f || availableHeight <= 0f) {
            return;
        }

        float thumbInset = liveMode ? 0f : thumbRadiusPx + density;
        float trackLeft = padLeft + thumbInset;
        float trackRight = getWidth() - padRight - thumbInset;
        float trackWidth = Math.max(barWidthPx, trackRight - trackLeft);

        float step = barWidthPx + barGapPx;
        int slotCount = Math.max(1, (int) Math.floor((trackWidth + barGapPx) / step));
        float usedWidth = slotCount * barWidthPx + Math.max(0, slotCount - 1) * barGapPx;
        float startX = trackLeft + Math.max(0f, (trackWidth - usedWidth) / 2f);
        float centerY = padTop + availableHeight / 2f;
        float maxHalfHeight = Math.max(dotRadiusPx, (availableHeight - 4f * density) / 2f);

        if (liveMode) {
            drawLiveBars(canvas, startX, step, slotCount, centerY, maxHalfHeight);
        } else {
            drawPlaybackBars(canvas, startX, usedWidth, step, slotCount, centerY, maxHalfHeight);
        }
    }

    private void drawLiveBars(
            Canvas canvas,
            float startX,
            float step,
            int slotCount,
            float centerY,
            float maxHalfHeight
    ) {
        int size = recordedSamples.size();
        int startIndex = Math.max(0, size - slotCount);
        int emptyLeadingSlots = Math.max(0, slotCount - size);

        for (int slot = 0; slot < slotCount; slot++) {
            float x = startX + slot * step;
            float cx = x + barWidthPx / 2f;
            if (slot < emptyLeadingSlots) {
                canvas.drawCircle(cx, centerY, dotRadiusPx, unplayedPaint);
            } else {
                int sampleIdx = startIndex + (slot - emptyLeadingSlots);
                float amp = (sampleIdx >= 0 && sampleIdx < size) ? recordedSamples.get(sampleIdx) : 0f;
                drawSingleBarOrDot(canvas, x, cx, centerY, maxHalfHeight, amp, playedPaint);
            }
        }
    }

    private void drawPlaybackBars(
            Canvas canvas,
            float startX,
            float usedWidth,
            float step,
            int slotCount,
            float centerY,
            float maxHalfHeight
    ) {
        if (cachedSlotCount != slotCount) {
            cachedResampled = resampleToSlots(slotCount);
            cachedSlotCount = slotCount;
        }

        float thumbX = startX + usedWidth * progress;

        for (int slot = 0; slot < slotCount; slot++) {
            float x = startX + slot * step;
            float cx = x + barWidthPx / 2f;
            float amp = (slot < cachedResampled.length) ? cachedResampled[slot] : 0f;
            boolean isPlayed = progress > 0f && cx <= thumbX;
            Paint paint = isPlayed ? playedPaint : unplayedPaint;
            drawSingleBarOrDot(canvas, x, cx, centerY, maxHalfHeight, amp, paint);
        }

        // Draw circular scrubber thumb matching the reference image
        float clampedThumbX = clamp(thumbX, startX, startX + usedWidth);
        if (isDragging) {
            canvas.drawCircle(clampedThumbX, centerY, thumbHaloRadiusPx, thumbHaloPaint);
        }
        canvas.drawCircle(clampedThumbX, centerY, thumbRadiusPx, thumbPaint);
    }

    private void drawSingleBarOrDot(
            Canvas canvas,
            float left,
            float cx,
            float centerY,
            float maxHalfHeight,
            float amp,
            Paint paint
    ) {
        if (amp <= SILENCE_THRESHOLD) {
            canvas.drawCircle(cx, centerY, dotRadiusPx, paint);
            return;
        }
        float curved = (float) Math.pow(amp, 0.78);
        float halfH = Math.max(dotRadiusPx, dotRadiusPx + (maxHalfHeight - dotRadiusPx) * curved);
        barRect.set(left, centerY - halfH, left + barWidthPx, centerY + halfH);
        canvas.drawRoundRect(barRect, cornerRadiusPx, cornerRadiusPx, paint);
    }

    private float[] resampleToSlots(int slotCount) {
        float[] result = new float[slotCount];
        int size = recordedSamples.size();
        if (size == 0) {
            Arrays.fill(result, 0f);
            return result;
        }
        if (size == 1) {
            Arrays.fill(result, recordedSamples.get(0));
            return result;
        }

        for (int slot = 0; slot < slotCount; slot++) {
            float startF = (slot * (float) size) / slotCount;
            float endF = ((slot + 1) * (float) size) / slotCount;
            int startIdx = clampInt((int) Math.floor(startF), 0, size - 1);
            int endIdx = clampInt((int) Math.ceil(endF), startIdx + 1, size);
            float peak = 0f;
            float sum = 0f;
            int count = 0;
            for (int i = startIdx; i < endIdx; i++) {
                float v = recordedSamples.get(i);
                if (v > peak) peak = v;
                sum += v;
                count++;
            }
            float avg = count > 0 ? sum / count : 0f;
            // Blend peak and average so speech spikes remain crisp while silence stays dotted
            result[slot] = peak * 0.72f + avg * 0.28f;
        }
        return result;
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        if (!seekEnabled || liveMode) {
            return super.onTouchEvent(event);
        }

        float padLeft = getPaddingLeft() + thumbRadiusPx;
        float padRight = getPaddingRight() + thumbRadiusPx;
        float trackWidth = getWidth() - padLeft - padRight;
        if (trackWidth <= 0f) {
            return super.onTouchEvent(event);
        }

        float fraction = clamp((event.getX() - padLeft) / trackWidth, 0f, 1f);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                isDragging = true;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                progress = fraction;
                invalidate();
                if (onSeekListener != null) {
                    onSeekListener.onSeekChanged(fraction);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (isDragging) {
                    progress = fraction;
                    invalidate();
                    if (onSeekListener != null) {
                        onSeekListener.onSeekChanged(fraction);
                    }
                    return true;
                }
                break;

            case MotionEvent.ACTION_UP:
                if (isDragging) {
                    isDragging = false;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    progress = fraction;
                    invalidate();
                    if (onSeekListener != null) {
                        onSeekListener.onSeekChanged(fraction);
                        onSeekListener.onSeekFinished(fraction);
                    }
                    performClick();
                    return true;
                }
                break;

            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                invalidate();
                return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // Subtle helper for tests or external styling
    public int getPlayedColor() {
        return playedPaint.getColor();
    }

    public int getUnplayedColor() {
        return unplayedPaint.getColor();
    }

    public int getThumbColor() {
        return thumbPaint.getColor();
    }

    public int getDefaultAccentFallback() {
        return Color.parseColor("#00A884");
    }
}
