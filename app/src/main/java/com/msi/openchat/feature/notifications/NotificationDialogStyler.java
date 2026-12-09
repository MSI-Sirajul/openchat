package com.msi.openchat.feature.notifications;

import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.util.DisplayMetrics;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.ColorUtils;

import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

/**
 * Shared AOSP + Material 3 minimalist dialog chrome styler for all Sound & Notification dialogs.
 * Applies 24dp rounded surface background, subtle outline stroke, responsive max width,
 * and flat themed Save/Cancel action buttons.
 */
public final class NotificationDialogStyler {

    private NotificationDialogStyler() {}

    public static void styleShownDialog(
            @NonNull Context context,
            @NonNull AlertDialog dialog,
            @Nullable ResolvedTheme resolvedTheme
    ) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;
        Window window = dialog.getWindow();

        if (window != null && resolvedTheme != null) {
            ResolvedGlobalTheme g = resolvedTheme.getGlobal();
            ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);

            int glassBg = com.msi.openchat.core.theme.GlassEffectStyler.computeGlassSurfaceColor(
                    dlg.getBackgroundColor(), resolvedTheme, true, false
            );
            int glassBorder = com.msi.openchat.core.theme.GlassEffectStyler.computeGlassBorderColor(
                    g.getDivider(), resolvedTheme
            );

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(24f * density);
            bg.setColor(glassBg);
            bg.setStroke(Math.max(1, Math.round(0.9f * density)), glassBorder);

            int hInset = Math.round(18f * density);
            int vInset = Math.round(14f * density);
            window.setBackgroundDrawable(new InsetDrawable(bg, hInset, vInset, hInset, vInset));
            com.msi.openchat.core.ui.AppBlurHelper.applyDialogWindowBlur(
                    window, resolvedTheme.getGlass().getDialogBlurPx()
            );
            window.setDimAmount(resolvedTheme.isDark() ? 0.56f : 0.36f);
        }

        if (window != null) {
            window.setWindowAnimations(com.example.R.style.Style_OpenChat_DialogAnimations);
            int maxWidthPx = Math.round(400f * density);
            int targetWidth = dm.widthPixels > maxWidthPx ? maxWidthPx : ViewGroup.LayoutParams.MATCH_PARENT;
            window.setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        Button positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        Button negative = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
        if (positive != null) {
            positive.setAllCaps(false);
            positive.setTextSize(13.5f);
            if (resolvedTheme != null) {
                positive.setTextColor(resolvedTheme.getGlobal().getPrimary());
            }
        }
        if (negative != null) {
            negative.setAllCaps(false);
            negative.setTextSize(13.5f);
            if (resolvedTheme != null) {
                ResolvedComponentTheme dlg = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG);
                negative.setTextColor(dlg.getSecondaryTextColor());
            }
        }
    }

    /**
     * Computes a responsive max height for a dialog's scrollable list so that header,
     * footer shortcuts, and Save/Cancel buttons remain visible on both portrait and landscape screens.
     */
    public static int computeCompactListMaxHeightPx(@NonNull Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;
        int minPx = Math.round(128f * density);
        int maxPx = Math.round(256f * density);
        int proportionalPx = Math.round(dm.heightPixels * 0.36f);
        return Math.max(minPx, Math.min(maxPx, proportionalPx));
    }

    /**
     * Builds a clean AOSP-style rounded pill background highlight for single-choice dialog rows.
     */
    @NonNull
    public static Drawable buildChoiceRowBackground(
            boolean selected,
            int primaryColor,
            float density
    ) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(14f * density);
        if (selected) {
            gd.setColor(ColorUtils.setAlphaComponent(primaryColor, 26));
            gd.setStroke(Math.max(1, Math.round(0.75f * density)), ColorUtils.setAlphaComponent(primaryColor, 64));
        } else {
            gd.setColor(Color.TRANSPARENT);
        }
        return gd;
    }
}
