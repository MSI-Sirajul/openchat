package com.msi.openchat.feature.ai.settings;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.example.R;
import com.example.databinding.ActivityOpenchatAiSettingsBinding;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.SystemBarsThemeAdapter;
import com.msi.openchat.core.theme.ThemeConfig;
import com.msi.openchat.core.ui.AppBackgroundConfig;
import com.msi.openchat.core.ui.AppBackgroundManager;

import java.util.EnumSet;
import java.util.Set;

/**
 * Dynamically themes OpenChat AI Studio screens lazily on demand using OpenChat's ThemeRuntime
 * tokens, wallpaper scrims, system bars, M3 capsule buttons, and GlassEffectStyler.
 */
public final class OpenChatAIThemeApplier {

    private OpenChatAIThemeApplier() {}

    public static void apply(
            @NonNull Activity activity,
            @NonNull ActivityOpenchatAiSettingsBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        EnumSet<OpenChatAISettingsSection> themed = EnumSet.noneOf(OpenChatAISettingsSection.class);
        apply(activity, b, resolved, OpenChatAISettingsSection.DASHBOARD, themed);
    }

    public static void apply(
            @NonNull Activity activity,
            @NonNull ActivityOpenchatAiSettingsBinding b,
            @NonNull ResolvedTheme resolved,
            @NonNull OpenChatAISettingsSection activeSection,
            @NonNull Set<OpenChatAISettingsSection> themedSections
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int barBg = hasWallpaper
                ? ColorUtils.setAlphaComponent(g.getSurface(), AppBackgroundManager.INSTANCE.computeBarAlpha(wpCfg))
                : g.getSurface();

        SystemBarsThemeAdapter.INSTANCE.apply(
                activity,
                b.aiSettingsRoot,
                barBg,
                hasWallpaper ? barBg : g.getBackground(),
                hasWallpaper
        );
        if (hasWallpaper) {
            activity.getWindow().getDecorView().setBackgroundColor(g.getBackground());
        }

        AppBackgroundManager.INSTANCE.applyBackground(
                b.imgAiSettingsBackground,
                b.viewAiSettingsScrim,
                wpCfg,
                resolved.isDark(),
                false,
                resolved.getGlass().getWallpaperBlurDp()
        );

        b.aiSettingsRoot.setBackgroundColor(hasWallpaper ? Color.TRANSPARENT : g.getBackground());
        b.scrollAiSettings.setBackgroundColor(Color.TRANSPARENT);

        b.layoutAiSettingsHeader.setBackgroundColor(barBg);
        b.toolbarAiSettings.setBackgroundColor(Color.TRANSPARENT);
        b.toolbarAiSettings.setTitleTextColor(g.getPrimaryText());
        Drawable nav = b.toolbarAiSettings.getNavigationIcon();
        if (nav != null) {
            Drawable wrapped = nav.mutate();
            wrapped.setTint(g.getPrimaryText());
            b.toolbarAiSettings.setNavigationIcon(wrapped);
        }
        b.toolbarAiSettings.setNavigationIconTint(g.getPrimaryText());
        b.viewAiToolbarDivider.setBackgroundColor(g.getDivider());

        styleTabChips(b.chipGroupAiSections, resolved);
        themedSections.clear();
        View activeRoot = resolveSectionView(b, activeSection);
        styleSectionIfNeeded(activeRoot, activeSection, resolved, themedSections);
    }

    public static void styleSectionIfNeeded(
            @Nullable View sectionRoot,
            @NonNull OpenChatAISettingsSection section,
            @Nullable ResolvedTheme resolved,
            @NonNull Set<OpenChatAISettingsSection> themedSections
    ) {
        if (sectionRoot == null || resolved == null || themedSections.contains(section)) {
            return;
        }
        styleTree(sectionRoot, resolved);
        themedSections.add(section);
    }

    @Nullable
    private static View resolveSectionView(
            @NonNull ActivityOpenchatAiSettingsBinding b,
            @NonNull OpenChatAISettingsSection section
    ) {
        switch (section) {
            case DASHBOARD: return b.secDashboard.getRoot();
            case PROVIDERS: return b.secProviders.getRoot();
            case CUSTOM_ENDPOINT: return b.secCustomEndpoint.getRoot();
            case MODEL_DISCOVERY: return b.secDiscovery.getRoot();
            case MODEL_SELECTION: return b.secModelSelect.getRoot();
            case PERSONAL_AI: return b.secPersonal.getRoot();
            case MEMORY_CONTEXT: return b.secMemory.getRoot();
            case CAPABILITIES: return b.secCapabilities.getRoot();
            case PERMISSIONS: return b.secPermissions.getRoot();
            case THEME_CONTROL: return b.secTheme.getRoot();
            case AUTOMATION: return b.secAutomation.getRoot();
            case USAGE_DIAGNOSTICS: return b.secDiagnostics.getRoot();
            default: return null;
        }
    }

    public static void styleTabChips(@NonNull ViewGroup group, @NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        ColorStateList bg = new ColorStateList(states, new int[]{g.getPrimary(), tonal.getBackgroundColor()});
        ColorStateList txt = new ColorStateList(states, new int[]{g.getOnPrimary(), tonal.getTextColor()});
        ColorStateList stroke = new ColorStateList(states, new int[]{g.getPrimary(), g.getDivider()});
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof Chip) {
                applyChipColors((Chip) child, bg, txt, stroke);
            }
        }
    }

    private static void styleSingleChip(@NonNull Chip chip, @NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        ColorStateList bg = new ColorStateList(states, new int[]{g.getPrimary(), tonal.getBackgroundColor()});
        ColorStateList txt = new ColorStateList(states, new int[]{g.getOnPrimary(), tonal.getTextColor()});
        ColorStateList stroke = new ColorStateList(states, new int[]{g.getPrimary(), g.getDivider()});
        applyChipColors(chip, bg, txt, stroke);
    }

    private static void applyChipColors(
            @NonNull Chip chip,
            @NonNull ColorStateList bg,
            @NonNull ColorStateList txt,
            @NonNull ColorStateList stroke
    ) {
        chip.setChipBackgroundColor(bg);
        chip.setTextColor(txt);
        chip.setChipIconTint(txt);
        chip.setCheckedIconTint(txt);
        chip.setChipStrokeColor(stroke);
    }

    public static void styleTree(@NonNull View view, @NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        if (view instanceof MaterialCardView) {
            GlassEffectStyler.styleCard((MaterialCardView) view, resolved);
        } else if (view instanceof MaterialSwitch) {
            styleSwitch((MaterialSwitch) view, g);
        } else if (view instanceof RadioButton) {
            ((RadioButton) view).setTextColor(g.getPrimaryText());
            ((RadioButton) view).setButtonTintList(ColorStateList.valueOf(g.getPrimary()));
        } else if (view instanceof Chip) {
            styleSingleChip((Chip) view, resolved);
        } else if (view instanceof MaterialButton) {
            styleCapsuleButton((MaterialButton) view, resolved);
        } else if (view instanceof TextView && !(view instanceof android.widget.Button)) {
            TextView tv = (TextView) view;
            if (tv.getTextSize() >= 14f * tv.getResources().getDisplayMetrics().scaledDensity) {
                tv.setTextColor(g.getPrimaryText());
            } else {
                tv.setTextColor(g.getSecondaryText());
            }
        } else if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            if (iv.getDrawable() != null && iv.getTag() == null) {
                iv.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                styleTree(vg.getChildAt(i), resolved);
            }
        }
    }

    private static void styleCapsuleButton(@NonNull MaterialButton btn, @NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        int id = btn.getId();
        if (btn.getStrokeWidth() > 0) {
            btn.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
            btn.setTextColor(g.getPrimary());
            btn.setIconTint(ColorStateList.valueOf(g.getPrimary()));
            btn.setStrokeColor(ColorStateList.valueOf(g.getDivider()));
            return;
        }
        boolean isPrimaryFilled = id == R.id.btn_custom_test_save
                || id == R.id.btn_model_activate
                || id == R.id.btn_personal_save
                || id == R.id.btn_ai_theme_preview
                || id == R.id.btn_auto_create_rule;
        if (isPrimaryFilled) {
            btn.setBackgroundTintList(ColorStateList.valueOf(g.getPrimary()));
            btn.setTextColor(g.getOnPrimary());
            btn.setIconTint(ColorStateList.valueOf(g.getOnPrimary()));
        } else {
            ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
            btn.setBackgroundTintList(ColorStateList.valueOf(tonal.getBackgroundColor()));
            btn.setTextColor(tonal.getTextColor());
            btn.setIconTint(ColorStateList.valueOf(tonal.getIconColor()));
        }
    }

    private static void styleSwitch(@NonNull MaterialSwitch sw, @NonNull ResolvedGlobalTheme g) {
        sw.setTextColor(g.getPrimaryText());
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[]{g.getOnPrimary(), g.getSecondaryText()}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{g.getPrimary(), ColorUtils.setAlphaComponent(g.getSurfaceVariant(), 220)}));
        sw.setTrackDecorationTintList(new ColorStateList(states, new int[]{g.getPrimary(), g.getDivider()}));
    }
}
