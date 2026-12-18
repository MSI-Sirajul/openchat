package com.msi.openchat.feature.privacy;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.example.databinding.ActivityPrivacyAuthBinding;
import com.example.databinding.ActivityPrivacySecurityBinding;
import com.example.databinding.ActivityPrivateVaultBinding;
import com.example.databinding.ActivityProtectedChatsBinding;
import com.example.databinding.FragmentAppLockBinding;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.shape.RelativeCornerSize;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.SystemBarsThemeAdapter;
import com.msi.openchat.core.theme.ThemeConfig;
import com.msi.openchat.core.ui.AppBackgroundConfig;
import com.msi.openchat.core.ui.AppBackgroundManager;

/**
 * Applies OpenChat's Dynamic Theme Engine tokens cleanly across every Privacy &amp; Security screen
 * without hardcoding colors. Supports Light, Dark, System Default, Pure Black (AMOLED), and custom
 * app wallpapers/scrims.
 */
public final class PrivacySecurityThemeApplier {

    private PrivacySecurityThemeApplier() {}

    public static void applyDashboard(
            @NonNull Activity activity,
            @NonNull ActivityPrivacySecurityBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int barBg = hasWallpaper
                ? ColorUtils.setAlphaComponent(g.getSurface(), AppBackgroundManager.INSTANCE.computeBarAlpha(wpCfg))
                : g.getSurface();

        SystemBarsThemeAdapter.INSTANCE.apply(
                activity,
                b.privacySecurityRoot,
                barBg,
                hasWallpaper ? barBg : g.getBackground(),
                hasWallpaper
        );
        if (hasWallpaper) {
            activity.getWindow().getDecorView().setBackgroundColor(g.getBackground());
        }

        AppBackgroundManager.INSTANCE.applyBackground(
                b.imgPrivacyBackground,
                b.viewPrivacyBackgroundScrim,
                wpCfg,
                resolved.isDark(),
                false,
                resolved.getGlass().getWallpaperBlurDp()
        );

        b.scrollPrivacySecurity.setBackgroundColor(hasWallpaper ? Color.TRANSPARENT : g.getBackground());
        b.layoutPrivacyContent.setBackgroundColor(Color.TRANSPARENT);

        styleToolbar(activity, b.layoutPrivacyHeader, b.toolbarPrivacySecurity, b.viewPrivacyToolbarDivider, resolved, b.imgPrivacyBackground, b.viewPrivacyBackgroundScrim);

        // Status header strip (transparent over main background)
        float density = b.getRoot().getResources().getDisplayMetrics().density;
        b.layoutStatusBanner.setBackgroundColor(Color.TRANSPARENT);
        GradientDrawable shieldBg = new GradientDrawable();
        shieldBg.setShape(GradientDrawable.OVAL);
        shieldBg.setColor(ColorUtils.setAlphaComponent(g.getPrimary(), 32));
        shieldBg.setStroke((int) Math.max(1f, density), ColorUtils.setAlphaComponent(g.getPrimary(), 85));
        b.imgStatusShield.setBackground(shieldBg);
        b.imgStatusShield.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
        b.textStatusTitle.setTextColor(g.getPrimaryText());
        b.textStatusSubtitle.setTextColor(g.getSecondaryText());

        // Biometric invalidation banner
        GradientDrawable bannerBg = new GradientDrawable();
        bannerBg.setCornerRadius(12f * density);
        bannerBg.setColor(ColorUtils.setAlphaComponent(g.getError(), 28));
        bannerBg.setStroke((int) Math.max(1f, density), ColorUtils.setAlphaComponent(g.getError(), 96));
        b.bannerBiometricInvalidated.setBackground(bannerBg);
        b.imgBioInvalidatedIcon.setImageTintList(ColorStateList.valueOf(g.getError()));
        b.textBioInvalidatedMsg.setTextColor(g.getError());

        // Section headers
        TextView[] headers = new TextView[]{
                b.headerAppProtection,
                b.headerScreenPrivacy,
                b.headerChatPrivacy,
                b.headerLocalData,
                b.headerNotifPrivacy,
                b.headerAutomation,
                b.headerInfo
        };
        for (TextView tv : headers) {
            tv.setTextColor(g.getPrimary());
        }

        // Row titles
        TextView[] titles = new TextView[]{
                b.titleAppLock, b.titlePinCode, b.titleBiometric,
                b.titleLockBackground, b.titleLockScreenOff, b.titleLockRestart,
                b.titleInactivityTimeout, b.titleAuthSections,
                b.titleGlobalScreenshot, b.titleScreenRecording, b.titleProtectedChatScreen,
                b.titleMediaViewerScreen, b.titleLockedSectionScreen, b.titleRecentApps,
                b.titleLockedChats, b.titleHiddenChats, b.titleChatAuth,
                b.titleHideChatPreviews, b.titleAutoRelockChats,
                b.titleLocalEncryption, b.titlePrivateVault, b.titleAutoCleanup,
                b.titleCleanupRetention, b.titleCleanupCategories, b.titleCleanupLogout,
                b.titleNotifMode, b.titleNotifCategories, b.titleHideMsgPreview,
                b.titleHideSender, b.titleHideLockscreen, b.titleDisableSensitive,
                b.titleRedactLockedNotifs, b.titleNotifFcmNote,
                b.titleAutoRules, b.titleBgProtection, b.titleInactivityProtection,
                b.titleProtectedTransitions,
                b.titleInfoEnabled, b.titleInfoBiometric, b.titleInfoDevice, b.titleInfoStatus
        };
        for (TextView tv : titles) {
            tv.setTextColor(g.getPrimaryText());
        }
        b.titleCleanupNow.setTextColor(g.getPrimary());
        b.titleWipeVault.setTextColor(g.getError());

        // Row descriptions & notes
        TextView[] descs = new TextView[]{
                b.descAppLock, b.descPinCode, b.descBiometric,
                b.descLockBackground, b.descLockScreenOff, b.descLockRestart,
                b.descInactivityTimeout, b.descAuthSections,
                b.descGlobalScreenshot, b.descScreenRecording, b.descProtectedChatScreen,
                b.descMediaViewerScreen, b.descLockedSectionScreen, b.descRecentApps,
                b.textScreenLimitationNote,
                b.descLockedChats, b.descHiddenChats, b.descChatAuth,
                b.descHideChatPreviews, b.descAutoRelockChats, b.textChatLocalNotice,
                b.descLocalEncryption, b.descPrivateVault, b.descAutoCleanup,
                b.descCleanupRetention, b.descCleanupCategories, b.descCleanupLogout,
                b.descCleanupNow, b.descWipeVault,
                b.descNotifMode, b.descNotifCategories, b.descHideMsgPreview,
                b.descHideSender, b.descHideLockscreen, b.descDisableSensitive,
                b.descRedactLockedNotifs, b.descNotifFcmNote,
                b.descAutoRules, b.descBgProtection, b.descInactivityProtection,
                b.descProtectedTransitions,
                b.valueInfoEnabled, b.valueInfoBiometric, b.valueInfoDevice, b.valueInfoStatus
        };
        for (TextView tv : descs) {
            tv.setTextColor(g.getSecondaryText());
        }

        // Primary icons
        ColorStateList primaryTint = ColorStateList.valueOf(g.getPrimary());
        ImageView[] primaryIcons = new ImageView[]{
                b.iconAppLock, b.iconPinCode, b.iconBiometric,
                b.iconLockBackground, b.iconInactivityTimeout,
                b.iconGlobalScreenshot, b.iconLockedChats, b.iconHiddenChats,
                b.iconLocalEncryption, b.iconPrivateVault, b.iconAutoCleanup,
                b.iconNotifMode, b.iconAutoRules
        };
        for (ImageView iv : primaryIcons) {
            iv.setImageTintList(primaryTint);
        }
        b.iconWipeVault.setImageTintList(ColorStateList.valueOf(g.getError()));

        // Secondary icons & chevrons
        ColorStateList secondaryTint = ColorStateList.valueOf(g.getSecondaryText());
        ImageView[] secondaryIcons = new ImageView[]{
                b.chevPinCode, b.chevInactivityTimeout,
                b.chevLockedChats, b.chevHiddenChats,
                b.chevLocalEncryption, b.chevPrivateVault,
                b.chevCleanupRetention, b.chevCleanupCategories,
                b.chevNotifMode, b.chevNotifCategories,
                b.iconNotifFcmNote, b.chevNotifFcmNote
        };
        for (ImageView iv : secondaryIcons) {
            iv.setImageTintList(secondaryTint);
        }

        // Dividers
        int softDivider = ColorUtils.setAlphaComponent(g.getDivider(), 130);
        View[] dividers = new View[]{
                b.divStatusBottom, b.divSec1, b.divSec2,
                b.divSec3, b.divSec4, b.divSec5, b.divSec6
        };
        for (View v : dividers) {
            v.setBackgroundColor(softDivider);
        }

        // Switches
        MaterialSwitch[] switches = new MaterialSwitch[]{
                b.switchPrivacyAppLock, b.switchPrivacyBiometric,
                b.switchLockBackground, b.switchLockScreenOff, b.switchLockRestart,
                b.switchAuthSections,
                b.switchGlobalScreenshot, b.switchScreenRecording,
                b.switchProtectedChatScreen, b.switchMediaViewerScreen,
                b.switchLockedSectionScreen, b.switchRecentApps,
                b.switchChatAuth, b.switchHideChatPreviews, b.switchAutoRelockChats,
                b.switchAutoCleanup, b.switchCleanupLogout,
                b.switchHideMsgPreview, b.switchHideSender, b.switchHideLockscreen,
                b.switchDisableSensitive, b.switchRedactLockedNotifs,
                b.switchAutoRules, b.switchBgProtection,
                b.switchInactivityProtection, b.switchProtectedTransitions
        };
        styleSwitches(g, switches);

        // Reset button
        b.btnResetPrivacyDefaults.setTextColor(g.getError());
        b.btnResetPrivacyDefaults.setIconTint(ColorStateList.valueOf(g.getError()));
        b.btnResetPrivacyDefaults.setStrokeColor(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.getError(), 120))
        );
    }

    public static void applyAuth(
            @NonNull Activity activity,
            @NonNull ActivityPrivacyAuthBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int bgColor = g.getBackground();

        SystemBarsThemeAdapter.INSTANCE.apply(activity, b.privacyAuthRoot, bgColor, bgColor, hasWallpaper);
        AppBackgroundManager.INSTANCE.applyBackground(
                b.imgPrivacyAuthBackground,
                b.viewPrivacyAuthBackgroundScrim,
                wpCfg,
                resolved.isDark(),
                false,
                resolved.getGlass().getWallpaperBlurDp()
        );

        b.privacyAuthRoot.setBackgroundColor(bgColor);
        b.layoutPrivacyAuthHeader.setBackgroundColor(Color.TRANSPARENT);
        b.toolbarPrivacyAuth.setTitleTextColor(g.getPrimaryText());
        Drawable nav = b.toolbarPrivacyAuth.getNavigationIcon();
        if (nav != null) {
            Drawable w = nav.mutate();
            w.setTint(g.getPrimaryText());
            b.toolbarPrivacyAuth.setNavigationIcon(w);
        }
        b.toolbarPrivacyAuth.setNavigationIconTint(g.getPrimaryText());

        applyAppLockKeypadTheme(b.includeAppLock, resolved, hasWallpaper);
    }

    /**
     * Styles {@link FragmentAppLockBinding} identically to OpenChat's redesigned circular keypad
     * lock screen (1:1 circle shape, oval lock badge, contrast-checked digits &amp; action buttons).
     */
    public static void applyAppLockKeypadTheme(
            @NonNull FragmentAppLockBinding lock,
            @NonNull ResolvedTheme resolved,
            boolean hasWallpaper
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        float density = lock.getRoot().getResources().getDisplayMetrics().density;

        lock.scrollAppLock.setBackgroundColor(hasWallpaper ? Color.TRANSPARENT : g.getBackground());
        lock.layoutAppLockContent.setBackgroundColor(Color.TRANSPARENT);

        GradientDrawable badge = new GradientDrawable();
        badge.setShape(GradientDrawable.OVAL);
        badge.setColor(ColorUtils.setAlphaComponent(g.getPrimary(), resolved.isDark() ? 42 : 28));
        badge.setStroke((int) Math.max(1f, density), ColorUtils.setAlphaComponent(g.getPrimary(), 96));
        lock.imgLockIcon.setBackground(badge);
        lock.imgLockIcon.setImageTintList(ColorStateList.valueOf(g.getPrimary()));

        lock.textLockTitle.setTextColor(g.getPrimaryText());
        lock.textLockSubtitle.setTextColor(g.getSecondaryText());
        lock.textLockError.setTextColor(g.getError());
        lock.btnForgotPin.setTextColor(g.getPrimary());

        ShapeAppearanceModel circleShape = ShapeAppearanceModel.builder()
                .setAllCornerSizes(new RelativeCornerSize(0.5f))
                .build();

        int baseKeyBg = resolved.isAmoled()
                ? ColorUtils.blendARGB(g.getSurface(), Color.WHITE, 0.08f)
                : g.getSurfaceVariant();
        int keyBg = com.msi.openchat.core.theme.GlassEffectStyler.computeGlassSurfaceColor(baseKeyBg, resolved, false, false);
        int keyText = g.getPrimaryText();
        int baseKeyStroke = ColorUtils.setAlphaComponent(g.getDivider(), resolved.isDark() ? 110 : 140);
        int keyStroke = com.msi.openchat.core.theme.GlassEffectStyler.computeGlassBorderColor(baseKeyStroke, resolved);
        int ripple = ColorUtils.setAlphaComponent(g.getPrimary(), 55);

        MaterialButton[] digitButtons = new MaterialButton[]{
                lock.btnKey0, lock.btnKey1, lock.btnKey2, lock.btnKey3, lock.btnKey4,
                lock.btnKey5, lock.btnKey6, lock.btnKey7, lock.btnKey8, lock.btnKey9
        };
        for (MaterialButton btn : digitButtons) {
            btn.setShapeAppearanceModel(circleShape);
            btn.setBackgroundTintList(ColorStateList.valueOf(keyBg));
            btn.setTextColor(keyText);
            btn.setStrokeColor(ColorStateList.valueOf(keyStroke));
            btn.setStrokeWidth((int) Math.max(1f, density * 0.75f));
            btn.setRippleColor(ColorStateList.valueOf(ripple));
        }

        MaterialButton[] actionButtons = new MaterialButton[]{
                lock.btnKeyBiometric, lock.btnKeyBackspace
        };
        for (MaterialButton btn : actionButtons) {
            btn.setShapeAppearanceModel(circleShape);
            btn.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
            btn.setIconTint(ColorStateList.valueOf(g.getPrimaryText()));
            btn.setStrokeWidth(0);
            btn.setRippleColor(ColorStateList.valueOf(ripple));
        }
    }

    public static void applyProtectedChats(
            @NonNull Activity activity,
            @NonNull ActivityProtectedChatsBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int barBg = hasWallpaper
                ? ColorUtils.setAlphaComponent(g.getSurface(), AppBackgroundManager.INSTANCE.computeBarAlpha(wpCfg))
                : g.getSurface();

        SystemBarsThemeAdapter.INSTANCE.apply(
                activity, b.protectedChatsRoot, barBg, hasWallpaper ? barBg : g.getBackground(), hasWallpaper
        );
        AppBackgroundManager.INSTANCE.applyBackground(
                b.imgProtectedChatsBackground,
                b.viewProtectedChatsBackgroundScrim,
                wpCfg,
                resolved.isDark(),
                false,
                resolved.getGlass().getWallpaperBlurDp()
        );

        b.protectedChatsRoot.setBackgroundColor(hasWallpaper ? Color.TRANSPARENT : g.getBackground());
        styleToolbar(activity, b.layoutProtectedChatsHeader, b.toolbarProtectedChats, b.viewProtectedToolbarDivider, resolved, b.imgProtectedChatsBackground, b.viewProtectedChatsBackgroundScrim);
        b.layoutProtectedNotice.setBackgroundColor(Color.TRANSPARENT);
        b.imgProtectedNotice.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
        b.textProtectedNotice.setTextColor(g.getSecondaryText());
        b.viewProtectedNoticeDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.getDivider(), 130));
        b.textProtectedChatsEmpty.setTextColor(g.getSecondaryText());
    }

    public static void styleFilterTabButton(
            @NonNull MaterialButton button,
            @NonNull ResolvedTheme resolved,
            boolean selected
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
        if (selected) {
            button.setBackgroundTintList(ColorStateList.valueOf(g.getPrimary()));
            button.setTextColor(g.getOnPrimary());
        } else {
            button.setBackgroundTintList(ColorStateList.valueOf(tonal.getBackgroundColor()));
            button.setTextColor(tonal.getTextColor());
        }
    }

    public static void applyVault(
            @NonNull Activity activity,
            @NonNull ActivityPrivateVaultBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int barBg = hasWallpaper
                ? ColorUtils.setAlphaComponent(g.getSurface(), AppBackgroundManager.INSTANCE.computeBarAlpha(wpCfg))
                : g.getSurface();

        SystemBarsThemeAdapter.INSTANCE.apply(
                activity, b.privateVaultRoot, barBg, hasWallpaper ? barBg : g.getBackground(), hasWallpaper
        );
        AppBackgroundManager.INSTANCE.applyBackground(
                b.imgPrivateVaultBackground,
                b.viewPrivateVaultBackgroundScrim,
                wpCfg,
                resolved.isDark(),
                false,
                resolved.getGlass().getWallpaperBlurDp()
        );

        b.privateVaultRoot.setBackgroundColor(hasWallpaper ? Color.TRANSPARENT : g.getBackground());
        styleToolbar(activity, b.layoutPrivateVaultHeader, b.toolbarPrivateVault, b.viewVaultToolbarDivider, resolved, b.imgPrivateVaultBackground, b.viewPrivateVaultBackgroundScrim);
        b.layoutVaultNotice.setBackgroundColor(Color.TRANSPARENT);
        b.imgVaultNotice.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
        b.textVaultNotice.setTextColor(g.getSecondaryText());
        b.viewVaultNoticeDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.getDivider(), 130));
        b.imgVaultEmpty.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
        b.textVaultEmptyTitle.setTextColor(g.getPrimaryText());
        b.textVaultEmptyDesc.setTextColor(g.getSecondaryText());
        b.fabVaultImport.setBackgroundTintList(ColorStateList.valueOf(g.getPrimary()));
        b.fabVaultImport.setTextColor(g.getOnPrimary());
        b.fabVaultImport.setIconTint(ColorStateList.valueOf(g.getOnPrimary()));
    }

    private static void styleToolbar(
            @NonNull Activity activity,
            @NonNull View header,
            @NonNull com.google.android.material.appbar.MaterialToolbar toolbar,
            @NonNull View divider,
            @NonNull ResolvedTheme resolved,
            @NonNull View backgroundImageView,
            @NonNull View backgroundScrimView
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
                header,
                activity.getWindow(),
                resolved,
                g.getSurface(),
                false,
                null,
                backgroundImageView,
                backgroundScrimView
        );
        toolbar.setBackgroundColor(Color.TRANSPARENT);
        toolbar.setTitleTextColor(g.getPrimaryText());
        Drawable nav = toolbar.getNavigationIcon();
        if (nav != null) {
            Drawable wrapped = nav.mutate();
            wrapped.setTint(g.getPrimaryText());
            toolbar.setNavigationIcon(wrapped);
        }
        toolbar.setNavigationIconTint(g.getPrimaryText());
        divider.setBackgroundColor(ColorUtils.setAlphaComponent(g.getDivider(), 130));
    }

    private static void styleSwitches(@NonNull ResolvedGlobalTheme g, @NonNull MaterialSwitch[] switches) {
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        ColorStateList thumbTint = new ColorStateList(
                states,
                new int[]{g.getOnPrimary(), g.getSecondaryText()}
        );
        ColorStateList trackTint = new ColorStateList(
                states,
                new int[]{g.getPrimary(), ColorUtils.setAlphaComponent(g.getSurfaceVariant(), 220)}
        );
        ColorStateList trackDecoTint = new ColorStateList(
                states,
                new int[]{g.getPrimary(), g.getDivider()}
        );
        for (MaterialSwitch sw : switches) {
            sw.setThumbTintList(thumbTint);
            sw.setTrackTintList(trackTint);
            sw.setTrackDecorationTintList(trackDecoTint);
        }
    }
}
