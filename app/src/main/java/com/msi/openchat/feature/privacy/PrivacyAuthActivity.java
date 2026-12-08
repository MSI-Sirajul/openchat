package com.msi.openchat.feature.privacy;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivityPrivacyAuthBinding;
import com.example.databinding.FragmentAppLockBinding;
import com.google.android.material.button.MaterialButton;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.privacy.LocalCryptoManager;
import com.msi.openchat.core.privacy.PrivacyPinManager;
import com.msi.openchat.core.privacy.PrivacyRepository;
import com.msi.openchat.core.privacy.ScreenSecurityManager;
import com.msi.openchat.core.privacy.SecurityAutomationController;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemedActivity;

import java.util.Set;

import javax.crypto.Cipher;

/**
 * Local PIN &amp; Biometric authentication activity that reuses OpenChat's exact redesigned
 * {@code fragment_app_lock.xml} circular-keypad layout, 4 animated PIN dots, and shake-on-error
 * feedback across all Privacy &amp; Security flows:
 * <ul>
 *     <li>{@link #MODE_VERIFY}: Authenticate to open a locked chat, hidden chats, private vault, or disable lock.</li>
 *     <li>{@link #MODE_CREATE_PIN}: Two-step PIN creation + confirmation.</li>
 *     <li>{@link #MODE_CHANGE_PIN}: Three-step current PIN verification + new PIN + confirmation.</li>
 * </ul>
 */
public final class PrivacyAuthActivity extends ThemedActivity
        implements SecurityAutomationController.SecureSurfaceProvider {

    public static final String EXTRA_MODE = "extra_privacy_auth_mode";
    public static final String EXTRA_TITLE = "extra_privacy_auth_title";
    public static final String EXTRA_SUBTITLE = "extra_privacy_auth_subtitle";
    public static final String EXTRA_ALLOW_BIOMETRIC = "extra_privacy_auth_allow_biometric";
    public static final String EXTRA_REQUEST_KEY = "extra_privacy_auth_request_key";
    public static final String EXTRA_CONVERSATION_ID = "extra_privacy_auth_conversation_id";

    public static final String MODE_VERIFY = "verify";
    public static final String MODE_CREATE_PIN = "create_pin";
    public static final String MODE_CHANGE_PIN = "change_pin";

    private enum Step {
        VERIFY_ONLY,
        VERIFY_CURRENT_PIN,
        ENTER_NEW_PIN,
        CONFIRM_NEW_PIN
    }

    private ActivityPrivacyAuthBinding binding;
    private FragmentAppLockBinding lock;
    private ResolvedTheme currentResolved;

    private String mode = MODE_VERIFY;
    private Step currentStep = Step.VERIFY_ONLY;
    private boolean allowBiometric = true;
    @Nullable private String customTitle;
    @Nullable private String customSubtitle;

    private final StringBuilder enteredDigits = new StringBuilder();
    @Nullable private String pendingNewPin = null;
    private boolean biometricPromptShown = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable lockoutTicker = new Runnable() {
        @Override
        public void run() {
            updateLockoutBanner();
        }
    };

    @NonNull
    public static Intent createVerifyIntent(
            @NonNull Context context,
            @Nullable String subtitle,
            @Nullable String requestKey,
            @Nullable String conversationId
    ) {
        Intent i = new Intent(context, PrivacyAuthActivity.class);
        i.putExtra(EXTRA_MODE, MODE_VERIFY);
        i.putExtra(EXTRA_ALLOW_BIOMETRIC, true);
        if (subtitle != null) i.putExtra(EXTRA_SUBTITLE, subtitle);
        if (requestKey != null) i.putExtra(EXTRA_REQUEST_KEY, requestKey);
        if (conversationId != null) i.putExtra(EXTRA_CONVERSATION_ID, conversationId);
        return i;
    }

    @NonNull
    public static Intent createCreatePinIntent(@NonNull Context context) {
        Intent i = new Intent(context, PrivacyAuthActivity.class);
        i.putExtra(EXTRA_MODE, MODE_CREATE_PIN);
        i.putExtra(EXTRA_ALLOW_BIOMETRIC, false);
        return i;
    }

    @NonNull
    public static Intent createChangePinIntent(@NonNull Context context) {
        Intent i = new Intent(context, PrivacyAuthActivity.class);
        i.putExtra(EXTRA_MODE, MODE_CHANGE_PIN);
        i.putExtra(EXTRA_ALLOW_BIOMETRIC, false);
        return i;
    }

    @NonNull
    @Override
    public ScreenSecurityManager.ScreenSurface getPrivacyScreenSurface() {
        return ScreenSecurityManager.ScreenSurface.LOCKED_SECTION;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);

        binding = ActivityPrivacyAuthBinding.inflate(getLayoutInflater());
        lock = binding.includeAppLock;
        setContentView(binding.getRoot());

        Intent intent = getIntent();
        if (intent != null) {
            String extraMode = intent.getStringExtra(EXTRA_MODE);
            if (extraMode != null) mode = extraMode;
            customTitle = intent.getStringExtra(EXTRA_TITLE);
            customSubtitle = intent.getStringExtra(EXTRA_SUBTITLE);
            allowBiometric = intent.getBooleanExtra(EXTRA_ALLOW_BIOMETRIC, MODE_VERIFY.equals(mode));
        }

        if (MODE_CREATE_PIN.equals(mode)) {
            currentStep = Step.ENTER_NEW_PIN;
        } else if (MODE_CHANGE_PIN.equals(mode)) {
            currentStep = PrivacyPinManager.hasPinConfigured(this)
                    ? Step.VERIFY_CURRENT_PIN
                    : Step.ENTER_NEW_PIN;
        } else {
            currentStep = Step.VERIFY_ONLY;
        }

        setupInsets();
        setupToolbar();
        setupKeypad();

        currentResolved = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        PrivacySecurityThemeApplier.applyAuth(this, binding, currentResolved);

        // Hide "Forgot PIN" inside modal create/verify/change flows so layout stays uncluttered
        lock.btnForgotPin.setVisibility(View.INVISIBLE);
        lock.btnForgotPin.setClickable(false);

        if (PrivacyPinManager.handleBiometricInvalidationIfNeeded(this)) {
            showError(getString(R.string.privacy_biometric_invalidated_banner), false);
        }

        updateStepUi();
        updatePinDots();
        updateLockoutBanner();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
        updateLockoutBanner();
        if (!biometricPromptShown && canOfferBiometricNow()) {
            biometricPromptShown = true;
            lock.getRoot().postDelayed(this::launchBiometricPrompt, 220L);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(lockoutTicker);
        super.onDestroy();
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolved, @NonNull Set<? extends ThemeDomain> changed) {
        currentResolved = resolved;
        if (binding != null) {
            PrivacySecurityThemeApplier.applyAuth(this, binding, resolved);
            updatePinDots();
        }
    }

    private void setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.privacyAuthRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.layoutPrivacyAuthHeader.setPadding(0, sys.top, 0, 0);
            lock.scrollAppLock.setPadding(0, 0, 0, sys.bottom);
            return insets;
        });
    }

    private void setupToolbar() {
        binding.toolbarPrivacyAuth.setNavigationOnClickListener(v -> {
            setResult(RESULT_CANCELED);
            finish();
        });
    }

    private void setupKeypad() {
        MaterialButton[] digits = new MaterialButton[]{
                lock.btnKey0, lock.btnKey1, lock.btnKey2, lock.btnKey3, lock.btnKey4,
                lock.btnKey5, lock.btnKey6, lock.btnKey7, lock.btnKey8, lock.btnKey9
        };
        for (int i = 0; i < digits.length; i++) {
            final int digit = i;
            digits[i].setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                onDigitPressed(digit);
            });
        }
        lock.btnKeyBackspace.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (enteredDigits.length() > 0) {
                enteredDigits.deleteCharAt(enteredDigits.length() - 1);
                updatePinDots();
            }
        });
        lock.btnKeyBiometric.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            launchBiometricPrompt();
        });
    }

    private void updateStepUi() {
        switch (currentStep) {
            case VERIFY_CURRENT_PIN:
                binding.toolbarPrivacyAuth.setTitle(R.string.privacy_change_pin_title);
                lock.textLockTitle.setText(R.string.privacy_auth_title_current);
                lock.textLockSubtitle.setText(R.string.privacy_auth_subtitle_current);
                break;
            case ENTER_NEW_PIN:
                binding.toolbarPrivacyAuth.setTitle(
                        MODE_CHANGE_PIN.equals(mode)
                                ? R.string.privacy_change_pin_title
                                : R.string.privacy_auth_title_create
                );
                lock.textLockTitle.setText(R.string.privacy_auth_title_create);
                lock.textLockSubtitle.setText(R.string.privacy_auth_subtitle_create);
                break;
            case CONFIRM_NEW_PIN:
                lock.textLockTitle.setText(R.string.privacy_auth_title_confirm);
                lock.textLockSubtitle.setText(R.string.privacy_auth_subtitle_confirm);
                break;
            case VERIFY_ONLY:
            default:
                String t = customTitle != null ? customTitle : getString(R.string.privacy_auth_title_verify);
                String s = customSubtitle != null ? customSubtitle : getString(R.string.privacy_auth_subtitle_verify);
                binding.toolbarPrivacyAuth.setTitle(t);
                lock.textLockTitle.setText(t);
                lock.textLockSubtitle.setText(s);
                break;
        }

        boolean showBio = canOfferBiometricNow();
        lock.btnKeyBiometric.setVisibility(showBio ? View.VISIBLE : View.INVISIBLE);
        lock.btnKeyBiometric.setEnabled(showBio);
    }

    private boolean canOfferBiometricNow() {
        if (currentStep != Step.VERIFY_ONLY || !allowBiometric) return false;
        if (!PrivacyRepository.getInstance(this).getConfig().biometricEnabled) return false;
        if (PrivacyPinManager.getRemainingLockoutMs(this) > 0L) return false;
        try {
            int mask = BiometricManager.Authenticators.BIOMETRIC_STRONG
                    | BiometricManager.Authenticators.BIOMETRIC_WEAK;
            return BiometricManager.from(this).canAuthenticate(mask) == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Exception e) {
            return false;
        }
    }

    private void onDigitPressed(int digit) {
        if ((currentStep == Step.VERIFY_ONLY || currentStep == Step.VERIFY_CURRENT_PIN)
                && PrivacyPinManager.getRemainingLockoutMs(this) > 0L) {
            updateLockoutBanner();
            shakeDots();
            return;
        }
        if (enteredDigits.length() >= PrivacyPinManager.PIN_LENGTH) return;

        clearError();
        enteredDigits.append(digit);
        updatePinDots();

        if (enteredDigits.length() == PrivacyPinManager.PIN_LENGTH) {
            String candidate = enteredDigits.toString();
            handler.postDelayed(() -> processCompletedPin(candidate), 90L);
        }
    }

    private void processCompletedPin(@NonNull String pin) {
        switch (currentStep) {
            case VERIFY_ONLY:
                handleVerifyPin(pin, true);
                break;
            case VERIFY_CURRENT_PIN:
                handleVerifyPin(pin, false);
                break;
            case ENTER_NEW_PIN:
                pendingNewPin = pin;
                enteredDigits.setLength(0);
                currentStep = Step.CONFIRM_NEW_PIN;
                updateStepUi();
                updatePinDots();
                break;
            case CONFIRM_NEW_PIN:
                if (pendingNewPin != null && pendingNewPin.equals(pin)) {
                    boolean saved = PrivacyPinManager.setNewPinAndEnableLock(this, pin);
                    pendingNewPin = null;
                    enteredDigits.setLength(0);
                    if (saved) {
                        Toast.makeText(
                                this,
                                MODE_CHANGE_PIN.equals(mode)
                                        ? R.string.privacy_auth_pin_changed
                                        : R.string.privacy_auth_pin_created,
                                Toast.LENGTH_SHORT
                        ).show();
                        finishWithSuccess();
                    } else {
                        currentStep = Step.ENTER_NEW_PIN;
                        updateStepUi();
                        updatePinDots();
                        showError(getString(R.string.privacy_auth_mismatch), true);
                    }
                } else {
                    pendingNewPin = null;
                    enteredDigits.setLength(0);
                    currentStep = Step.ENTER_NEW_PIN;
                    updateStepUi();
                    updatePinDots();
                    showError(getString(R.string.privacy_auth_mismatch), true);
                }
                break;
        }
    }

    private void handleVerifyPin(@NonNull String pin, boolean finishOnMatch) {
        PrivacyPinManager.VerifyResult res = PrivacyPinManager.verifyPin(this, pin);
        enteredDigits.setLength(0);
        updatePinDots();

        if (res.matched) {
            if (finishOnMatch) {
                finishWithSuccess();
            } else {
                currentStep = Step.ENTER_NEW_PIN;
                updateStepUi();
                clearError();
            }
            return;
        }

        if (res.lockedOut) {
            updateLockoutBanner();
            shakeDots();
        } else {
            showError(
                    getString(
                            R.string.privacy_auth_wrong_pin,
                            res.failedAttempts,
                            PrivacyPinManager.MAX_ATTEMPTS_BEFORE_LOCKOUT
                    ),
                    true
            );
        }
    }

    private void updateLockoutBanner() {
        handler.removeCallbacks(lockoutTicker);
        if (currentStep != Step.VERIFY_ONLY && currentStep != Step.VERIFY_CURRENT_PIN) {
            setDigitsEnabled(true);
            return;
        }
        long remaining = PrivacyPinManager.getRemainingLockoutMs(this);
        if (remaining > 0L) {
            long sec = Math.max(1L, (remaining + 999L) / 1000L);
            setDigitsEnabled(false);
            lock.btnKeyBiometric.setEnabled(false);
            lock.textLockError.setText(getString(R.string.privacy_auth_locked_out_seconds, sec));
            lock.textLockError.setVisibility(View.VISIBLE);
            handler.postDelayed(lockoutTicker, 1000L);
        } else {
            setDigitsEnabled(true);
            updateStepUi();
        }
    }

    private void setDigitsEnabled(boolean enabled) {
        MaterialButton[] digits = new MaterialButton[]{
                lock.btnKey0, lock.btnKey1, lock.btnKey2, lock.btnKey3, lock.btnKey4,
                lock.btnKey5, lock.btnKey6, lock.btnKey7, lock.btnKey8, lock.btnKey9,
                lock.btnKeyBackspace
        };
        float alpha = enabled ? 1f : 0.45f;
        for (MaterialButton b : digits) {
            b.setEnabled(enabled);
            b.setAlpha(alpha);
        }
    }

    private void launchBiometricPrompt() {
        if (!canOfferBiometricNow()) return;

        Cipher guardCipher = null;
        try {
            guardCipher = LocalCryptoManager.createBiometricGuardCipher();
        } catch (KeyPermanentlyInvalidatedException e) {
            PrivacyPinManager.handleBiometricInvalidationIfNeeded(this);
            updateStepUi();
            showError(getString(R.string.privacy_biometric_invalidated_banner), true);
            return;
        }

        BiometricPrompt.AuthenticationCallback callback = new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                PrivacyPinManager.resetRateLimit(PrivacyAuthActivity.this);
                finishWithSuccess();
            }

            @Override
            public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                // User chose "Use PIN" or cancelled — remain smoothly on PIN keypad fallback.
                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                        || errorCode == BiometricPrompt.ERROR_USER_CANCELED
                        || errorCode == BiometricPrompt.ERROR_CANCELED) {
                    return;
                }
                showError(errString.toString(), false);
            }

            @Override
            public void onAuthenticationFailed() {
                shakeDots();
            }
        };

        BiometricPrompt prompt = new BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback);
        String subtitle = customSubtitle != null
                ? customSubtitle
                : getString(R.string.privacy_auth_subtitle_verify);

        try {
            if (guardCipher != null) {
                BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                        .setTitle(getString(R.string.privacy_auth_title_verify))
                        .setSubtitle(subtitle)
                        .setNegativeButtonText(getString(R.string.privacy_auth_use_pin_btn))
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .build();
                prompt.authenticate(info, new BiometricPrompt.CryptoObject(guardCipher));
            } else {
                BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                        .setTitle(getString(R.string.privacy_auth_title_verify))
                        .setSubtitle(subtitle)
                        .setNegativeButtonText(getString(R.string.privacy_auth_use_pin_btn))
                        .setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_STRONG
                                        | BiometricManager.Authenticators.BIOMETRIC_WEAK
                        )
                        .build();
                prompt.authenticate(info);
            }
        } catch (Exception e) {
            // Stay safely on PIN keypad fallback.
        }
    }

    private void updatePinDots() {
        View[] dots = new View[]{lock.dotPin1, lock.dotPin2, lock.dotPin3, lock.dotPin4};
        ResolvedGlobalTheme g = currentResolved != null ? currentResolved.getGlobal() : null;
        int filledColor = g != null ? g.getPrimary() : 0xFF2563EB;
        int emptyStroke = g != null ? ColorUtils.setAlphaComponent(g.getSecondaryText(), 140) : 0x88999999;
        float density = getResources().getDisplayMetrics().density;
        int strokePx = Math.max(2, Math.round(1.5f * density));

        int count = enteredDigits.length();
        for (int i = 0; i < dots.length; i++) {
            boolean filled = i < count;
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            if (filled) {
                gd.setColor(filledColor);
                gd.setStroke(strokePx, filledColor);
            } else {
                gd.setColor(0x00000000);
                gd.setStroke(strokePx, emptyStroke);
            }
            dots[i].setBackground(gd);
            float scale = filled ? 1.18f : 1.0f;
            dots[i].animate().scaleX(scale).scaleY(scale).setDuration(110L).start();
        }
    }

    private void showError(@NonNull String msg, boolean shake) {
        lock.textLockError.setText(msg);
        lock.textLockError.setVisibility(View.VISIBLE);
        if (shake) shakeDots();
    }

    private void clearError() {
        lock.textLockError.setText("");
        lock.textLockError.setVisibility(View.INVISIBLE);
    }

    private void shakeDots() {
        ObjectAnimator anim = ObjectAnimator.ofFloat(
                lock.layoutPinDots,
                View.TRANSLATION_X,
                0f, -18f, 18f, -14f, 14f, -8f, 8f, 0f
        );
        anim.setDuration(360L);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.start();
    }

    private void finishWithSuccess() {
        Intent data = new Intent();
        Intent src = getIntent();
        if (src != null) {
            if (src.hasExtra(EXTRA_REQUEST_KEY)) {
                data.putExtra(EXTRA_REQUEST_KEY, src.getStringExtra(EXTRA_REQUEST_KEY));
            }
            if (src.hasExtra(EXTRA_CONVERSATION_ID)) {
                data.putExtra(EXTRA_CONVERSATION_ID, src.getStringExtra(EXTRA_CONVERSATION_ID));
            }
        }
        setResult(RESULT_OK, data);
        finish();
    }
}
