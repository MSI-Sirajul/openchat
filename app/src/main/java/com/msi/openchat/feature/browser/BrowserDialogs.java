package com.msi.openchat.feature.browser;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;

import com.example.R;
import com.example.databinding.DialogBrowserMenuBinding;
import com.example.databinding.DialogBrowserTabsBinding;
import com.example.databinding.ItemBrowserTabBinding;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.web.ChromiumEngineHelper;
import com.msi.openchat.core.web.WebSecurityManager;

/**
 * Themed bottom sheets & dialogs for Browser Tab Switcher, Overflow Menu, and Site Security info.
 */
public final class BrowserDialogs {

    public interface MenuActionCallbacks {
        void onToggleBookmark();
        void onCopyLink();
        void onShareLink();
        void onOpenExternal();
        void onOpenInCustomTab();
        void onNewTab(boolean incognito);
        void onToggleDesktopMode();
        void onFindInPage();
        void onTranslatePage();
        void onOpenLibrary(int tabIndex);
        void onClearSiteData();
    }

    public interface TabCallbacks {
        void onSelectTab(@NonNull BrowserTab tab);
        void onCloseTab(@NonNull BrowserTab tab);
        void onNewTab(boolean incognito);
        void onCloseAllTabs();
    }

    private BrowserDialogs() {}

    public static void showTabsSheet(
            @NonNull Activity activity,
            @NonNull BrowserTabManager tabManager,
            @NonNull ResolvedTheme resolved,
            @NonNull TabCallbacks callbacks
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        BottomSheetDialog sheet = new BottomSheetDialog(activity);
        DialogBrowserTabsBinding b = DialogBrowserTabsBinding.inflate(LayoutInflater.from(activity));
        ResolvedGlobalTheme g = resolved.getGlobal();

        b.dialogBrowserTabsRoot.setBackgroundColor(GlassEffectStyler.computeGlassPanelColor(g.getSurface(), resolved, true));
        b.textTabsSheetTitle.setTextColor(g.getPrimaryText());
        b.btnTabsNew.setBackgroundTintList(ColorStateList.valueOf(g.getPrimary()));
        b.btnTabsNew.setTextColor(g.getOnPrimary());
        b.btnTabsNew.setIconTint(ColorStateList.valueOf(g.getOnPrimary()));
        b.btnTabsNewIncognito.setTextColor(g.getPrimary());
        b.btnTabsNewIncognito.setIconTint(ColorStateList.valueOf(g.getPrimary()));
        b.btnTabsCloseAll.setTextColor(g.getError());
        b.btnTabsCloseAll.setStrokeColor(ColorStateList.valueOf(g.getDivider()));

        BrowserTab active = tabManager.getActiveTab();
        LayoutInflater inflater = LayoutInflater.from(activity);
        b.containerTabsList.removeAllViews();
        for (BrowserTab tab : tabManager.getTabs()) {
            ItemBrowserTabBinding row = ItemBrowserTabBinding.inflate(inflater, b.containerTabsList, false);
            boolean isActive = active != null && active.id.equals(tab.id);
            BrowserThemeApplier.styleCard(row.cardBrowserTabItem, resolved, isActive);
            row.imgTabIcon.setImageResource(tab.isIncognito ? R.drawable.ic_visibility_off_24 : R.drawable.ic_public_globe_24);
            row.imgTabIcon.setImageTintList(ColorStateList.valueOf(isActive ? g.getPrimary() : g.getSecondaryText()));
            row.textTabTitle.setText(tab.title);
            row.textTabTitle.setTextColor(g.getPrimaryText());
            row.textTabUrl.setText(WebSecurityManager.extractHost(tab.url).isEmpty() ? tab.url : WebSecurityManager.extractHost(tab.url));
            row.textTabUrl.setTextColor(g.getSecondaryText());
            row.btnTabClose.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
            row.cardBrowserTabItem.setOnClickListener(v -> {
                sheet.dismiss();
                callbacks.onSelectTab(tab);
            });
            row.btnTabClose.setOnClickListener(v -> {
                sheet.dismiss();
                callbacks.onCloseTab(tab);
            });
            b.containerTabsList.addView(row.getRoot());
        }

        b.btnTabsNew.setOnClickListener(v -> {
            sheet.dismiss();
            callbacks.onNewTab(false);
        });
        b.btnTabsNewIncognito.setOnClickListener(v -> {
            sheet.dismiss();
            callbacks.onNewTab(true);
        });
        b.btnTabsCloseAll.setOnClickListener(v -> {
            sheet.dismiss();
            callbacks.onCloseAllTabs();
        });

        sheet.setContentView(b.getRoot());
        sheet.show();
    }

    public static void showMenuSheet(
            @NonNull Activity activity,
            @NonNull BrowserTab tab,
            boolean isBookmarked,
            @NonNull ResolvedTheme resolved,
            @NonNull MenuActionCallbacks callbacks
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        BottomSheetDialog sheet = new BottomSheetDialog(activity);
        DialogBrowserMenuBinding b = DialogBrowserMenuBinding.inflate(LayoutInflater.from(activity));
        ResolvedGlobalTheme g = resolved.getGlobal();

        b.dialogBrowserMenuRoot.setBackgroundColor(GlassEffectStyler.computeGlassPanelColor(g.getSurface(), resolved, true));
        ColorStateList iconTint = ColorStateList.valueOf(g.getPrimaryText());

        b.btnMenuQuickBookmark.setImageResource(isBookmarked ? R.drawable.ic_star_filled_24 : R.drawable.ic_star_24);
        b.btnMenuQuickBookmark.setImageTintList(ColorStateList.valueOf(isBookmarked ? g.getPrimary() : g.getPrimaryText()));
        b.btnMenuQuickCopy.setImageTintList(iconTint);
        b.btnMenuQuickShare.setImageTintList(iconTint);
        b.btnMenuQuickExternal.setImageTintList(iconTint);

        b.btnMenuQuickBookmark.setOnClickListener(v -> { sheet.dismiss(); callbacks.onToggleBookmark(); });
        b.btnMenuQuickCopy.setOnClickListener(v -> { sheet.dismiss(); callbacks.onCopyLink(); });
        b.btnMenuQuickShare.setOnClickListener(v -> { sheet.dismiss(); callbacks.onShareLink(); });
        b.btnMenuQuickExternal.setOnClickListener(v -> { sheet.dismiss(); callbacks.onOpenExternal(); });

        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_add_24, "New tab", () -> {
            sheet.dismiss(); callbacks.onNewTab(false);
        });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_visibility_off_24, "New private tab", () -> {
            sheet.dismiss(); callbacks.onNewTab(true);
        });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_desktop_mode_24,
                activity.getString(tab.isDesktopMode ? R.string.browser_mobile_site : R.string.browser_desktop_site), () -> {
                    sheet.dismiss(); callbacks.onToggleDesktopMode();
                });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_search_24,
                activity.getString(R.string.browser_find_in_page), () -> {
                    sheet.dismiss(); callbacks.onFindInPage();
                });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_translate_24,
                activity.getString(R.string.browser_translate_page), () -> {
                    sheet.dismiss(); callbacks.onTranslatePage();
                });
        if (ChromiumEngineHelper.isCustomTabsAvailable(activity)) {
            addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_open_in_new_18,
                    activity.getString(R.string.browser_open_custom_tab), () -> {
                        sheet.dismiss(); callbacks.onOpenInCustomTab();
                    });
        }
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_star_24,
                activity.getString(R.string.browser_tab_bookmarks), () -> {
                    sheet.dismiss(); callbacks.onOpenLibrary(BrowserLibraryActivity.TAB_BOOKMARKS);
                });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_history_24,
                activity.getString(R.string.browser_tab_history), () -> {
                    sheet.dismiss(); callbacks.onOpenLibrary(BrowserLibraryActivity.TAB_HISTORY);
                });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_download_24,
                activity.getString(R.string.browser_tab_downloads), () -> {
                    sheet.dismiss(); callbacks.onOpenLibrary(BrowserLibraryActivity.TAB_DOWNLOADS);
                });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_cleaning_24,
                activity.getString(R.string.browser_clear_site_data), () -> {
                    sheet.dismiss(); callbacks.onClearSiteData();
                });
        addMenuRow(activity, b.containerBrowserMenuItems, resolved, R.drawable.ic_settings_24,
                activity.getString(R.string.browser_tab_settings), () -> {
                    sheet.dismiss(); callbacks.onOpenLibrary(BrowserLibraryActivity.TAB_SETTINGS);
                });

        sheet.setContentView(b.getRoot());
        sheet.show();
    }

    public static void showSecurityDialog(
            @NonNull Activity activity,
            @NonNull BrowserTab tab,
            @NonNull Runnable onClearSiteData
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        boolean isHttps = WebSecurityManager.isSecureUrl(tab.url);
        String host = WebSecurityManager.extractHost(tab.url);
        String msg = (isHttps
                ? "This page is loaded over an encrypted HTTPS connection."
                : "This page is not using a verified HTTPS connection.")
                + (host.isEmpty() ? "" : "\n\nSite: " + host)
                + "\n\n" + activity.getString(R.string.browser_engine_note);

        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle(isHttps ? "Secure Connection" : "Connection Info")
                .setMessage(msg)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.browser_clear_site_data, (d, w) -> onClearSiteData.run())
                .show();
        GlassEffectStyler.styleDialog(activity, dlg);
    }

    private static void addMenuRow(
            @NonNull Activity activity,
            @NonNull LinearLayout container,
            @NonNull ResolvedTheme resolved,
            @DrawableRes int iconRes,
            @NonNull String label,
            @NonNull Runnable onClick
    ) {
        float density = activity.getResources().getDisplayMetrics().density;
        ResolvedGlobalTheme g = resolved.getGlobal();

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight((int) (48 * density));
        row.setPadding((int) (12 * density), (int) (8 * density), (int) (12 * density), (int) (8 * density));
        row.setClickable(true);
        row.setFocusable(true);
        android.util.TypedValue outValue = new android.util.TypedValue();
        activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
        row.setBackgroundResource(outValue.resourceId);
        row.setOnClickListener(v -> onClick.run());

        ImageView icon = new ImageView(activity);
        int iconSz = (int) (21 * density);
        icon.setLayoutParams(new LinearLayout.LayoutParams(iconSz, iconSz));
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        TextView text = new TextView(activity);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart((int) (14 * density));
        text.setLayoutParams(tp);
        text.setText(label);
        text.setTextColor(g.getPrimaryText());
        text.setTextSize(14.5f);

        row.addView(icon);
        row.addView(text);
        container.addView(row);
    }
}
