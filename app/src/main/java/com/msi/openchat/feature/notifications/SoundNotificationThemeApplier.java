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
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.SystemBarsThemeAdapter;
import com.msi.openchat.core.theme.ThemeConfig;
import com.msi.openchat.core.theme.ThemeResolver;

/**
 * Applies OpenChat's Dynamic Theme Engine tokens cleanly across SoundNotificationActivity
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
        ResolvedComponentTheme primaryBtnTheme = resolved.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY);
        ResolvedComponentTheme tonalBtnTheme = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);

        float density = binding.getRoot().getResources().getDisplayMetrics().density;
        float cardRadiusPx = cardTheme.getCornerRadiusDp() * density;

        SystemBarsThemeAdapter.INSTANCE.apply(
                activity,
                binding.soundNotifRoot,
                g.getSurface(),
                g.getBackground()
        );

        binding.scrollSoundNotification.setBackgroundColor(g.getBackground());
        binding.layoutSoundNotifContent.setBackgroundColor(Color.TRANSPARENT);

        binding.layoutSoundNotifHeader.setBackgroundColor(g.getSurface());
        binding.toolbarSoundNotification.setBackgroundColor(Color.TRANSPARENT);
        binding.toolbarSoundNotification.setTitleTextColor(g.getPrimaryText());
        Drawable navIcon = binding.toolbarSoundNotification.getNavigationIcon();
        if (navIcon != null) {
            Drawable wrapped = navIcon.mutate();
            wrapped.setTint(g.getPrimaryText());
            binding.toolbarSoundNotification.setNavigationIcon(wrapped);
        }
        binding.toolbarSoundNotification.setNavigationIconTint(g.getPrimaryText());
        binding.viewSoundNotifToolbarDivider.setBackgroundColor(g.getDivider());

        // Cards
        MaterialCardView[] cards = new MaterialCardView[]{
                binding.cardCallSound,
                binding.cardGeneralSound,
                binding.cardCategories,
                binding.cardBackgroundSync,
                binding.cardAdvancedControls
        };
        for (MaterialCardView card : cards) {
            card.setCardBackgroundColor(cardTheme.getBackgroundColor());
            card.setStrokeColor(cardTheme.getBorderColor());
            card.setRadius(cardRadiusPx);
        }

        // Section Headers
        TextView[] headers = new TextView[]{
                binding.textHeaderCallSound,
                binding.textHeaderGeneralSound,
                binding.textHeaderCategories,
                binding.textCategoriesSubtitle,
                binding.textHeaderBackgroundSync,
                binding.textHeaderAdvanced
        };
        for (TextView tv : headers) {
            tv.setTextColor(g.getSecondaryText());
        }

        // Primary labels inside cards
        TextView[] titles = new TextView[]{
                binding.textCallRingtoneToggleTitle,
                binding.textCallRingtoneLabel,
                binding.textCallVolumeLabel,
                binding.textAscendingRingTitle,
                binding.textCallVibrationTitle,
                binding.textCallVibPatternLabel,
                binding.textMandatoryCallsTitle,
                binding.textMasterSoundTitle,
                binding.textMasterVibrationTitle,
                binding.textGeneralSoundLabel,
                binding.textGeneralVolumeLabel,
                binding.textGeneralVibPatternLabel,
                binding.textRespectRingerTitle,
                binding.textSoundCooldownTitle,
                binding.textBgSyncVisibleTitle,
                binding.textBgSyncKeepActiveTitle,
                binding.textReconnectingTitle,
                binding.textReconnectionSoundTitle,
                binding.textReconnectionVibTitle,
                binding.textConnectionRestoredTitle,
                binding.textConnectionLostTitle,
                binding.textSuppressReconnectTitle,
                binding.textQuietHoursTitle,
                binding.textRespectDndTitle,
                binding.textLockscreenPrivacyTitle,
                binding.textBadgesTitle,
                binding.textGroupingTitle,
                binding.textMutedConversationsTitle
        };
        for (TextView tv : titles) {
            tv.setTextColor(cardTheme.getTextColor());
        }

        // Secondary subtitles inside cards
        TextView[] subtitles = new TextView[]{
                binding.textCallRingtoneToggleDesc,
                binding.textCallRingtoneValue,
                binding.textCallVolumeNote,
                binding.textAscendingRingDesc,
                binding.textCallVibrationDesc,
                binding.textCallVibPatternValue,
                binding.textMandatoryCallsDesc,
                binding.textMasterSoundDesc,
                binding.textMasterVibrationDesc,
                binding.textGeneralSoundValue,
                binding.textGeneralVolumeNote,
                binding.textGeneralVibPatternValue,
                binding.textRespectRingerDesc,
                binding.textSoundCooldownDesc,
                binding.textBgSyncVisibleDesc,
                binding.textBgSyncKeepActiveDesc,
                binding.textReconnectingDesc,
                binding.textReconnectionSoundDesc,
                binding.textReconnectionVibDesc,
                binding.textConnectionRestoredDesc,
                binding.textConnectionLostDesc,
                binding.textSuppressReconnectDesc,
                binding.textQuietHoursSummary,
                binding.textRespectDndDesc,
                binding.textLockscreenPrivacyDesc,
                binding.textBadgesDesc,
                binding.textGroupingDesc,
                binding.textMutedConversationsSummary
        };
        for (TextView tv : subtitles) {
            tv.setTextColor(cardTheme.getSecondaryTextColor());
        }

        // Accent values & badge
        binding.textCallRingtoneVolumeValue.setTextColor(g.getPrimary());
        binding.textGeneralVolumeValue.setTextColor(g.getPrimary());
        binding.badgeMandatoryCalls.setBackgroundTintList(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.getPrimary(), 28))
        );
        binding.badgeMandatoryCalls.setTextColor(g.getPrimary());

        // Icons
        ColorStateList primaryTint = ColorStateList.valueOf(g.getPrimary());
        ImageView[] primaryIcons = new ImageView[]{
                binding.imgCallRingtoneToggle,
                binding.imgCallRingtonePicker,
                binding.imgCallVolume,
                binding.imgCallVibration,
                binding.imgMandatoryCalls,
                binding.imgMasterSound,
                binding.imgMasterVibration,
                binding.imgGeneralSoundPicker,
                binding.imgGeneralVolume,
                binding.imgBgSyncVisible,
                binding.imgQuietHours,
                binding.imgMutedConversations
        };
        for (ImageView iv : primaryIcons) {
            iv.setImageTintList(primaryTint);
        }

        ColorStateList arrowTint = ColorStateList.valueOf(cardTheme.getSecondaryTextColor());
        binding.imgCallRingtoneArrow.setImageTintList(arrowTint);
        binding.imgCallVibArrow.setImageTintList(arrowTint);
        binding.imgGeneralSoundArrow.setImageTintList(arrowTint);
        binding.imgGeneralVibArrow.setImageTintList(arrowTint);
        binding.imgQuietHoursArrow.setImageTintList(arrowTint);
        binding.imgMutedConversationsArrow.setImageTintList(arrowTint);

        // Dividers
        View[] dividers = new View[]{
                binding.dividerCall1,
                binding.dividerCall2,
                binding.dividerCall3,
                binding.dividerCall4,
                binding.dividerCall5,
                binding.dividerCall6,
                binding.dividerGeneral1,
                binding.dividerGeneral2,
                binding.dividerGeneral3,
                binding.dividerGeneral4,
                binding.dividerGeneral5,
                binding.dividerGeneral6,
                binding.dividerSync1,
                binding.dividerSync2,
                binding.dividerSync3,
                binding.dividerSync4,
                binding.dividerSync5,
                binding.dividerSync6,
                binding.dividerSync7,
                binding.dividerAdv1,
                binding.dividerAdv2,
                binding.dividerAdv3,
                binding.dividerAdv4,
                binding.dividerAdv5
        };
        for (View div : dividers) {
            div.setBackgroundColor(g.getDivider());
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
                binding.switchMandatoryIncomingCalls,
                binding.switchMasterSound,
                binding.switchMasterVibration,
                binding.switchRespectDeviceRinger,
                binding.switchNotifSoundCooldown,
                binding.switchBgSyncVisible,
                binding.switchBgSyncKeepActive,
                binding.switchReconnectingNotif,
                binding.switchReconnectionSound,
                binding.switchReconnectionVibration,
                binding.switchConnectionRestored,
                binding.switchConnectionLost,
                binding.switchSuppressRepeatedReconnect,
                binding.switchRespectDnd,
                binding.switchHideLockscreen,
                binding.switchBadgesEnabled,
                binding.switchGroupingEnabled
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

        // Preview & OS Settings Tonal Buttons
        MaterialButton[] tonalButtons = new MaterialButton[]{
                binding.btnPreviewCallRingtone,
                binding.btnPreviewGeneralSound,
                binding.btnOsNotificationSettings
        };
        for (MaterialButton btn : tonalButtons) {
            btn.setBackgroundTintList(ColorStateList.valueOf(tonalBtnTheme.getBackgroundColor()));
            btn.setTextColor(tonalBtnTheme.getTextColor());
            btn.setIconTint(ColorStateList.valueOf(tonalBtnTheme.getTextColor()));
        }

        // Primary Test Notification Button
        binding.btnTestNotification.setBackgroundTintList(ColorStateList.valueOf(primaryBtnTheme.getBackgroundColor()));
        int primaryFg = ThemeResolver.Companion.suggestReadableOnColor(primaryBtnTheme.getBackgroundColor());
        binding.btnTestNotification.setTextColor(primaryFg);
        binding.btnTestNotification.setIconTint(ColorStateList.valueOf(primaryFg));

        // Restore Defaults Danger Button
        binding.btnRestoreNotificationDefaults.setTextColor(g.getError());
        binding.btnRestoreNotificationDefaults.setStrokeColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.getError(), 120)));

        // Custom Audio Warning Banner
        int warnBg = ColorUtils.setAlphaComponent(g.getError(), 24);
        int warnStroke = ColorUtils.setAlphaComponent(g.getError(), 90);
        binding.cardCustomAudioWarning.setCardBackgroundColor(warnBg);
        binding.cardCustomAudioWarning.setStrokeColor(warnStroke);
        binding.imgCustomAudioWarning.setImageTintList(ColorStateList.valueOf(g.getError()));
        binding.textCustomAudioWarning.setTextColor(g.getError());
    }
}
