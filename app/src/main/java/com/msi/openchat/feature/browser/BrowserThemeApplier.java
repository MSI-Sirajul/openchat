package com.msi.openchat.feature.browser;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.example.databinding.ActivityBrowserBinding;
import com.example.databinding.ActivityBrowserLibraryBinding;
import com.google.android.material.chip.Chip;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.SystemBarsThemeAdapter;

/**
 * Dynamically themes OpenChat's integrated browser, library, dialogs, and overlays
 * using OpenChat's ThemeRuntime tokens (light, dark, AMOLED, custom accent, glass surfaces).
 */
public final class BrowserThemeApplier {

    private BrowserThemeApplier() {}

    public static void applyBrowser(
            @NonNull Activity activity,
            @NonNull ActivityBrowserBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        int barBg = GlassEffectStyler.computeGlassPanelColor(g.getSurface(), resolved, false);

        SystemBarsThemeAdapter.INSTANCE.apply(activity, b.browserRoot, barBg, barBg, false);

        b.browserRoot.setBackgroundColor(g.getBackground());
        b.layoutBrowserTopBar.setBackgroundColor(barBg);
        b.layoutBrowserBottomBar.setBackgroundColor(barBg);
        b.viewBrowserError.layoutBrowserErrorRoot.setBackgroundColor(g.getBackground());

        float density = activity.getResources().getDisplayMetrics().density;
        int pillBg = GlassEffectStyler.computeGlassSurfaceColor(g.getSurfaceVariant(), resolved, false, false);
        int pillStroke = ColorUtils.setAlphaComponent(g.getDivider(), resolved.isDark() ? 160 : 190);

        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(999f * density);
        pill.setColor(pillBg);
        pill.setStroke(Math.max(1, (int) density), pillStroke);
        b.layoutBrowserAddressPill.setBackground(pill);
        b.etBrowserFind.setBackground(pill.getConstantState() != null ? pill.getConstantState().newDrawable().mutate() : pill);

        b.etBrowserUrl.setTextColor(g.getPrimaryText());
        b.etBrowserUrl.setHintTextColor(g.getSecondaryText());
        b.etBrowserFind.setTextColor(g.getPrimaryText());
        b.etBrowserFind.setHintTextColor(g.getSecondaryText());
        b.textBrowserFindCount.setTextColor(g.getSecondaryText());

        ColorStateList primaryTextTint = ColorStateList.valueOf(g.getPrimaryText());
        ColorStateList secondaryTint = ColorStateList.valueOf(g.getSecondaryText());
        ColorStateList accentTint = ColorStateList.valueOf(g.getPrimary());

        tintButton(b.btnBrowserClose, primaryTextTint);
        tintButton(b.btnBrowserMenu, primaryTextTint);
        tintButton(b.btnBrowserBack, primaryTextTint);
        tintButton(b.btnBrowserForward, primaryTextTint);
        tintButton(b.btnBrowserHome, primaryTextTint);
        tintButton(b.btnBrowserBookmark, primaryTextTint);
        tintButton(b.btnBrowserShare, primaryTextTint);
        tintButton(b.btnBrowserReloadStop, secondaryTint);
        tintButton(b.btnBrowserFindPrev, primaryTextTint);
        tintButton(b.btnBrowserFindNext, primaryTextTint);
        tintButton(b.btnBrowserFindClose, primaryTextTint);
        b.imgBrowserIncognitoBadge.setImageTintList(accentTint);

        GradientDrawable tabBadgeBg = new GradientDrawable();
        tabBadgeBg.setShape(GradientDrawable.RECTANGLE);
        tabBadgeBg.setCornerRadius(5f * density);
        tabBadgeBg.setColor(Color.TRANSPARENT);
        tabBadgeBg.setStroke(Math.max(1, (int) (1.5f * density)), g.getPrimaryText());
        b.textBrowserTabCount.setBackground(tabBadgeBg);
        b.textBrowserTabCount.setTextColor(g.getPrimaryText());

        b.progressBrowserLoad.setIndicatorColor(g.getPrimary());
        b.progressBrowserLoad.setTrackColor(Color.TRANSPARENT);

        b.viewBrowserError.imgBrowserErrorIcon.setImageTintList(accentTint);
        b.viewBrowserError.textBrowserErrorTitle.setTextColor(g.getPrimaryText());
        b.viewBrowserError.textBrowserErrorDesc.setTextColor(g.getSecondaryText());
        b.viewBrowserError.btnBrowserErrorRetry.setBackgroundTintList(accentTint);
        b.viewBrowserError.btnBrowserErrorRetry.setTextColor(g.getOnPrimary());
        b.viewBrowserError.btnBrowserErrorHome.setTextColor(g.getPrimary());
        b.viewBrowserError.btnBrowserErrorHome.setStrokeColor(ColorStateList.valueOf(g.getDivider()));
    }

    public static void applyLibrary(
            @NonNull Activity activity,
            @NonNull ActivityBrowserLibraryBinding b,
            @NonNull ResolvedTheme resolved
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        int barBg = GlassEffectStyler.computeGlassPanelColor(g.getSurface(), resolved, false);

        SystemBarsThemeAdapter.INSTANCE.apply(activity, b.browserLibraryRoot, barBg, g.getBackground(), false);

        b.browserLibraryRoot.setBackgroundColor(g.getBackground());
        b.layoutLibraryHeader.setBackgroundColor(barBg);
        b.toolbarBrowserLibrary.setTitleTextColor(g.getPrimaryText());
        b.toolbarBrowserLibrary.setNavigationIconTint(g.getPrimaryText());
        tintButton(b.btnLibraryOpenBrowser, ColorStateList.valueOf(g.getPrimary()));
        tintButton(b.btnLibraryClear, ColorStateList.valueOf(g.getSecondaryText()));

        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        ColorStateList chipBg = new ColorStateList(
                states,
                new int[]{g.getPrimary(), ColorUtils.setAlphaComponent(g.getSurfaceVariant(), 220)}
        );
        ColorStateList chipText = new ColorStateList(
                states,
                new int[]{g.getOnPrimary(), g.getPrimaryText()}
        );
        ColorStateList chipStroke = new ColorStateList(
                states,
                new int[]{g.getPrimary(), ColorUtils.setAlphaComponent(g.getDivider(), 180)}
        );

        Chip[] chips = new Chip[]{
                b.chipLibBookmarks,
                b.chipLibHistory,
                b.chipLibDownloads,
                b.chipLibPermissions,
                b.chipLibSettings
        };
        for (Chip c : chips) {
            c.setChipBackgroundColor(chipBg);
            c.setTextColor(chipText);
            c.setChipStrokeColor(chipStroke);
            c.setChipStrokeWidth(activity.getResources().getDisplayMetrics().density);
            c.setCheckedIconVisible(false);
        }
    }

    public static void styleCard(@NonNull View view, @NonNull ResolvedTheme resolved, boolean highlighted) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        int bg = highlighted
                ? ColorUtils.setAlphaComponent(g.getPrimary(), resolved.isDark() ? 38 : 22)
                : GlassEffectStyler.computeGlassSurfaceColor(g.getSurface(), resolved, false, false);
        int border = highlighted ? g.getPrimary() : ColorUtils.setAlphaComponent(g.getDivider(), resolved.isDark() ? 150 : 185);
        GlassEffectStyler.styleSurface(
                view,
                resolved,
                bg,
                border,
                14f,
                highlighted ? 1.5f : 1f
        );
    }

    private static void tintButton(@NonNull ImageButton btn, @NonNull ColorStateList tint) {
        btn.setImageTintList(tint);
    }
}
