package com.msi.openchat.feature.voice;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.example.R;
import com.example.databinding.FragmentChatBinding;
import com.msi.openchat.core.theme.ResolvedTheme;

/**
 * Pure native Java controller that binds, animates, and themes the WhatsApp-style
 * bottom voice recording panel inside {@code fragment_chat.xml}.
 */
public class VoiceRecordingPanelController {

    public interface Actions {
        void onPlayPausePreviewClick();

        void onCycleSpeedClick();

        void onDeleteClick();

        void onPauseResumeClick();

        void onSendClick();

        void onWaveformSeekChanged(float fraction);

        void onWaveformSeekFinished(float fraction);
    }

    private final Context context;
    private final LinearLayout panelRoot;
    private final View inputBar;
    private final ImageButton btnPlayPause;
    private final AudioWaveformView waveformView;
    private final TextView textDuration;
    private final FrameLayout btnSpeed;
    private final ImageView imgSpeedRing;
    private final TextView textSpeed;
    private final ImageButton btnDelete;
    private final LinearLayout btnPauseResume;
    private final ImageView iconPauseResume;
    private final TextView textPauseResume;
    private final ImageButton btnSend;

    private final float density;
    private boolean panelVisible = false;
    private boolean lastPausedState = false;
    private boolean lastPreviewPlaying = false;

    public VoiceRecordingPanelController(@NonNull FragmentChatBinding binding, @NonNull Actions actions) {
        this.context = binding.getRoot().getContext();
        this.density = context.getResources().getDisplayMetrics().density;

        this.panelRoot = binding.layoutRecordingBar;
        this.inputBar = binding.layoutInputBar;
        this.btnPlayPause = binding.btnRecordingPlayPause;
        this.waveformView = binding.waveformLiveRecording;
        this.textDuration = binding.textRecordingDuration;
        this.btnSpeed = binding.btnRecordingSpeed;
        this.imgSpeedRing = binding.imgRecordingSpeedRing;
        this.textSpeed = binding.textRecordingSpeed;
        this.btnDelete = binding.btnCancelRecording;
        this.btnPauseResume = binding.btnRecordingPauseResume;
        this.iconPauseResume = binding.iconRecordingPauseResume;
        this.textPauseResume = binding.textRecordingPauseResume;
        this.btnSend = binding.btnSendRecording;

        btnPlayPause.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            actions.onPlayPausePreviewClick();
        });

        btnSpeed.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            actions.onCycleSpeedClick();
        });

        btnDelete.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            actions.onDeleteClick();
        });

        btnPauseResume.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            actions.onPauseResumeClick();
        });

        btnSend.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            actions.onSendClick();
        });

        waveformView.setOnSeekListener(new AudioWaveformView.OnSeekListener() {
            @Override
            public void onSeekChanged(float fraction) {
                actions.onWaveformSeekChanged(fraction);
            }

            @Override
            public void onSeekFinished(float fraction) {
                actions.onWaveformSeekFinished(fraction);
            }
        });
    }

    public void applyTheme(@NonNull ResolvedTheme resolved) {
        int bgBase = resolved.getChat().getComposerBg();
        int accent = resolved.getChat().getComposerSendBg();
        int onAccent = pickBestContrastOn(accent);
        int textPrimary = resolved.getChat().getComposerText();
        int errorColor = resolved.getGlobal().getError();
        boolean isDark = resolved.isDark();

        // Rounded top surface panel (no CardView)
        int panelColor = isDark ? blendColors(bgBase, Color.BLACK, 0.22f) : bgBase;
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setShape(GradientDrawable.RECTANGLE);
        panelBg.setColor(panelColor);
        float topR = 22f * density;
        panelBg.setCornerRadii(new float[]{topR, topR, topR, topR, 0f, 0f, 0f, 0f});
        panelRoot.setBackground(panelBg);

        // Waveform & top row tints
        int unplayedBars = ColorUtils.setAlphaComponent(textPrimary, isDark ? 96 : 86);
        waveformView.setColors(accent, unplayedBars, accent);
        btnPlayPause.setImageTintList(ColorStateList.valueOf(textPrimary));
        textDuration.setTextColor(textPrimary);
        imgSpeedRing.setImageTintList(ColorStateList.valueOf(textPrimary));
        textSpeed.setTextColor(textPrimary);

        // Circular Delete button (translucent error-tinted circle + crisp coral icon)
        int deleteFill = ColorUtils.setAlphaComponent(errorColor, isDark ? 44 : 30);
        int deleteRipple = ColorUtils.setAlphaComponent(errorColor, 64);
        btnDelete.setBackground(buildOvalRipple(deleteFill, deleteRipple));
        btnDelete.setImageTintList(ColorStateList.valueOf(errorColor));

        // Wide Pause/Resume pill (subtle accent-tinted surface matching reference green pill)
        int pillFill = isDark
                ? ColorUtils.setAlphaComponent(accent, 42)
                : ColorUtils.setAlphaComponent(accent, 28);
        int pillRipple = ColorUtils.setAlphaComponent(accent, 64);
        btnPauseResume.setBackground(buildPillRipple(pillFill, pillRipple));
        int pillFg = isDark ? ColorUtils.blendARGB(accent, Color.WHITE, 0.45f) : ColorUtils.blendARGB(accent, Color.BLACK, 0.32f);
        iconPauseResume.setImageTintList(ColorStateList.valueOf(pillFg));
        textPauseResume.setTextColor(textPrimary);

        // Circular Send button (solid vibrant accent circle + high-contrast send icon)
        int sendRipple = ColorUtils.setAlphaComponent(onAccent, 72);
        btnSend.setBackground(buildOvalRipple(accent, sendRipple));
        btnSend.setImageTintList(ColorStateList.valueOf(onAccent));
    }

    public void renderState(
            @NonNull VoiceRecordingManager.State recState,
            long elapsedMs,
            long previewPositionMs,
            @NonNull float[] waveformSnapshot,
            boolean isPreviewPlaying,
            float previewProgress,
            float playbackSpeed
    ) {
        if (recState == VoiceRecordingManager.State.IDLE) {
            hidePanel();
            return;
        }

        showPanel();

        boolean isPaused = (recState == VoiceRecordingManager.State.PAUSED);

        // Update waveform mode and data
        waveformView.setLiveMode(!isPaused);
        if (waveformSnapshot.length > 0) {
            waveformView.setWaveformData(waveformSnapshot);
        } else if (!isPaused) {
            waveformView.setWaveformData(new float[0]);
        }

        if (isPaused) {
            waveformView.setProgress(previewProgress);
            waveformView.setSeekEnabled(true);
            long displayMs = (isPreviewPlaying || previewProgress > 0.001f) ? previewPositionMs : elapsedMs;
            textDuration.setText(VoiceRecordingManager.formatDuration(displayMs));
        } else {
            waveformView.setProgress(0f);
            waveformView.setSeekEnabled(false);
            textDuration.setText(VoiceRecordingManager.formatDuration(elapsedMs));
        }

        // Play / Pause preview icon
        if (isPreviewPlaying != lastPreviewPlaying) {
            lastPreviewPlaying = isPreviewPlaying;
            btnPlayPause.setImageResource(isPreviewPlaying ? R.drawable.ic_pause_24 : R.drawable.ic_play_24);
            btnPlayPause.setContentDescription(context.getString(
                    isPreviewPlaying ? R.string.chat_voice_pause_preview_cd : R.string.chat_voice_play_preview_cd
            ));
        }
        btnPlayPause.setAlpha(isPaused ? 1.0f : 0.72f);

        // Speed badge label
        String speedLabel = VoiceRecordingManager.formatSpeedLabel(playbackSpeed);
        textSpeed.setText(speedLabel);
        btnSpeed.setContentDescription(context.getString(R.string.chat_voice_speed_preview_cd, speedLabel));

        // Center Pause / Resume pill
        if (isPaused != lastPausedState) {
            lastPausedState = isPaused;
            if (isPaused) {
                iconPauseResume.setImageResource(R.drawable.ic_mic_24);
                textPauseResume.setText(R.string.chat_voice_resume);
                btnPauseResume.setContentDescription(context.getString(R.string.chat_voice_resume_cd));
            } else {
                iconPauseResume.setImageResource(R.drawable.ic_pause_24);
                textPauseResume.setText(R.string.chat_voice_pause);
                btnPauseResume.setContentDescription(context.getString(R.string.chat_voice_pause_cd));
            }
            btnPauseResume.animate().cancel();
            btnPauseResume.setScaleX(0.95f);
            btnPauseResume.setScaleY(0.95f);
            btnPauseResume.animate().scaleX(1f).scaleY(1f).setDuration(140L).start();
        }
    }

    public void showPanel() {
        if (panelVisible && panelRoot.getVisibility() == View.VISIBLE) {
            if (inputBar.getVisibility() != View.GONE) {
                inputBar.setVisibility(View.GONE);
            }
            return;
        }
        panelVisible = true;
        inputBar.setVisibility(View.GONE);
        panelRoot.animate().cancel();
        panelRoot.setVisibility(View.VISIBLE);
        panelRoot.setAlpha(0f);
        panelRoot.setTranslationY(24f * density);
        panelRoot.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(210L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    public void hidePanel() {
        if (!panelVisible && panelRoot.getVisibility() == View.GONE) {
            return;
        }
        panelVisible = false;
        lastPausedState = false;
        lastPreviewPlaying = false;
        waveformView.reset();
        panelRoot.animate().cancel();
        panelRoot.animate()
                .alpha(0f)
                .translationY(20f * density)
                .setDuration(150L)
                .withEndAction(() -> {
                    panelRoot.setVisibility(View.GONE);
                    panelRoot.setAlpha(1f);
                    panelRoot.setTranslationY(0f);
                    inputBar.setVisibility(View.VISIBLE);
                })
                .start();
    }

    public void resetImmediate() {
        panelVisible = false;
        lastPausedState = false;
        lastPreviewPlaying = false;
        panelRoot.animate().cancel();
        panelRoot.setVisibility(View.GONE);
        panelRoot.setAlpha(1f);
        panelRoot.setTranslationY(0f);
        waveformView.reset();
        btnPlayPause.setImageResource(R.drawable.ic_play_24);
        iconPauseResume.setImageResource(R.drawable.ic_pause_24);
        textPauseResume.setText(R.string.chat_voice_pause);
        textDuration.setText(R.string.chat_voice_duration_initial);
        textSpeed.setText("1x");
    }

    private RippleDrawable buildOvalRipple(@ColorInt int fillColor, @ColorInt int rippleColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fillColor);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null);
    }

    private RippleDrawable buildPillRipple(@ColorInt int fillColor, @ColorInt int rippleColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(fillColor);
        shape.setCornerRadius(26f * density);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null);
    }

    private static int blendColors(@ColorInt int base, @ColorInt int tint, float ratio) {
        return ColorUtils.blendARGB(base, tint, ratio);
    }

    private static int pickBestContrastOn(@ColorInt int backgroundColor) {
        double lum = ColorUtils.calculateLuminance(backgroundColor);
        return lum > 0.42 ? Color.parseColor("#0B141A") : Color.WHITE;
    }
}
