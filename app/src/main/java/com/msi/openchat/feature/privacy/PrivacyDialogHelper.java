package com.msi.openchat.feature.privacy;

import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.example.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.privacy.PrivacyConfig;
import com.msi.openchat.core.privacy.ScreenSecurityManager;
import com.msi.openchat.core.theme.ResolvedComponentTheme;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;
import com.msi.openchat.feature.notifications.NotificationDialogStyler;

/**
 * Clean, responsive, theme-aware dialog builders for Privacy &amp; Security controls.
 * Reuses {@link NotificationDialogStyler} so dialog chrome matches the rest of OpenChat.
 */
public final class PrivacyDialogHelper {

    public interface IntChoiceCallback {
        void onSelected(int value);
    }

    public interface ModeChoiceCallback {
        void onSelected(@NonNull PrivacyConfig.NotificationPrivacyMode mode);
    }

    public interface CleanupCategoriesCallback {
        void onSaved(boolean temp, boolean thumbs, boolean media, boolean downloads, boolean security);
    }

    private PrivacyDialogHelper() {}

    @NonNull
    public static String formatTimeout(@NonNull Context ctx, int seconds) {
        switch (seconds) {
            case 15:
                return ctx.getString(R.string.privacy_timeout_15s);
            case 30:
                return ctx.getString(R.string.privacy_timeout_30s);
            case 60:
                return ctx.getString(R.string.privacy_timeout_1m);
            case 300:
                return ctx.getString(R.string.privacy_timeout_5m);
            case 900:
                return ctx.getString(R.string.privacy_timeout_15m);
            default:
                return ctx.getString(R.string.privacy_timeout_off);
        }
    }

    @NonNull
    public static String formatRetentionDays(@NonNull Context ctx, int days) {
        if (days <= 1) return ctx.getString(R.string.privacy_retention_1_day);
        return ctx.getString(R.string.privacy_retention_days_format, days);
    }

    @NonNull
    public static String formatNotificationMode(
            @NonNull Context ctx,
            @NonNull PrivacyConfig.NotificationPrivacyMode mode
    ) {
        switch (mode) {
            case SENDER_ONLY:
                return ctx.getString(R.string.privacy_notif_mode_sender_only);
            case HIDE_CONTENT:
                return ctx.getString(R.string.privacy_notif_mode_hide_content);
            case GENERIC_PRIVATE:
                return ctx.getString(R.string.privacy_notif_mode_generic);
            case SHOW_FULL:
            default:
                return ctx.getString(R.string.privacy_notif_mode_full);
        }
    }

    public static void showTimeoutPicker(
            @NonNull Context ctx,
            int currentSeconds,
            @Nullable ResolvedTheme resolved,
            @NonNull IntChoiceCallback callback
    ) {
        int[] options = PrivacyConfig.INACTIVITY_TIMEOUT_OPTIONS_SEC;
        String[] labels = new String[options.length];
        int selectedIdx = 0;
        for (int i = 0; i < options.length; i++) {
            labels[i] = formatTimeout(ctx, options[i]);
            if (options[i] == currentSeconds) selectedIdx = i;
        }
        showSingleChoiceDialog(
                ctx,
                ctx.getString(R.string.privacy_inactivity_timeout_title),
                labels,
                selectedIdx,
                resolved,
                idx -> callback.onSelected(options[idx])
        );
    }

    public static void showRetentionPicker(
            @NonNull Context ctx,
            int currentDays,
            @Nullable ResolvedTheme resolved,
            @NonNull IntChoiceCallback callback
    ) {
        int[] options = PrivacyConfig.CLEANUP_RETENTION_DAYS_OPTIONS;
        String[] labels = new String[options.length];
        int selectedIdx = 2;
        for (int i = 0; i < options.length; i++) {
            labels[i] = formatRetentionDays(ctx, options[i]);
            if (options[i] == currentDays) selectedIdx = i;
        }
        showSingleChoiceDialog(
                ctx,
                ctx.getString(R.string.privacy_cleanup_retention_title),
                labels,
                selectedIdx,
                resolved,
                idx -> callback.onSelected(options[idx])
        );
    }

    public static void showNotificationModePicker(
            @NonNull Context ctx,
            @NonNull String title,
            @NonNull PrivacyConfig.NotificationPrivacyMode current,
            @Nullable ResolvedTheme resolved,
            @NonNull ModeChoiceCallback callback
    ) {
        PrivacyConfig.NotificationPrivacyMode[] modes = PrivacyConfig.NotificationPrivacyMode.values();
        String[] labels = new String[modes.length];
        int selectedIdx = 0;
        for (int i = 0; i < modes.length; i++) {
            labels[i] = formatNotificationMode(ctx, modes[i]);
            if (modes[i] == current) selectedIdx = i;
        }
        showSingleChoiceDialog(ctx, title, labels, selectedIdx, resolved, idx -> callback.onSelected(modes[idx]));
    }

    public static void showCleanupCategoriesDialog(
            @NonNull Context ctx,
            @NonNull PrivacyConfig cfg,
            @Nullable ResolvedTheme resolved,
            @NonNull CleanupCategoriesCallback callback
    ) {
        float density = ctx.getResources().getDisplayMetrics().density;
        boolean[] checked = new boolean[]{
                cfg.cleanupTempFiles,
                cfg.cleanupThumbnails,
                cfg.cleanupCachedMedia,
                cfg.cleanupDownloads,
                cfg.cleanupSecurityCaches
        };
        String[] labels = new String[]{
                ctx.getString(R.string.privacy_cleanup_cat_temp),
                ctx.getString(R.string.privacy_cleanup_cat_thumbs),
                ctx.getString(R.string.privacy_cleanup_cat_media),
                ctx.getString(R.string.privacy_cleanup_cat_downloads),
                ctx.getString(R.string.privacy_cleanup_cat_security)
        };

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(20f * density);
        int padV = Math.round(8f * density);
        container.setPadding(padH, padV, padH, padV);

        int primaryText = resolved != null ? resolved.component(ThemeConfig.COMPONENT_DIALOG).getTextColor() : 0xFF1F2937;
        int accent = resolved != null ? resolved.getGlobal().getPrimary() : 0xFF2563EB;

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            CheckBox cb = new CheckBox(ctx);
            cb.setText(labels[i]);
            cb.setChecked(checked[i]);
            cb.setTextColor(primaryText);
            cb.setTextSize(14.5f);
            cb.setButtonTintList(ColorStateList.valueOf(accent));
            cb.setMinHeight(Math.round(48f * density));
            cb.setPadding(Math.round(8f * density), 0, 0, 0);
            cb.setOnCheckedChangeListener((btn, isChecked) -> checked[index] = isChecked);
            container.addView(cb);
        }

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(container);

        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.privacy_cleanup_categories_title)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.privacy_save, (d, which) ->
                        callback.onSaved(checked[0], checked[1], checked[2], checked[3], checked[4]))
                .create();
        dialog.show();
        NotificationDialogStyler.styleShownDialog(ctx, dialog, resolved);
        ScreenSecurityManager.applyToWindow(ctx, dialog.getWindow(), ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
    }

    public static void showCategoryPrivacyHubDialog(
            @NonNull Context ctx,
            @NonNull PrivacyConfig cfg,
            @Nullable ResolvedTheme resolved,
            @NonNull CategorySelectionHandler handler
    ) {
        String[] labels = new String[]{
                ctx.getString(R.string.privacy_notif_cat_direct) + " — " + formatNotificationMode(ctx, cfg.messagePrivacyMode),
                ctx.getString(R.string.privacy_notif_cat_group) + " — " + formatNotificationMode(ctx, cfg.groupPrivacyMode),
                ctx.getString(R.string.privacy_notif_cat_social) + " — " + formatNotificationMode(ctx, cfg.socialPrivacyMode),
                ctx.getString(R.string.privacy_notif_cat_missed_call) + " — " + formatNotificationMode(ctx, cfg.missedCallPrivacyMode)
        };

        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.privacy_notif_categories_title)
                .setItems(labels, (d, which) -> handler.onCategoryTapped(which))
                .setPositiveButton(R.string.privacy_close, null)
                .create();
        dialog.show();
        NotificationDialogStyler.styleShownDialog(ctx, dialog, resolved);
        ScreenSecurityManager.applyToWindow(ctx, dialog.getWindow(), ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
    }

    public interface CategorySelectionHandler {
        void onCategoryTapped(int index);
    }

    public static void showInfoDialog(
            @NonNull Context ctx,
            @NonNull String title,
            @NonNull String message,
            @Nullable ResolvedTheme resolved
    ) {
        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.privacy_ok, null)
                .create();
        dialog.show();
        NotificationDialogStyler.styleShownDialog(ctx, dialog, resolved);
        applyDialogMessageColor(dialog, resolved);
        ScreenSecurityManager.applyToWindow(ctx, dialog.getWindow(), ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
    }

    public static void showConfirmDialog(
            @NonNull Context ctx,
            @NonNull String title,
            @NonNull String message,
            @NonNull String positiveLabel,
            boolean destructive,
            @Nullable ResolvedTheme resolved,
            @NonNull Runnable onConfirmed
    ) {
        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(positiveLabel, (d, w) -> onConfirmed.run())
                .create();
        dialog.show();
        NotificationDialogStyler.styleShownDialog(ctx, dialog, resolved);
        applyDialogMessageColor(dialog, resolved);
        if (destructive && resolved != null) {
            android.widget.Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            if (pos != null) {
                pos.setTextColor(resolved.getGlobal().getError());
            }
        }
        ScreenSecurityManager.applyToWindow(ctx, dialog.getWindow(), ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
    }

    private static void showSingleChoiceDialog(
            @NonNull Context ctx,
            @NonNull String title,
            @NonNull String[] labels,
            int initialIndex,
            @Nullable ResolvedTheme resolved,
            @NonNull IntChoiceCallback callback
    ) {
        float density = ctx.getResources().getDisplayMetrics().density;
        final int[] picked = new int[]{Math.max(0, Math.min(initialIndex, labels.length - 1))};

        int primaryColor = resolved != null ? resolved.getGlobal().getPrimary() : 0xFF2563EB;
        ResolvedComponentTheme dlgTheme = resolved != null ? resolved.component(ThemeConfig.COMPONENT_DIALOG) : null;
        int textColor = dlgTheme != null ? dlgTheme.getTextColor() : 0xFF1F2937;

        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(16f * density);
        int padV = Math.round(8f * density);
        list.setPadding(padH, padV, padH, padV);

        LinearLayout[] rowViews = new LinearLayout[labels.length];
        ImageView[] checkViews = new ImageView[labels.length];

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(48f * density));
            int rowPadH = Math.round(14f * density);
            int rowPadV = Math.round(10f * density);
            row.setPadding(rowPadH, rowPadV, rowPadH, rowPadV);

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rlp.bottomMargin = Math.round(4f * density);
            row.setLayoutParams(rlp);

            TextView tv = new TextView(ctx);
            tv.setText(labels[i]);
            tv.setTextSize(14.5f);
            tv.setTextColor(textColor);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tv.setLayoutParams(tlp);

            ImageView check = new ImageView(ctx);
            int iconSize = Math.round(20f * density);
            check.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
            check.setImageResource(R.drawable.ic_check_24);
            check.setImageTintList(ColorStateList.valueOf(primaryColor));
            check.setContentDescription(null);

            row.addView(tv);
            row.addView(check);

            boolean selected = index == picked[0];
            row.setBackground(NotificationDialogStyler.buildChoiceRowBackground(selected, primaryColor, density));
            check.setVisibility(selected ? android.view.View.VISIBLE : android.view.View.INVISIBLE);

            rowViews[i] = row;
            checkViews[i] = check;

            row.setOnClickListener(v -> {
                picked[0] = index;
                for (int j = 0; j < labels.length; j++) {
                    boolean sel = j == index;
                    rowViews[j].setBackground(NotificationDialogStyler.buildChoiceRowBackground(sel, primaryColor, density));
                    checkViews[j].setVisibility(sel ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
                }
            });
            list.addView(row);
        }

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(list);

        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(title)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.privacy_save, (d, w) -> callback.onSelected(picked[0]))
                .create();
        dialog.show();
        NotificationDialogStyler.styleShownDialog(ctx, dialog, resolved);
        ScreenSecurityManager.applyToWindow(ctx, dialog.getWindow(), ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
    }

    private static void applyDialogMessageColor(@NonNull AlertDialog dialog, @Nullable ResolvedTheme resolved) {
        if (resolved == null) return;
        ResolvedGlobalTheme g = resolved.getGlobal();
        TextView msgView = dialog.findViewById(android.R.id.message);
        if (msgView != null) {
            msgView.setTextColor(g.getSecondaryText());
        }
    }
}
