package com.msi.openchat.feature.voice;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.example.databinding.FragmentChatBinding;
import com.msi.openchat.core.theme.ResolvedTheme;

/**
 * Pure native Java controller implementing WhatsApp-style press-and-hold voice recording:
 * <ul>
 *   <li>Short tap (&lt; {@value #HOLD_ACTIVATION_DELAY_MS}ms) starts recording directly into the
 *       two-row locked recording panel.</li>
 *   <li>Hold press shows the floating hold bar ({@code 0:00  &lt; Slide to cancel}), tall vertical
 *       lock capsule with bouncing upward chevron, and enlarged circular mic bubble — all synced
 *       to {@link ResolvedTheme}.</li>
 *   <li>Swipe left cancels and discards recording with progressive error tinting.</li>
 *   <li>Swipe up locks recording and opens the two-row bottom panel seamlessly (same session).</li>
 *   <li>Release sends immediately.</li>
 * </ul>
 */
public class VoiceHoldGestureController {

    public interface Actions {
        boolean hasTextInComposer();

        boolean hasMicPermission();

        void requestMicPermission();

        void onBeforeStartRecording();

        boolean onStartHoldRecording();

        void onLockToBottomPanel();

        void onCancelRecording();

        void onReleaseToSend();
    }

    public static final long HOLD_ACTIVATION_DELAY_MS = 220L;
    public static final float CANCEL_THRESHOLD_DP = 104f;
    public static final float LOCK_THRESHOLD_DP = 76f;

    private final Context context;
    private final float density;
    private final float cancelThresholdPx;
    private final float lockThresholdPx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final LinearLayout holdBar;
    private final View dotHoldRecording;
    private final TextView textHoldDuration;
    private final LinearLayout slideCancelContainer;
    private final ImageView iconSlideChevron;
    private final TextView textSlideCancel;

    private final LinearLayout lockPill;
    private final ImageView iconLock;
    private final ImageView iconLockChevron;

    private final FrameLayout micBubble;
    private final ImageView iconMicBubble;

    private final Actions actions;

    @ColorInt
    private int accentColor = Color.parseColor("#00A884");
    @ColorInt
    private int errorColor = Color.parseColor("#EF5350");
    @ColorInt
    private int textColor = Color.WHITE;
    @ColorInt
    private int hintColor = Color.parseColor("#B0BEC5");
    @ColorInt
    private int onAccentColor = Color.parseColor("#0B141A");

    private ObjectAnimator chevronBounceAnim;
    private ObjectAnimator dotPulseAnim;

    private boolean touchTracking = false;
    private boolean holdOverlayActive = false;
    private boolean recordingStarted = false;
    private boolean resolvedByGesture = false;
    private float startRawX = 0f;
    private float startRawY = 0f;
    private long downTimeMs = 0L;
    private int currentBottomInsetPx = 0;
    private View activeAnchorView;

    private final Runnable holdActivationRunnable = new Runnable() {
        @Override
        public void run() {
            if (!touchTracking || resolvedByGesture || actions.hasTextInComposer()) {
                return;
            }
            if (!actions.hasMicPermission()) {
                touchTracking = false;
                actions.requestMicPermission();
                return;
            }
            actions.onBeforeStartRecording();
            recordingStarted = actions.onStartHoldRecording();
            if (recordingStarted) {
                holdOverlayActive = true;
                if (activeAnchorView != null) {
                    activeAnchorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
                showHoldOverlay();
            } else {
                touchTracking = false;
            }
        }
    };

    public VoiceHoldGestureController(@NonNull FragmentChatBinding binding, @NonNull Actions actions) {
        this.context = binding.getRoot().getContext();
        this.density = context.getResources().getDisplayMetrics().density;
        this.cancelThresholdPx = CANCEL_THRESHOLD_DP * density;
        this.lockThresholdPx = LOCK_THRESHOLD_DP * density;
        this.actions = actions;

        this.holdBar = binding.layoutHoldRecordingBar;
        this.dotHoldRecording = binding.dotHoldRecording;
        this.textHoldDuration = binding.textHoldRecordingDuration;
        this.slideCancelContainer = binding.layoutHoldSlideCancel;
        this.iconSlideChevron = binding.iconHoldSlideChevron;
        this.textSlideCancel = binding.textHoldSlideCancel;

        this.lockPill = binding.layoutRecordingLockPill;
        this.iconLock = binding.iconRecordingLock;
        this.iconLockChevron = binding.iconRecordingLockChevron;

        this.micBubble = binding.layoutHoldMicBubble;
        this.iconMicBubble = binding.iconHoldMicBubble;
    }

    public boolean isHoldOverlayActive() {
        return holdOverlayActive;
    }

    public void applyTheme(@NonNull ResolvedTheme resolved) {
        boolean isDark = resolved.isDark();
        int composerBg = resolved.getChat().getComposerBg();
        int inputBg = resolved.getChat().getComposerInputBg();
        int strokeColor = resolved.getChat().getComposerInputBorder();

        this.accentColor = resolved.getChat().getComposerSendBg();
        this.errorColor = resolved.getGlobal().getError();
        this.textColor = resolved.getChat().getComposerText();
        this.hintColor = resolved.getChat().getComposerHint();
        this.onAccentColor = pickBestContrastOn(accentColor);

        int surfaceColor = isDark
                ? ColorUtils.blendARGB(inputBg, composerBg, 0.35f)
                : inputBg;

        // Horizontal hold pill background
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setColor(surfaceColor);
        pillBg.setCornerRadius(28f * density);
        pillBg.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(strokeColor, isDark ? 90 : 120));
        holdBar.setBackground(pillBg);

        dotHoldRecording.setBackgroundTintList(ColorStateList.valueOf(errorColor));
        textHoldDuration.setTextColor(textColor);
        iconSlideChevron.setImageTintList(ColorStateList.valueOf(hintColor));
        textSlideCancel.setTextColor(hintColor);

        // Vertical lock capsule background
        GradientDrawable lockBg = new GradientDrawable();
        lockBg.setShape(GradientDrawable.RECTANGLE);
        lockBg.setColor(surfaceColor);
        lockBg.setCornerRadius(26f * density);
        lockBg.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(strokeColor, isDark ? 90 : 120));
        lockPill.setBackground(lockBg);

        iconLock.setImageTintList(ColorStateList.valueOf(textColor));
        iconLockChevron.setImageTintList(ColorStateList.valueOf(hintColor));

        // Enlarged circular mic bubble background
        GradientDrawable micBg = new GradientDrawable();
        micBg.setShape(GradientDrawable.OVAL);
        micBg.setColor(accentColor);
        micBubble.setBackground(micBg);
        iconMicBubble.setImageTintList(ColorStateList.valueOf(onAccentColor));
    }

    public void updateBottomInset(int bottomInsetPx) {
        this.currentBottomInsetPx = Math.max(0, bottomInsetPx);
        applyBottomMargin(holdBar, currentBottomInsetPx + Math.round(12f * density));
        applyBottomMargin(micBubble, currentBottomInsetPx);
        applyBottomMargin(lockPill, currentBottomInsetPx + Math.round(56f * density));
    }

    public void updateDuration(long elapsedMs) {
        if (holdOverlayActive) {
            textHoldDuration.setText(VoiceRecordingManager.formatDuration(elapsedMs));
        }
    }

    public void updateAmplitude(float normalizedAmplitude) {
        if (!holdOverlayActive) return;
        float clamped = Math.max(0f, Math.min(1f, normalizedAmplitude));
        float pulseScale = 1.0f + clamped * 0.08f;
        micBubble.setScaleX(pulseScale);
        micBubble.setScaleY(pulseScale);
    }

    /**
     * Handles touch events on the composer Send/Mic button.
     * Returns {@code false} whenever text is present so normal text send clicks proceed untouched.
     */
    public boolean onMicButtonTouch(@NonNull View view, @NonNull MotionEvent event) {
        if (actions.hasTextInComposer() && !touchTracking) {
            return false;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (actions.hasTextInComposer()) {
                    return false;
                }
                activeAnchorView = view;
                touchTracking = true;
                holdOverlayActive = false;
                recordingStarted = false;
                resolvedByGesture = false;
                startRawX = event.getRawX();
                startRawY = event.getRawY();
                downTimeMs = System.currentTimeMillis();

                mainHandler.removeCallbacks(holdActivationRunnable);
                mainHandler.postDelayed(holdActivationRunnable, HOLD_ACTIVATION_DELAY_MS);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!touchTracking || resolvedByGesture) {
                    return true;
                }
                float dx = event.getRawX() - startRawX;
                float dy = event.getRawY() - startRawY;

                // Promote immediately to hold mode if the user starts dragging left/up past slop
                if (!holdOverlayActive && (Math.abs(dx) > 10f * density || Math.abs(dy) > 10f * density)) {
                    mainHandler.removeCallbacks(holdActivationRunnable);
                    if (!actions.hasMicPermission()) {
                        touchTracking = false;
                        actions.requestMicPermission();
                        return true;
                    }
                    actions.onBeforeStartRecording();
                    recordingStarted = actions.onStartHoldRecording();
                    if (!recordingStarted) {
                        touchTracking = false;
                        return true;
                    }
                    holdOverlayActive = true;
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    showHoldOverlay();
                }

                if (!holdOverlayActive) {
                    return true;
                }

                applyDragFeedback(dx, dy);

                if (evaluateGestureAction(dx, dy, cancelThresholdPx, lockThresholdPx) == GestureAction.CANCEL) {
                    resolvedByGesture = true;
                    touchTracking = false;
                    mainHandler.removeCallbacks(holdActivationRunnable);
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    hideHoldOverlay(true);
                    actions.onCancelRecording();
                } else if (evaluateGestureAction(dx, dy, cancelThresholdPx, lockThresholdPx) == GestureAction.LOCK) {
                    resolvedByGesture = true;
                    touchTracking = false;
                    mainHandler.removeCallbacks(holdActivationRunnable);
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    hideHoldOverlay(false);
                    actions.onLockToBottomPanel();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mainHandler.removeCallbacks(holdActivationRunnable);
                if (!touchTracking) {
                    return false;
                }
                touchTracking = false;
                if (resolvedByGesture) {
                    return true;
                }

                long elapsedPressMs = System.currentTimeMillis() - downTimeMs;
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    if (holdOverlayActive) {
                        hideHoldOverlay(true);
                    }
                    if (recordingStarted) {
                        actions.onCancelRecording();
                    }
                    return true;
                }

                if (!holdOverlayActive && elapsedPressMs < HOLD_ACTIVATION_DELAY_MS) {
                    // Single short tap -> open the locked two-row recording panel directly
                    if (!actions.hasMicPermission()) {
                        actions.requestMicPermission();
                        return true;
                    }
                    actions.onBeforeStartRecording();
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (actions.onStartHoldRecording()) {
                        actions.onLockToBottomPanel();
                    }
                    return true;
                }

                if (holdOverlayActive) {
                    hideHoldOverlay(true);
                    actions.onReleaseToSend();
                }
                return true;

            default:
                return false;
        }
    }

    public void applyDragFeedback(float dx, float dy) {
        float cancelProgress = Math.max(0f, Math.min(1f, -dx / cancelThresholdPx));
        float lockProgress = Math.max(0f, Math.min(1f, -dy / lockThresholdPx));

        // Slide-to-cancel horizontal drag & subtle error tint shift
        float clampedDx = Math.max(-cancelThresholdPx * 1.15f, Math.min(0f, dx));
        slideCancelContainer.setTranslationX(clampedDx);
        int cancelTint = ColorUtils.blendARGB(hintColor, errorColor, cancelProgress);
        iconSlideChevron.setImageTintList(ColorStateList.valueOf(cancelTint));
        textSlideCancel.setTextColor(cancelTint);

        // Lock upward drag & accent tint shift
        float clampedDy = Math.max(-lockThresholdPx * 1.15f, Math.min(0f, dy));
        lockPill.setTranslationY(clampedDy * 0.45f);
        int lockTint = ColorUtils.blendARGB(textColor, accentColor, lockProgress);
        iconLock.setImageTintList(ColorStateList.valueOf(lockTint));
        iconLockChevron.setImageTintList(ColorStateList.valueOf(ColorUtils.blendARGB(hintColor, accentColor, lockProgress)));

        // Subtle thumb-tracking on enlarged mic bubble
        if (lockProgress > cancelProgress) {
            micBubble.setTranslationY(clampedDy * 0.6f);
            micBubble.setTranslationX(0f);
        } else {
            micBubble.setTranslationX(clampedDx * 0.25f);
            micBubble.setTranslationY(0f);
        }
    }

    private void showHoldOverlay() {
        updateBottomInset(currentBottomInsetPx);
        textHoldDuration.setText("0:00");
        slideCancelContainer.setTranslationX(0f);
        lockPill.setTranslationY(0f);
        micBubble.setTranslationX(0f);
        micBubble.setTranslationY(0f);
        iconSlideChevron.setImageTintList(ColorStateList.valueOf(hintColor));
        textSlideCancel.setTextColor(hintColor);
        iconLock.setImageTintList(ColorStateList.valueOf(textColor));
        iconLockChevron.setImageTintList(ColorStateList.valueOf(hintColor));

        holdBar.animate().cancel();
        holdBar.setVisibility(View.VISIBLE);
        holdBar.setAlpha(0f);
        holdBar.setTranslationX(24f * density);
        holdBar.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(180L)
                .setInterpolator(new DecelerateInterpolator())
                .start();

        lockPill.animate().cancel();
        lockPill.setVisibility(View.VISIBLE);
        lockPill.setAlpha(0f);
        lockPill.setTranslationY(32f * density);
        lockPill.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(new OvershootInterpolator(1.1f))
                .start();

        micBubble.animate().cancel();
        micBubble.setVisibility(View.VISIBLE);
        micBubble.setAlpha(0f);
        micBubble.setScaleX(0.58f);
        micBubble.setScaleY(0.58f);
        micBubble.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(new OvershootInterpolator(1.25f))
                .start();

        startAmbientAnimations();
    }

    public void hideHoldOverlay(boolean animateOut) {
        holdOverlayActive = false;
        stopAmbientAnimations();
        mainHandler.removeCallbacks(holdActivationRunnable);

        if (!animateOut) {
            resetViewsImmediate();
            return;
        }

        holdBar.animate().cancel();
        holdBar.animate()
                .alpha(0f)
                .setDuration(130L)
                .withEndAction(() -> {
                    holdBar.setVisibility(View.GONE);
                    holdBar.setAlpha(1f);
                    holdBar.setTranslationX(0f);
                    slideCancelContainer.setTranslationX(0f);
                })
                .start();

        lockPill.animate().cancel();
        lockPill.animate()
                .alpha(0f)
                .translationY(18f * density)
                .setDuration(120L)
                .withEndAction(() -> {
                    lockPill.setVisibility(View.GONE);
                    lockPill.setAlpha(1f);
                    lockPill.setTranslationY(0f);
                })
                .start();

        micBubble.animate().cancel();
        micBubble.animate()
                .alpha(0f)
                .scaleX(0.55f)
                .scaleY(0.55f)
                .setDuration(140L)
                .withEndAction(() -> {
                    micBubble.setVisibility(View.GONE);
                    micBubble.setAlpha(1f);
                    micBubble.setScaleX(1f);
                    micBubble.setScaleY(1f);
                    micBubble.setTranslationX(0f);
                    micBubble.setTranslationY(0f);
                })
                .start();
    }

    public void resetImmediate() {
        touchTracking = false;
        holdOverlayActive = false;
        recordingStarted = false;
        resolvedByGesture = false;
        activeAnchorView = null;
        mainHandler.removeCallbacks(holdActivationRunnable);
        stopAmbientAnimations();
        resetViewsImmediate();
    }

    private void resetViewsImmediate() {
        holdBar.animate().cancel();
        holdBar.setVisibility(View.GONE);
        holdBar.setAlpha(1f);
        holdBar.setTranslationX(0f);
        slideCancelContainer.setTranslationX(0f);

        lockPill.animate().cancel();
        lockPill.setVisibility(View.GONE);
        lockPill.setAlpha(1f);
        lockPill.setTranslationY(0f);

        micBubble.animate().cancel();
        micBubble.setVisibility(View.GONE);
        micBubble.setAlpha(1f);
        micBubble.setScaleX(1f);
        micBubble.setScaleY(1f);
        micBubble.setTranslationX(0f);
        micBubble.setTranslationY(0f);
    }

    private void startAmbientAnimations() {
        stopAmbientAnimations();
        chevronBounceAnim = ObjectAnimator.ofFloat(iconLockChevron, View.TRANSLATION_Y, 0f, -6f * density, 0f);
        chevronBounceAnim.setDuration(900L);
        chevronBounceAnim.setRepeatCount(ValueAnimator.INFINITE);
        chevronBounceAnim.start();

        dotPulseAnim = ObjectAnimator.ofFloat(dotHoldRecording, View.ALPHA, 1f, 0.25f, 1f);
        dotPulseAnim.setDuration(900L);
        dotPulseAnim.setRepeatCount(ValueAnimator.INFINITE);
        dotPulseAnim.start();
    }

    private void stopAmbientAnimations() {
        if (chevronBounceAnim != null) {
            chevronBounceAnim.cancel();
            chevronBounceAnim = null;
        }
        iconLockChevron.setTranslationY(0f);
        if (dotPulseAnim != null) {
            dotPulseAnim.cancel();
            dotPulseAnim = null;
        }
        dotHoldRecording.setAlpha(1f);
    }

    private static void applyBottomMargin(@NonNull View view, int bottomMarginPx) {
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.bottomMargin != bottomMarginPx) {
                mlp.bottomMargin = bottomMarginPx;
                view.setLayoutParams(mlp);
            }
        }
    }

    private static int pickBestContrastOn(@ColorInt int backgroundColor) {
        double lum = ColorUtils.calculateLuminance(backgroundColor);
        return lum > 0.42 ? Color.parseColor("#0B141A") : Color.WHITE;
    }

    public enum GestureAction {
        NONE,
        CANCEL,
        LOCK
    }

    public static GestureAction evaluateGestureAction(
            float dx,
            float dy,
            float cancelThresholdPx,
            float lockThresholdPx
    ) {
        if (dx <= -cancelThresholdPx && Math.abs(dx) >= Math.abs(dy)) {
            return GestureAction.CANCEL;
        }
        if (dy <= -lockThresholdPx) {
            return GestureAction.LOCK;
        }
        return GestureAction.NONE;
    }
}
