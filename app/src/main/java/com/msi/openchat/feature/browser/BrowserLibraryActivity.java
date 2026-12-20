package com.msi.openchat.feature.browser;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivityBrowserLibraryBinding;
import com.example.databinding.ItemBrowserLibraryEntryBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.divider.MaterialDivider;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.msi.openchat.core.motion.AppMotion;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemeRuntime;
import com.msi.openchat.core.theme.ThemedActivity;
import com.msi.openchat.core.web.BrowserSettingsManager;
import com.msi.openchat.core.web.ChromiumEngineHelper;
import com.msi.openchat.core.web.WebEngineManager;
import com.msi.openchat.core.web.WebLibraryManager;
import com.msi.openchat.core.web.WebSecurityManager;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

/**
 * Modular Web Library & Browser Settings screen supporting Bookmarks, History,
 * Downloads, Site Permissions, Search Providers, Chromium Engine options, Privacy & Cache Controls.
 * Rendered as a classic flat settings list matching OpenChat's other settings screens.
 */
public class BrowserLibraryActivity extends ThemedActivity {

    public static final String EXTRA_INITIAL_TAB = "extra_library_tab";
    public static final int TAB_BOOKMARKS = 0;
    public static final int TAB_HISTORY = 1;
    public static final int TAB_DOWNLOADS = 2;
    public static final int TAB_PERMISSIONS = 3;
    public static final int TAB_SETTINGS = 4;

    private ActivityBrowserLibraryBinding binding;
    private WebEngineManager webEngine;
    private WebLibraryManager library;
    private BrowserSettingsManager settings;
    private int currentTab = TAB_BOOKMARKS;

    @NonNull
    @Override
    public Set<ThemeDomain> getThemeDomains() {
        return Collections.singleton(ThemeDomain.GLOBAL);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityBrowserLibraryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        webEngine = WebEngineManager.getInstance(this);
        library = webEngine.getLibraryManager();
        settings = webEngine.getSettingsManager();

        currentTab = getIntent().getIntExtra(EXTRA_INITIAL_TAB, TAB_BOOKMARKS);
        setupInsets();
        setupControls();
        onThemeChanged(ThemeRuntime.Companion.current(this), getThemeDomains());
        selectTab(currentTab);
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolvedTheme, @NonNull Set<? extends ThemeDomain> changedDomains) {
        if (binding == null) return;
        BrowserThemeApplier.applyLibrary(this, binding, resolvedTheme);
        renderCurrentTab(false);
    }

    private void setupInsets() {
        final int padBottom = binding.containerLibraryBody.getPaddingBottom();
        final int padLeft = binding.containerLibraryBody.getPaddingLeft();
        final int padTop = binding.containerLibraryBody.getPaddingTop();
        final int padRight = binding.containerLibraryBody.getPaddingRight();

        ViewCompat.setOnApplyWindowInsetsListener(binding.browserLibraryRoot, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            binding.layoutLibraryHeader.setPadding(0, bars.top, 0, 0);
            binding.containerLibraryBody.setPadding(padLeft, padTop, padRight, padBottom + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.browserLibraryRoot);
    }

    private void setupControls() {
        binding.toolbarBrowserLibrary.setNavigationOnClickListener(v -> finish());
        binding.btnLibraryOpenBrowser.setOnClickListener(v -> webEngine.openBrowserHome(this));
        binding.btnLibraryClear.setOnClickListener(v -> confirmClearCurrentTab());

        binding.chipGroupLibraryTabs.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            int nextTab = currentTab;
            if (id == R.id.chip_lib_bookmarks) nextTab = TAB_BOOKMARKS;
            else if (id == R.id.chip_lib_history) nextTab = TAB_HISTORY;
            else if (id == R.id.chip_lib_downloads) nextTab = TAB_DOWNLOADS;
            else if (id == R.id.chip_lib_permissions) nextTab = TAB_PERMISSIONS;
            else if (id == R.id.chip_lib_settings) nextTab = TAB_SETTINGS;
            if (nextTab != currentTab) {
                currentTab = nextTab;
                renderCurrentTab(true);
            }
        });
    }

    public void selectTab(int tab) {
        currentTab = tab;
        int chipId;
        switch (tab) {
            case TAB_HISTORY: chipId = R.id.chip_lib_history; break;
            case TAB_DOWNLOADS: chipId = R.id.chip_lib_downloads; break;
            case TAB_PERMISSIONS: chipId = R.id.chip_lib_permissions; break;
            case TAB_SETTINGS: chipId = R.id.chip_lib_settings; break;
            default: chipId = R.id.chip_lib_bookmarks; break;
        }
        binding.chipGroupLibraryTabs.check(chipId);
        renderCurrentTab(true);
    }

    private void confirmClearCurrentTab() {
        if (currentTab == TAB_SETTINGS) return;
        String label = currentTab == TAB_BOOKMARKS ? "bookmarks"
                : currentTab == TAB_HISTORY ? "browsing history"
                : currentTab == TAB_DOWNLOADS ? "download list"
                : "saved site permissions";
        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle("Clear " + label + "?")
                .setPositiveButton("Clear", (d, w) -> {
                    switch (currentTab) {
                        case TAB_BOOKMARKS: library.clearBookmarks(); break;
                        case TAB_HISTORY: library.clearHistory(); break;
                        case TAB_DOWNLOADS: library.clearDownloads(); break;
                        case TAB_PERMISSIONS: library.clearAllSitePermissions(); break;
                        default: break;
                    }
                    renderCurrentTab(false);
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(this, dlg);
    }

    private void renderCurrentTab(boolean animate) {
        if (binding == null) return;
        ResolvedTheme resolved = ThemeRuntime.Companion.current(this);
        binding.btnLibraryClear.setVisibility(currentTab == TAB_SETTINGS ? View.GONE : View.VISIBLE);
        binding.containerLibraryBody.removeAllViews();
        binding.scrollLibraryContent.scrollTo(0, 0);

        switch (currentTab) {
            case TAB_HISTORY: renderHistory(resolved); break;
            case TAB_DOWNLOADS: renderDownloads(resolved); break;
            case TAB_PERMISSIONS: renderPermissions(resolved); break;
            case TAB_SETTINGS: renderSettings(resolved); break;
            default: renderBookmarks(resolved); break;
        }

        if (animate && !AppMotion.INSTANCE.isSystemReducedMotion(this)) {
            animateContainerEntrance();
        }
    }

    private void animateContainerEntrance() {
        binding.containerLibraryBody.setAlpha(0f);
        binding.containerLibraryBody.setTranslationY(10f * getResources().getDisplayMetrics().density);
        binding.containerLibraryBody.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .start();
    }

    private void renderBookmarks(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.BookmarkEntry> list = library.getBookmarks();
        if (list.isEmpty()) {
            addEmptyState(resolved, "No bookmarks yet.\nTap the star icon while browsing to save pages here.");
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < list.size(); i++) {
            WebLibraryManager.BookmarkEntry entry = list.get(i);
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            styleEntryRow(row, resolved, R.drawable.ic_star_filled_24, entry.title, entry.url);
            row.cardLibraryEntry.setOnClickListener(v -> webEngine.openUrl(this, entry.url, entry.title, true));
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeBookmark(entry.url);
                renderCurrentTab(false);
            });
            binding.containerLibraryBody.addView(row.getRoot());
            if (i < list.size() - 1) addInsetDivider(resolved, 56f);
        }
    }

    private void renderHistory(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.HistoryEntry> list = library.getHistory();
        if (list.isEmpty()) {
            addEmptyState(resolved, "Your browsing history is empty.\nPages visited in private tabs are never saved.");
            return;
        }
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < list.size(); i++) {
            WebLibraryManager.HistoryEntry entry = list.get(i);
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            String sub = entry.domain + " • " + df.format(new Date(entry.visitedAtMs));
            styleEntryRow(row, resolved, R.drawable.ic_history_24, entry.title, sub);
            row.cardLibraryEntry.setOnClickListener(v -> webEngine.openUrl(this, entry.url, entry.title, true));
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeHistoryItem(entry.url);
                renderCurrentTab(false);
            });
            binding.containerLibraryBody.addView(row.getRoot());
            if (i < list.size() - 1) addInsetDivider(resolved, 56f);
        }
    }

    private void renderDownloads(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.DownloadEntry> list = library.getDownloads();
        if (list.isEmpty()) {
            addEmptyState(resolved, "No downloads recorded yet.\nDownloads are saved inside app-scoped storage safely.");
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < list.size(); i++) {
            WebLibraryManager.DownloadEntry entry = list.get(i);
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            String sub = entry.status + " • " + WebSecurityManager.extractHost(entry.url);
            styleEntryRow(row, resolved, R.drawable.ic_download_24, entry.filename, sub);
            row.cardLibraryEntry.setOnClickListener(v -> WebSecurityManager.openExternalSafe(this, entry.url));
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeDownload(entry.id, entry.filename);
                renderCurrentTab(false);
            });
            binding.containerLibraryBody.addView(row.getRoot());
            if (i < list.size() - 1) addInsetDivider(resolved, 56f);
        }
    }

    private void renderPermissions(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.SitePermissionEntry> list = library.getAllSitePermissions();
        if (list.isEmpty()) {
            addEmptyState(resolved, "No website permissions granted.\nSites must ask before using camera, mic, location, or pop-ups.");
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < list.size(); i++) {
            WebLibraryManager.SitePermissionEntry entry = list.get(i);
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            StringBuilder sb = new StringBuilder();
            if (entry.allowCamera) sb.append("Camera ");
            if (entry.allowMicrophone) sb.append("Mic ");
            if (entry.allowPopups) sb.append("Pop-ups ");
            if (entry.allowLocation) sb.append("Location ");
            String sub = sb.length() == 0 ? "Blocked" : "Allowed: " + sb.toString().trim();
            styleEntryRow(row, resolved, R.drawable.ic_security_24, entry.origin, sub);
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeSitePermissions(entry.origin);
                renderCurrentTab(false);
            });
            binding.containerLibraryBody.addView(row.getRoot());
            if (i < list.size() - 1) addInsetDivider(resolved, 56f);
        }
    }

    private void renderSettings(@NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        float d = getResources().getDisplayMetrics().density;
        ChromiumEngineHelper.EngineInfo engineInfo = ChromiumEngineHelper.inspectEngine(this);

        // Search & Engine
        addSectionHeader(resolved, "Search & Browser Engine");
        addActionRow(
                resolved,
                R.drawable.ic_search_24,
                "Default search engine",
                settings.getSearchEngine().displayName,
                this::showSearchEnginePicker
        );
        addInsetDivider(resolved, 56f);
        addActionRow(
                resolved,
                R.drawable.ic_public_globe_24,
                "Browser engine",
                engineInfo.toDisplaySummary(),
                () -> {
                    if (engineInfo.customTabsAvailable) {
                        ChromiumEngineHelper.openInCustomTab(
                                this,
                                settings.getHomepageUrl(),
                                g.getSurface(),
                                g.getBackground(),
                                resolved.isDark()
                        );
                    } else {
                        webEngine.openBrowserHome(this);
                    }
                }
        );
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_public_globe_24,
                "Open chat links inside OpenChat", "Use the integrated browser automatically",
                settings.isOpenLinksInAppBrowser(), settings::setOpenLinksInAppBrowser);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_open_in_new_18,
                "Use Chrome Custom Tabs", "Open chat links with your device's Chromium engine",
                settings.isCustomTabsPreferred(), settings::setCustomTabsPreferred);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_sync_24,
                "GPU hardware acceleration", "Smoother scrolling, animations & WebGL rendering",
                settings.isHardwareAccelerationEnabled(), settings::setHardwareAccelerationEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_desktop_mode_24,
                "Desktop site by default", "Request desktop layouts for new tabs",
                settings.isDesktopModeDefault(), settings::setDesktopModeDefault);

        addSectionDivider(resolved);

        // Previews
        addSectionHeader(resolved, "Chat Link & Media Previews");
        addSwitchRow(resolved, R.drawable.ic_link_24,
                "Rich link previews", "Auto-detect links with or without https:// and show titles & favicons",
                settings.isLinkPreviewsEnabled(), settings::setLinkPreviewsEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_image_24,
                "Inline media previews", "Show video, audio & image cards in conversations",
                settings.isMediaPreviewsEnabled(), settings::setMediaPreviewsEnabled);

        addSectionDivider(resolved);

        // Security & Privacy
        addSectionHeader(resolved, "Security & Privacy");
        addSwitchRow(resolved, R.drawable.ic_settings_24,
                "JavaScript", "Required for modern websites and web apps",
                settings.isJavaScriptEnabled(), settings::setJavaScriptEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_verified_shield_24,
                "Safe Browsing", "Warn about dangerous or deceptive sites",
                settings.isSafeBrowsingEnabled(), settings::setSafeBrowsingEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_security_24,
                "Block pop-ups", "Stop sites from opening unwanted windows",
                settings.isBlockPopupsEnabled(), settings::setBlockPopupsEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_lock_24,
                "Allow cookies", "Keep you signed in across browser visits",
                settings.isCookiesEnabled(), settings::setCookiesEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_visibility_off_24,
                "Allow third-party cookies", "Disabled by default for stronger privacy",
                settings.isThirdPartyCookiesEnabled(), settings::setThirdPartyCookiesEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_download_24,
                "Confirm downloads", "Ask before downloading files from websites",
                settings.isConfirmDownloadsEnabled(), settings::setConfirmDownloadsEnabled);
        addInsetDivider(resolved, 56f);
        addSwitchRow(resolved, R.drawable.ic_cleaning_24,
                "Clear cache on exit", "Automatically wipe cached files when closing browser",
                settings.isClearCacheOnExitEnabled(), settings::setClearCacheOnExitEnabled);

        addSectionDivider(resolved);

        // Storage Action (classic destructive list row)
        addActionRow(
                resolved,
                R.drawable.ic_delete_24,
                "Clear cache, cookies & history",
                "Wipes stored browsing data immediately",
                () -> {
                    webEngine.clearAllBrowsingData(this, false);
                    Toast.makeText(this, "Browser data cleared", Toast.LENGTH_SHORT).show();
                },
                g.getError()
        );

        TextView note = new TextView(this);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        np.setMargins((int) (16 * d), (int) (18 * d), (int) (16 * d), (int) (12 * d));
        note.setLayoutParams(np);
        note.setText(R.string.browser_engine_note);
        note.setTextColor(g.getSecondaryText());
        note.setTextSize(12f);
        note.setGravity(Gravity.CENTER);
        binding.containerLibraryBody.addView(note);
    }

    private void showSearchEnginePicker() {
        List<BrowserSettingsManager.SearchEngine> engines = BrowserSettingsManager.SearchEngine.all();
        String[] labels = new String[engines.size()];
        int checked = 0;
        BrowserSettingsManager.SearchEngine current = settings.getSearchEngine();
        for (int i = 0; i < engines.size(); i++) {
            labels[i] = engines.get(i).displayName;
            if (engines.get(i) == current) checked = i;
        }
        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle("Default search engine")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    settings.setSearchEngine(engines.get(which));
                    d.dismiss();
                    renderCurrentTab(false);
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(this, dlg);
    }

    private void styleEntryRow(
            @NonNull ItemBrowserLibraryEntryBinding row,
            @NonNull ResolvedTheme resolved,
            @DrawableRes int iconRes,
            @NonNull String title,
            @NonNull String subtitle
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        row.imgLibraryEntryIcon.setImageResource(iconRes);
        row.imgLibraryEntryIcon.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
        row.textLibraryEntryTitle.setText(title);
        row.textLibraryEntryTitle.setTextColor(g.getPrimaryText());
        row.textLibraryEntrySubtitle.setText(subtitle);
        row.textLibraryEntrySubtitle.setTextColor(g.getSecondaryText());
        row.btnLibraryEntryAction.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
    }

    private void addEmptyState(@NonNull ResolvedTheme resolved, @NonNull String message) {
        TextView tv = new TextView(this);
        float d = getResources().getDisplayMetrics().density;
        tv.setPadding((int) (24 * d), (int) (56 * d), (int) (24 * d), (int) (24 * d));
        tv.setGravity(Gravity.CENTER);
        tv.setText(message);
        tv.setTextColor(resolved.getGlobal().getSecondaryText());
        tv.setTextSize(14f);
        binding.containerLibraryBody.addView(tv);
    }

    private void addSectionHeader(@NonNull ResolvedTheme resolved, @NonNull String title) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tv.setLayoutParams(lp);
        tv.setPadding((int) (16 * d), (int) (14 * d), (int) (16 * d), (int) (6 * d));
        tv.setText(title);
        tv.setTextSize(12.5f);
        tv.setTypeface(tv.getTypeface(), Typeface.BOLD);
        tv.setTextColor(resolved.getGlobal().getPrimary());
        binding.containerLibraryBody.addView(tv);
    }

    private void addInsetDivider(@NonNull ResolvedTheme resolved, float insetStartDp) {
        float d = getResources().getDisplayMetrics().density;
        MaterialDivider divider = new MaterialDivider(this);
        divider.setDividerColor(ColorUtils.setAlphaComponent(resolved.getGlobal().getDivider(), resolved.isDark() ? 115 : 135));
        divider.setDividerInsetStart((int) (insetStartDp * d));
        divider.setDividerThickness(Math.max(1, (int) (0.75f * d)));
        binding.containerLibraryBody.addView(divider);
    }

    private void addSectionDivider(@NonNull ResolvedTheme resolved) {
        float d = getResources().getDisplayMetrics().density;
        MaterialDivider divider = new MaterialDivider(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = (int) (6 * d);
        divider.setLayoutParams(lp);
        divider.setDividerColor(ColorUtils.setAlphaComponent(resolved.getGlobal().getDivider(), resolved.isDark() ? 115 : 135));
        divider.setDividerThickness(Math.max(1, (int) (0.75f * d)));
        binding.containerLibraryBody.addView(divider);
    }

    private void applyRippleBackground(@NonNull View view) {
        TypedValue outValue = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
        view.setBackgroundResource(outValue.resourceId);
    }

    private interface BooleanConsumer {
        void accept(boolean value);
    }

    private void addSwitchRow(
            @NonNull ResolvedTheme resolved,
            @DrawableRes int iconRes,
            @NonNull String title,
            @NonNull String subtitle,
            boolean initial,
            @NonNull BooleanConsumer listener
    ) {
        float d = getResources().getDisplayMetrics().density;
        ResolvedGlobalTheme g = resolved.getGlobal();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        row.setMinimumHeight((int) (58 * d));
        row.setPadding((int) (16 * d), (int) (10 * d), (int) (16 * d), (int) (10 * d));
        row.setClickable(true);
        row.setFocusable(true);
        applyRippleBackground(row);

        ImageView icon = new ImageView(this);
        int iconSz = (int) (22 * d);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(iconSz, iconSz);
        ip.setMarginEnd((int) (16 * d));
        icon.setLayoutParams(ip);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginEnd((int) (12 * d));
        texts.setLayoutParams(tp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(g.getPrimaryText());
        t.setTextSize(15f);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(g.getSecondaryText());
        sub.setTextSize(12.5f);
        sub.setPadding(0, (int) (2 * d), 0, 0);

        texts.addView(t);
        texts.addView(sub);

        MaterialSwitch sw = new MaterialSwitch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> listener.accept(isChecked));

        row.addView(icon);
        row.addView(texts);
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        binding.containerLibraryBody.addView(row);
    }

    private void addActionRow(
            @NonNull ResolvedTheme resolved,
            @DrawableRes int iconRes,
            @NonNull String title,
            @NonNull String subtitle,
            @NonNull Runnable onClick
    ) {
        addActionRow(resolved, iconRes, title, subtitle, onClick, resolved.getGlobal().getPrimaryText());
    }

    private void addActionRow(
            @NonNull ResolvedTheme resolved,
            @DrawableRes int iconRes,
            @NonNull String title,
            @NonNull String subtitle,
            @NonNull Runnable onClick,
            int titleColor
    ) {
        float d = getResources().getDisplayMetrics().density;
        ResolvedGlobalTheme g = resolved.getGlobal();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        row.setMinimumHeight((int) (58 * d));
        row.setPadding((int) (16 * d), (int) (10 * d), (int) (16 * d), (int) (10 * d));
        row.setClickable(true);
        row.setFocusable(true);
        applyRippleBackground(row);
        row.setOnClickListener(v -> onClick.run());

        ImageView icon = new ImageView(this);
        int iconSz = (int) (22 * d);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(iconSz, iconSz);
        ip.setMarginEnd((int) (16 * d));
        icon.setLayoutParams(ip);
        icon.setImageResource(iconRes);
        int iconTint = titleColor == g.getError() ? g.getError() : g.getSecondaryText();
        icon.setImageTintList(ColorStateList.valueOf(iconTint));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(titleColor);
        t.setTextSize(15f);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(titleColor == g.getError() ? g.getSecondaryText() : g.getSecondaryText());
        sub.setTextSize(12.5f);
        sub.setPadding(0, (int) (2 * d), 0, 0);

        texts.addView(t);
        texts.addView(sub);

        row.addView(icon);
        row.addView(texts);
        binding.containerLibraryBody.addView(row);
    }
}
