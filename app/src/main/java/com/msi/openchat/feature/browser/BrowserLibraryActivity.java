package com.msi.openchat.feature.browser;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivityBrowserLibraryBinding;
import com.example.databinding.ItemBrowserLibraryEntryBinding;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemeRuntime;
import com.msi.openchat.core.theme.ThemedActivity;
import com.msi.openchat.core.web.BrowserSettingsManager;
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
 * Downloads, Site Permissions, Search Providers, Privacy & Cache Controls.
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
        renderCurrentTab();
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
            if (id == R.id.chip_lib_bookmarks) currentTab = TAB_BOOKMARKS;
            else if (id == R.id.chip_lib_history) currentTab = TAB_HISTORY;
            else if (id == R.id.chip_lib_downloads) currentTab = TAB_DOWNLOADS;
            else if (id == R.id.chip_lib_permissions) currentTab = TAB_PERMISSIONS;
            else if (id == R.id.chip_lib_settings) currentTab = TAB_SETTINGS;
            renderCurrentTab();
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
        renderCurrentTab();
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
                    renderCurrentTab();
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(this, dlg);
    }

    private void renderCurrentTab() {
        if (binding == null) return;
        ResolvedTheme resolved = ThemeRuntime.Companion.current(this);
        binding.btnLibraryClear.setVisibility(currentTab == TAB_SETTINGS ? View.GONE : View.VISIBLE);
        binding.containerLibraryBody.removeAllViews();

        switch (currentTab) {
            case TAB_HISTORY: renderHistory(resolved); break;
            case TAB_DOWNLOADS: renderDownloads(resolved); break;
            case TAB_PERMISSIONS: renderPermissions(resolved); break;
            case TAB_SETTINGS: renderSettings(resolved); break;
            default: renderBookmarks(resolved); break;
        }
    }

    private void renderBookmarks(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.BookmarkEntry> list = library.getBookmarks();
        if (list.isEmpty()) {
            addEmptyState(resolved, "No bookmarks yet.\nTap the star icon while browsing to save pages here.");
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (WebLibraryManager.BookmarkEntry entry : list) {
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            styleEntryRow(row, resolved, R.drawable.ic_star_filled_24, entry.title, entry.url);
            row.cardLibraryEntry.setOnClickListener(v -> webEngine.openUrl(this, entry.url, entry.title, true));
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeBookmark(entry.url);
                renderCurrentTab();
            });
            binding.containerLibraryBody.addView(row.getRoot());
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
        for (WebLibraryManager.HistoryEntry entry : list) {
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            String sub = entry.domain + " • " + df.format(new Date(entry.visitedAtMs));
            styleEntryRow(row, resolved, R.drawable.ic_history_24, entry.title, sub);
            row.cardLibraryEntry.setOnClickListener(v -> webEngine.openUrl(this, entry.url, entry.title, true));
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeHistoryItem(entry.url);
                renderCurrentTab();
            });
            binding.containerLibraryBody.addView(row.getRoot());
        }
    }

    private void renderDownloads(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.DownloadEntry> list = library.getDownloads();
        if (list.isEmpty()) {
            addEmptyState(resolved, "No downloads recorded yet.\nDownloads are saved inside app-scoped storage safely.");
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (WebLibraryManager.DownloadEntry entry : list) {
            ItemBrowserLibraryEntryBinding row = ItemBrowserLibraryEntryBinding.inflate(inflater, binding.containerLibraryBody, false);
            String sub = entry.status + " • " + WebSecurityManager.extractHost(entry.url);
            styleEntryRow(row, resolved, R.drawable.ic_download_24, entry.filename, sub);
            row.cardLibraryEntry.setOnClickListener(v -> WebSecurityManager.openExternalSafe(this, entry.url));
            row.btnLibraryEntryAction.setOnClickListener(v -> {
                library.removeDownload(entry.id, entry.filename);
                renderCurrentTab();
            });
            binding.containerLibraryBody.addView(row.getRoot());
        }
    }

    private void renderPermissions(@NonNull ResolvedTheme resolved) {
        List<WebLibraryManager.SitePermissionEntry> list = library.getAllSitePermissions();
        if (list.isEmpty()) {
            addEmptyState(resolved, "No website permissions granted.\nSites must ask before using camera, mic, or pop-ups.");
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (WebLibraryManager.SitePermissionEntry entry : list) {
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
                renderCurrentTab();
            });
            binding.containerLibraryBody.addView(row.getRoot());
        }
    }

    private void renderSettings(@NonNull ResolvedTheme resolved) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        float d = getResources().getDisplayMetrics().density;

        addSectionHeader(resolved, "Search & Navigation");
        addActionRow(
                resolved,
                "Default search engine",
                settings.getSearchEngine().displayName,
                this::showSearchEnginePicker
        );
        addSwitchRow(resolved, "Open chat links inside OpenChat", "Use the integrated browser automatically",
                settings.isOpenLinksInAppBrowser(), settings::setOpenLinksInAppBrowser);
        addSwitchRow(resolved, "Desktop site by default", "Request desktop layouts for new tabs",
                settings.isDesktopModeDefault(), settings::setDesktopModeDefault);

        addSectionHeader(resolved, "Chat Link & Media Previews");
        addSwitchRow(resolved, "Rich link previews", "Show titles, descriptions & favicons in chats",
                settings.isLinkPreviewsEnabled(), settings::setLinkPreviewsEnabled);
        addSwitchRow(resolved, "Inline media previews", "Show video, audio & image cards in conversations",
                settings.isMediaPreviewsEnabled(), settings::setMediaPreviewsEnabled);

        addSectionHeader(resolved, "Security & Privacy");
        addSwitchRow(resolved, "JavaScript", "Required for modern websites and web apps",
                settings.isJavaScriptEnabled(), settings::setJavaScriptEnabled);
        addSwitchRow(resolved, "Safe Browsing", "Warn about dangerous or deceptive sites",
                settings.isSafeBrowsingEnabled(), settings::setSafeBrowsingEnabled);
        addSwitchRow(resolved, "Block pop-ups", "Stop sites from opening unwanted windows",
                settings.isBlockPopupsEnabled(), settings::setBlockPopupsEnabled);
        addSwitchRow(resolved, "Allow cookies", "Keep you signed in across browser visits",
                settings.isCookiesEnabled(), settings::setCookiesEnabled);
        addSwitchRow(resolved, "Allow third-party cookies", "Disabled by default for stronger privacy",
                settings.isThirdPartyCookiesEnabled(), settings::setThirdPartyCookiesEnabled);
        addSwitchRow(resolved, "Confirm downloads", "Ask before downloading files from websites",
                settings.isConfirmDownloadsEnabled(), settings::setConfirmDownloadsEnabled);
        addSwitchRow(resolved, "Clear cache on exit", "Automatically wipe cached files when closing browser",
                settings.isClearCacheOnExitEnabled(), settings::setClearCacheOnExitEnabled);

        MaterialButton wipeBtn = new MaterialButton(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (14 * d);
        wipeBtn.setLayoutParams(lp);
        wipeBtn.setMinimumHeight((int) (48 * d));
        wipeBtn.setCornerRadius((int) (999 * d));
        wipeBtn.setText("Clear cache, cookies & history");
        wipeBtn.setAllCaps(false);
        wipeBtn.setBackgroundTintList(ColorStateList.valueOf(g.getError()));
        wipeBtn.setTextColor(g.getOnPrimary());
        wipeBtn.setOnClickListener(v -> {
            webEngine.clearAllBrowsingData(this, false);
            Toast.makeText(this, "Browser data cleared", Toast.LENGTH_SHORT).show();
        });
        binding.containerLibraryBody.addView(wipeBtn);

        TextView note = new TextView(this);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = (int) (12 * d);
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
                    renderCurrentTab();
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(this, dlg);
    }

    private void styleEntryRow(
            @NonNull ItemBrowserLibraryEntryBinding row,
            @NonNull ResolvedTheme resolved,
            int iconRes,
            @NonNull String title,
            @NonNull String subtitle
    ) {
        ResolvedGlobalTheme g = resolved.getGlobal();
        BrowserThemeApplier.styleCard(row.cardLibraryEntry, resolved, false);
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
        tv.setPadding((int) (20 * d), (int) (48 * d), (int) (20 * d), (int) (20 * d));
        tv.setGravity(Gravity.CENTER);
        tv.setText(message);
        tv.setTextColor(resolved.getGlobal().getSecondaryText());
        tv.setTextSize(14f);
        binding.containerLibraryBody.addView(tv);
    }

    private void addSectionHeader(@NonNull ResolvedTheme resolved, @NonNull String title) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * d);
        lp.bottomMargin = (int) (6 * d);
        tv.setLayoutParams(lp);
        tv.setText(title);
        tv.setTextSize(12.5f);
        tv.setTextColor(resolved.getGlobal().getPrimary());
        binding.containerLibraryBody.addView(tv);
    }

    private interface BooleanConsumer {
        void accept(boolean value);
    }

    private void addSwitchRow(
            @NonNull ResolvedTheme resolved,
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        row.setLayoutParams(lp);
        row.setPadding((int) (14 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
        BrowserThemeApplier.styleCard(row, resolved, false);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(g.getPrimaryText());
        t.setTextSize(14.5f);
        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(g.getSecondaryText());
        sub.setTextSize(12f);
        texts.addView(t);
        texts.addView(sub);

        MaterialSwitch sw = new MaterialSwitch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> listener.accept(isChecked));

        row.addView(texts);
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        binding.containerLibraryBody.addView(row);
    }

    private void addActionRow(
            @NonNull ResolvedTheme resolved,
            @NonNull String title,
            @NonNull String value,
            @NonNull Runnable onClick
    ) {
        float d = getResources().getDisplayMetrics().density;
        ResolvedGlobalTheme g = resolved.getGlobal();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        row.setLayoutParams(lp);
        row.setMinimumHeight((int) (56 * d));
        row.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));
        BrowserThemeApplier.styleCard(row, resolved, false);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> onClick.run());

        TextView t = new TextView(this);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        t.setText(title);
        t.setTextColor(g.getPrimaryText());
        t.setTextSize(14.5f);

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(g.getPrimary());
        v.setTextSize(13.5f);

        row.addView(t);
        row.addView(v);
        binding.containerLibraryBody.addView(row);
    }
}
