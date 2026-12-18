package com.msi.openchat.feature.notifications;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.example.databinding.ActivitySoundNotificationBinding;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.SystemBarsThemeAdapter;
import com.msi.openchat.core.theme.ThemeConfig;
import com.msi.openchat.core.ui.AppBackgroundConfig;
import com.msi.openchat.core.ui.AppBackgroundManager;

/**
 * Applies OpenChat's Dynamic Theme Engine tokens cleanly across the streamlined SoundNotificationActivity
 * without hardcoding colors or duplicating theme storage.
 */
public final class SoundNotificationThemeApplier {

    private SoundNotificationThemeApplier() {}

    public static void apply(
            @NonNull Activity activity,
            @NonNull ActivitySoundNotificationBinding binding,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        ResolvedComponentTheme cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD);
        ResolvedComponentTheme tonalBtnTheme = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);

        float density = binding.getRoot().getResources().getDisplayMetrics().density;
        float cardRadiusPx = cardTheme.getCornerRadiusDp() * density;

        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int barBg = hasWallpaper
                ? ColorUtils.setAlphaComponent(g.getSurface(), AppBackgroundManager.INSTANCE.computeBarAlpha(wpCfg))
                : g.getSurface();

        SystemBarsThemeAdapter.INSTANCE.apply(
                activity,
                binding.soundNotifRoot,
                barBg,
                hasWallpaper ? barBg : g.getBackground(),
                hasWallpaper
        );
        if (hasWallpaper) {
            activity.getWindow().getDecorView().setBackgroundColor(g.getBackground());
        }

        AppBackgroundManager.INSTANCE.applyBackground(
                binding.imgSoundNotifBackground,
                binding.viewSoundNotifBackgroundScrim,
                wpCfg,
                resolved.isDark(),
                false,
                resolved.getGlass().getWallpaperBlurDp()
        );

        binding.scrollSoundNotification.setBackgroundColor(hasWallpaper ? Color.TRANSPARENT : g.getBackground());
        binding.layoutSoundNotifContent.setBackgroundColor(Color.TRANSPARENT);

        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
                binding.layoutSoundNotifHeader,
                activity.getWindow(),
                resolved,
                g.getSurface(),
                false,
                null,
                binding.imgSoundNotifBackground,
                binding.viewSoundNotifBackgroundScrim
        );
        binding.toolbarSoundNotification.setBackgroundColor(Color.TRANSPARENT);
        binding.toolbarSoundNotification.setTitleTextColor(g.getPrimaryText());
        Drawable navIcon = binding.toolbarSoundNotification.getNavigationIcon();
        if (navIcon != null) {
            Drawable wrapped = navIcon.mutate();
            wrapped.setTint(g.getPrimaryText());
            binding.toolbarSoundNotification.setNavigationIcon(wrapped);
        }
        binding.toolbarSoundNotification.setNavigationIconTint(g.getPrimaryText());
        int softDivider = ColorUtils.setAlphaComponent(g.getDivider(), 130);
        binding.viewSoundNotifToolbarDivider.setBackgroundColor(softDivider);

        // Pure Flat List Sections (transparent over main background)
        View[] sections = new View[]{
                binding.cardCallSound,
                binding.cardGeneralSound,
                binding.cardBackgroundSync
        };
        for (View section : sections) {
            section.setBackgroundColor(Color.TRANSPARENT);
            section.setClipToOutline(false);
        }

        // Section Headers
        TextView[] headers = new TextView[]{
                binding.textHeaderCallSound,
                binding.textHeaderGeneralSound
        };
        for (TextView tv : headers) {
            tv.setTextColor(g.getPrimary());
        }

        // Primary labels matched directly to main background
        TextView[] titles = new TextView[]{
                binding.textCallRingtoneToggleTitle,
                binding.textCallRingtoneLabel,
                binding.textCallVolumeLabel,
                binding.textAscendingRingTitle,
                binding.textCallVibrationTitle,
                binding.textCallVibPatternLabel,
                binding.textMasterSoundTitle,
                binding.textMasterVibrationTitle,
                binding.textGeneralSoundLabel,
                binding.textGeneralVolumeLabel,
                binding.textGeneralVibPatternLabel,
                binding.textSyncReconnectingTitle
        };
        for (TextView tv : titles) {
            tv.setTextColor(g.getPrimaryText());
        }

        // Secondary subtitles matched directly to main background
        TextView[] subtitles = new TextView[]{
                binding.textCallRingtoneToggleDesc,
                binding.textCallRingtoneValue,
                binding.textCallVolumeNote,
                binding.textAscendingRingDesc,
                binding.textCallVibrationDesc,
                binding.textCallVibPatternValue,
                binding.textMasterSoundDesc,
                binding.textMasterVibrationDesc,
                binding.textGeneralSoundValue,
                binding.textGeneralVolumeNote,
                binding.textGeneralVibPatternValue,
                binding.textSyncReconnectingDesc
        };
        for (TextView tv : subtitles) {
            tv.setTextColor(g.getSecondaryText());
        }

        // Accent values
        binding.textCallRingtoneVolumeValue.setTextColor(g.getPrimary());
        binding.textGeneralVolumeValue.setTextColor(g.getPrimary());

        // Icons
        ColorStateList primaryTint = ColorStateList.valueOf(g.getPrimary());
        ImageView[] primaryIcons = new ImageView[]{
                binding.imgCallRingtoneToggle,
                binding.imgCallRingtonePicker,
                binding.imgCallVolume,
                binding.imgCallVibration,
                binding.imgMasterSound,
                binding.imgMasterVibration,
                binding.imgGeneralSoundPicker,
                binding.imgGeneralVolume,
                binding.imgSyncReconnectingNotif
        };
        for (ImageView iv : primaryIcons) {
            iv.setImageTintList(primaryTint);
        }

        ColorStateList arrowTint = ColorStateList.valueOf(g.getSecondaryText());
        binding.imgCallRingtoneArrow.setImageTintList(arrowTint);
        binding.imgCallVibArrow.setImageTintList(arrowTint);
        binding.imgGeneralSoundArrow.setImageTintList(arrowTint);
        binding.imgGeneralVibArrow.setImageTintList(arrowTint);

        // Dividers
        View[] dividers = new View[]{
                binding.dividerCall1,
                binding.dividerCall2,
                binding.dividerCall3,
                binding.dividerCall4,
                binding.dividerCall5,
                binding.dividerGeneral1,
                binding.dividerGeneral2,
                binding.dividerGeneral3,
                binding.dividerGeneral4
        };
        for (View div : dividers) {
            div.setBackgroundColor(softDivider);
        }

        // MaterialSwitches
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

        MaterialSwitch[] switches = new MaterialSwitch[]{
                binding.switchCallRingtone,
                binding.switchAscendingRingtone,
                binding.switchCallVibration,
                binding.switchMasterSound,
                binding.switchMasterVibration,
                binding.switchSyncReconnectingNotif
        };
        for (MaterialSwitch sw : switches) {
            sw.setThumbTintList(thumbTint);
            sw.setTrackTintList(trackTint);
            sw.setTrackDecorationTintList(trackDecoTint);
        }

        // Sliders
        Slider[] sliders = new Slider[]{
                binding.sliderCallRingtoneVolume,
                binding.sliderGeneralVolume
        };
        ColorStateList sliderActive = ColorStateList.valueOf(g.getPrimary());
        ColorStateList sliderInactive = ColorStateList.valueOf(g.getDivider());
        for (Slider sl : sliders) {
            sl.setTrackActiveTintList(sliderActive);
            sl.setTrackInactiveTintList(sliderInactive);
            sl.setThumbTintList(sliderActive);
            sl.setHaloTintList(ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.getPrimary(), 45)));
        }

        // Preview & Notification Settings Tonal Buttons
        MaterialButton[] tonalButtons = new MaterialButton[]{
                binding.btnPreviewCallRingtone,
                binding.btnPreviewGeneralSound,
                binding.btnNotificationSettings
        };
        for (MaterialButton btn : tonalButtons) {
            btn.setBackgroundTintList(ColorStateList.valueOf(tonalBtnTheme.getBackgroundColor()));
            btn.setTextColor(tonalBtnTheme.getTextColor());
            btn.setIconTint(ColorStateList.valueOf(tonalBtnTheme.getTextColor()));
        }

        // Reset All Button
        binding.btnRestoreNotificationDefaults.setTextColor(g.getError());
        binding.btnRestoreNotificationDefaults.setIconTint(ColorStateList.valueOf(g.getError()));
        binding.btnRestoreNotificationDefaults.setStrokeColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.getError(), 120)));

        // Custom Audio Warning Banner
        int warnBg = ColorUtils.setAlphaComponent(g.getError(), 24);
        int warnStroke = ColorUtils.setAlphaComponent(g.getError(), 90);
        com.msi.openchat.core.theme.GlassEffectStyler.styleSurface(
                binding.cardCustomAudioWarning,
                resolved,
                warnBg,
                warnStroke,
                12f,
                1f,
                true
        );
        binding.imgCustomAudioWarning.setImageTintList(ColorStateList.valueOf(g.getError()));
        binding.textCustomAudioWarning.setTextColor(g.getError());
    }
}
