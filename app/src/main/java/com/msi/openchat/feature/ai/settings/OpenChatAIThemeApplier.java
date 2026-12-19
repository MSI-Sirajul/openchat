package com.msi.openchat.feature.ai.settings;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.R;
import com.example.databinding.ActivityOpenchatAiSettingsBinding;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.divider.MaterialDivider;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputLayout;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedAiStudioTheme;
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
 * tokens, wallpaper scrims, blur settings, system bars, M3 capsule buttons, TextInputLayouts,
 * semantic green active indicators, and GlassEffectStyler.
 */
public final class OpenChatAIThemeApplier {

    public static final String TAG_KEEP_TINT = "keep_tint";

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
        ResolvedAiStudioTheme ai = resolved.getAiStudio();
        AppBackgroundConfig wpCfg = g.getWallpaper().toAppBackgroundConfig();
        boolean hasWallpaper = wpCfg.isCustom();
        int barBg = hasWallpaper
                ? ColorUtils.setAlphaComponent(ai.getSurface(), AppBackgroundManager.INSTANCE.computeBarAlpha(wpCfg))
                : GlassEffectStyler.computeGlassPanelColor(ai.getSurface(), resolved, false);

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

        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
                b.layoutAiSettingsHeader,
                activity.getWindow(),
                resolved,
                ai.getSurface(),
                false,
                null,
                b.imgAiSettingsBackground,
                b.viewAiSettingsScrim
        );
        b.toolbarAiSettings.setBackgroundColor(Color.TRANSPARENT);
        b.toolbarAiSettings.setTitleTextColor(g.getPrimaryText());
        Drawable nav = b.toolbarAiSettings.getNavigationIcon();
        if (nav != null) {
            Drawable wrapped = nav.mutate();
            wrapped.setTint(g.getPrimaryText());
            b.toolbarAiSettings.setNavigationIcon(wrapped);
        }
        b.toolbarAiSettings.setNavigationIconTint(g.getPrimaryText());
        android.view.Menu menu = b.toolbarAiSettings.getMenu();
        if (menu != null) {
            for (int i = 0; i < menu.size(); i++) {
                Drawable icon = menu.getItem(i).getIcon();
                if (icon != null) {
                    Drawable wrappedIcon = icon.mutate();
                    wrappedIcon.setTint(g.getPrimaryText());
                    menu.getItem(i).setIcon(wrappedIcon);
                }
            }
        }
        b.viewAiToolbarDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.getDivider(), 130));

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

    @ColorInt
    public static int resolveActiveGreen(@NonNull Context context, @NonNull ResolvedTheme resolved) {
        return resolved.getAiStudio().getActiveGreen();
    }

    public static void applyActiveCardHighlight(
            @NonNull View surface,
            @NonNull ResolvedTheme resolved,
            boolean active
    ) {
        if (active) {
            int green = resolveActiveGreen(surface.getContext(), resolved);
            int bg = ColorUtils.setAlphaComponent(green, resolved.isDark() ? 14 : 10);
            int stroke = ColorUtils.setAlphaComponent(green, resolved.isDark() ? 195 : 165);
            GlassEffectStyler.styleSurface(surface, resolved, bg, stroke, 12f, 1.5f, false);
        } else {
            surface.setBackgroundColor(Color.TRANSPARENT);
            surface.setClipToOutline(false);
        }
    }

    public static void styleActivePillContainer(
            @Nullable View pillContainer,
            @Nullable View dotView,
            @Nullable TextView labelView,
            @NonNull ResolvedTheme resolved
    ) {
        Context ctx = pillContainer != null ? pillContainer.getContext()
                : (labelView != null ? labelView.getContext() : null);
        if (ctx == null) return;
        float density = ctx.getResources().getDisplayMetrics().density;
        int green = resolveActiveGreen(ctx, resolved);
        int bg = ColorUtils.setAlphaComponent(green, resolved.isDark() ? 38 : 24);
        int stroke = ColorUtils.setAlphaComponent(green, resolved.isDark() ? 140 : 115);
        int textColor = resolved.isDark()
                ? ColorUtils.blendARGB(green, Color.WHITE, 0.25f)
                : ColorUtils.blendARGB(green, Color.BLACK, 0.20f);

        if (pillContainer != null) {
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.RECTANGLE);
            gd.setCornerRadius(999f * density);
            gd.setColor(bg);
            gd.setStroke(Math.max(1, Math.round(1f * density)), stroke);
            pillContainer.setBackground(gd);
        }
        if (dotView != null) {
            dotView.setBackgroundTintList(ColorStateList.valueOf(green));
        }
        if (labelView != null) {
            labelView.setTextColor(textColor);
        }
    }

    public static void styleActiveSelectionButton(
            @NonNull MaterialButton button,
            @NonNull ResolvedTheme resolved,
            boolean active
    ) {
        if (active) {
            int green = resolveActiveGreen(button.getContext(), resolved);
            int bg = ColorUtils.setAlphaComponent(green, resolved.isDark() ? 42 : 26);
            int stroke = ColorUtils.setAlphaComponent(green, resolved.isDark() ? 150 : 120);
            int textColor = resolved.isDark()
                    ? ColorUtils.blendARGB(green, Color.WHITE, 0.28f)
                    : ColorUtils.blendARGB(green, Color.BLACK, 0.18f);
            float density = button.getResources().getDisplayMetrics().density;
            button.setBackgroundTintList(ColorStateList.valueOf(bg));
            button.setTextColor(textColor);
            button.setIconTint(ColorStateList.valueOf(textColor));
            button.setStrokeColor(ColorStateList.valueOf(stroke));
            button.setStrokeWidth(Math.max(1, Math.round(1f * density)));
        } else {
            button.setStrokeWidth(0);
            styleCapsuleButton(button, resolved);
        }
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
            case GLOBAL_AI: return b.secGlobal.getRoot();
            case USAGE_DIAGNOSTICS: return b.secDiagnostics.getRoot();
            default: return null;
        }
    }

    public static void styleTabChips(@NonNull ViewGroup group, @NonNull ResolvedTheme resolved) {
        ResolvedAiStudioTheme ai = resolved.getAiStudio();
        ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
        int onAccent = com.msi.openchat.core.theme.ThemeResolver.Companion.suggestReadableOnColor(ai.getAccent());
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        ColorStateList bg = new ColorStateList(states, new int[]{ai.getAccent(), tonal.getBackgroundColor()});
        ColorStateList txt = new ColorStateList(states, new int[]{onAccent, tonal.getTextColor()});
        ColorStateList stroke = new ColorStateList(states, new int[]{ai.getAccent(), ai.getCardStroke()});
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof Chip) {
                applyChipColors((Chip) child, bg, txt, stroke);
            }
        }
    }

    private static void styleSingleChip(@NonNull Chip chip, @NonNull ResolvedTheme resolved) {
        ResolvedAiStudioTheme ai = resolved.getAiStudio();
        ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
        int onAccent = com.msi.openchat.core.theme.ThemeResolver.Companion.suggestReadableOnColor(ai.getAccent());
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        ColorStateList bg = new ColorStateList(states, new int[]{ai.getAccent(), tonal.getBackgroundColor()});
        ColorStateList txt = new ColorStateList(states, new int[]{onAccent, tonal.getTextColor()});
        ColorStateList stroke = new ColorStateList(states, new int[]{ai.getAccent(), ai.getCardStroke()});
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
        if (TAG_KEEP_TINT.equals(view.getTag())) {
            return;
        }
        ResolvedGlobalTheme g = resolved.getGlobal();
        int softDivider = ColorUtils.setAlphaComponent(g.getDivider(), 130);
        if (view instanceof MaterialDivider) {
            ((MaterialDivider) view).setDividerColor(softDivider);
        } else if ("ai_surface_section".equals(view.getTag()) || "ai_surface_row".equals(view.getTag())) {
            view.setBackgroundColor(Color.TRANSPARENT);
            view.setClipToOutline(false);
        } else if ("ai_divider".equals(view.getTag())) {
            view.setBackgroundColor(softDivider);
        } else if (view instanceof TextInputLayout) {
            styleTextInputLayout((TextInputLayout) view, g, resolved);
        } else if (view instanceof EditText) {
            EditText et = (EditText) view;
            et.setTextColor(g.getPrimaryText());
            et.setHintTextColor(g.getSecondaryText());
        } else if (view instanceof LinearProgressIndicator) {
            LinearProgressIndicator lpi = (LinearProgressIndicator) view;
            lpi.setIndicatorColor(resolved.getAiStudio().getAccent());
            lpi.setTrackColor(ColorUtils.setAlphaComponent(g.getDivider(), 150));
        } else if (view instanceof MaterialSwitch) {
            styleSwitch((MaterialSwitch) view, g, resolved.getAiStudio());
        } else if (view instanceof RadioButton) {
            ((RadioButton) view).setTextColor(g.getPrimaryText());
            ((RadioButton) view).setButtonTintList(ColorStateList.valueOf(resolved.getAiStudio().getAccent()));
        } else if (view instanceof Chip) {
            styleSingleChip((Chip) view, resolved);
        } else if (view instanceof MaterialButton) {
            styleCapsuleButton((MaterialButton) view, resolved);
        } else if (view instanceof TextView && !(view instanceof android.widget.Button)) {
            TextView tv = (TextView) view;
            int id = tv.getId();
            if (id == R.id.text_model_compat_warning) {
                tv.setTextColor(g.getError());
            } else if (tv.getTextSize() >= 14f * tv.getResources().getDisplayMetrics().scaledDensity) {
                tv.setTextColor(g.getPrimaryText());
            } else {
                tv.setTextColor(g.getSecondaryText());
            }
        } else if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            if (iv.getDrawable() != null && iv.getTag() == null) {
                int id = iv.getId();
                if (id == R.id.btn_mem_item_delete || id == R.id.btn_auto_item_delete) {
                    iv.setImageTintList(ColorStateList.valueOf(g.getError()));
                } else if (id == R.id.img_ai_nav_chevron) {
                    iv.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
                } else {
                    iv.setImageTintList(ColorStateList.valueOf(resolved.getAiStudio().getAccent()));
                }
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                styleTree(vg.getChildAt(i), resolved);
            }
        }
    }

    private static void styleTextInputLayout(
            @NonNull TextInputLayout til,
            @NonNull ResolvedGlobalTheme g,
            @NonNull ResolvedTheme resolved
    ) {
        int accent = resolved.getAiStudio().getAccent();
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_focused},
                new int[]{}
        };
        int strokeUnfocused = ColorUtils.setAlphaComponent(resolved.getAiStudio().getCardStroke(), 220);
        til.setBoxStrokeColorStateList(new ColorStateList(states, new int[]{accent, strokeUnfocused}));
        til.setHintTextColor(ColorStateList.valueOf(accent));
        til.setDefaultHintTextColor(ColorStateList.valueOf(g.getSecondaryText()));
        til.setEndIconTintList(ColorStateList.valueOf(g.getSecondaryText()));
        til.setBoxBackgroundColor(Color.TRANSPARENT);
    }

    private static void styleCapsuleButton(@NonNull MaterialButton btn, @NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        ResolvedAiStudioTheme ai = resolved.getAiStudio();
        int id = btn.getId();
        if (btn.getStrokeWidth() > 0) {
            int fg = (id == R.id.btn_auto_item_delete) ? g.getError() : ai.getAccent();
            btn.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
            btn.setTextColor(fg);
            btn.setIconTint(ColorStateList.valueOf(fg));
            btn.setStrokeColor(ColorStateList.valueOf(ai.getCardStroke()));
            return;
        }
        boolean isPrimaryFilled = id == R.id.btn_custom_test_save
                || id == R.id.btn_model_activate
                || id == R.id.btn_ai_theme_preview
                || id == R.id.btn_auto_create_rule
                || id == R.id.btn_providers_cloud_sync
                || id == R.id.btn_ai_global_sync_now;
        if (isPrimaryFilled) {
            int onAccent = com.msi.openchat.core.theme.ThemeResolver.Companion.suggestReadableOnColor(ai.getAccent());
            btn.setBackgroundTintList(ColorStateList.valueOf(ai.getAccent()));
            btn.setTextColor(onAccent);
            btn.setIconTint(ColorStateList.valueOf(onAccent));
        } else {
            ResolvedComponentTheme tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL);
            btn.setBackgroundTintList(ColorStateList.valueOf(tonal.getBackgroundColor()));
            btn.setTextColor(tonal.getTextColor());
            btn.setIconTint(ColorStateList.valueOf(tonal.getIconColor()));
        }
    }

    private static void styleSwitch(@NonNull MaterialSwitch sw, @NonNull ResolvedGlobalTheme g, @NonNull ResolvedAiStudioTheme ai) {
        sw.setTextColor(g.getPrimaryText());
        int onAccent = com.msi.openchat.core.theme.ThemeResolver.Companion.suggestReadableOnColor(ai.getAccent());
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[]{onAccent, g.getSecondaryText()}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{ai.getAccent(), ColorUtils.setAlphaComponent(g.getSurfaceVariant(), 220)}));
        sw.setTrackDecorationTintList(new ColorStateList(states, new int[]{ai.getAccent(), ai.getCardStroke()}));
    }
}
