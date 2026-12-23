package com.msi.openchat.feature.browser;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivityBrowserBinding;
import com.msi.openchat.core.motion.AppMotion;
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

import java.util.Collections;
import java.util.Set;

/**
 * Edge-to-edge multi-tab integrated web browser powered by Android System WebView
 * with OpenChat theme sync, HTTPS/SSL warnings, bookmarks, history, safe downloads,
 * find-in-page, desktop site mode, private tabs, translate helper, and fullscreen video.
 */
public class BrowserActivity extends ThemedActivity implements WebViewController.TabCallbacks {

    public static final String EXTRA_URL = "extra_browser_url";
    public static final String EXTRA_TITLE = "extra_browser_title";
    public static final String EXTRA_SEARCH_QUERY = "extra_browser_search_query";
    public static final String EXTRA_INCOGNITO = "extra_browser_incognito";

    private ActivityBrowserBinding binding;
    private WebEngineManager webEngine;
    private BrowserSettingsManager settings;
    private WebLibraryManager library;
    private final BrowserTabManager tabManager = new BrowserTabManager();
    private WebViewController webViewController;

    @Nullable private View customFullscreenView;
    @Nullable private WebChromeClient.CustomViewCallback customViewCallback;

    @NonNull
    @Override
    public Set<ThemeDomain> getThemeDomains() {
        return Collections.singleton(ThemeDomain.GLOBAL);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityBrowserBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        webEngine = WebEngineManager.getInstance(this);
        settings = webEngine.getSettingsManager();
        library = webEngine.getLibraryManager();
        webViewController = new WebViewController(this, settings, library, this);

        setupInsets();
        setupControls();
        setupBackNavigation();
        handleLaunchIntent(getIntent());
        onThemeChanged(ThemeRuntime.Companion.current(this), getThemeDomains());
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolvedTheme, @NonNull Set<? extends ThemeDomain> changedDomains) {
        if (binding == null) return;
        BrowserThemeApplier.applyBrowser(this, binding, resolvedTheme);
        tabManager.applyThemeToAllWebViews(resolvedTheme.isDark(), resolvedTheme.getGlobal().getBackground());
        BrowserTab active = tabManager.getActiveTab();
        if (active != null) {
            refreshToolbarUi(active);
        }
    }

    private void setupInsets() {
        final int topPadLeft = binding.layoutBrowserTopBar.getPaddingLeft();
        final int topPadRight = binding.layoutBrowserTopBar.getPaddingRight();
        final int botPadLeft = binding.layoutBrowserBottomBar.getPaddingLeft();
        final int botPadRight = binding.layoutBrowserBottomBar.getPaddingRight();

        ViewCompat.setOnApplyWindowInsetsListener(binding.browserRoot, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            binding.layoutBrowserTopBar.setPadding(topPadLeft, bars.top, topPadRight, 0);
            int bottomInset = Math.max(bars.bottom, ime.bottom);
            binding.layoutBrowserBottomBar.setPadding(botPadLeft, 0, botPadRight, bottomInset);
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.browserRoot);
    }

    private void setupControls() {
        binding.btnBrowserClose.setOnClickListener(v -> finish());

        binding.btnBrowserSecurity.setOnClickListener(v -> {
            BrowserTab active = tabManager.getActiveTab();
            if (active != null) {
                BrowserDialogs.showSecurityDialog(this, active, this::clearActiveSiteData);
            }
        });

        binding.etBrowserUrl.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                navigateFromAddressBar();
                return true;
            }
            return false;
        });

        binding.btnBrowserReloadStop.setOnClickListener(v -> {
            BrowserTab active = tabManager.getActiveTab();
            if (active == null) return;
            WebView wv = tabManager.getWebView(active.id);
            if (wv == null) {
                active.errorMessage = null;
                attachAndShowTab(active, true);
                return;
            }
            if (active.isLoading) {
                wv.stopLoading();
                active.isLoading = false;
                refreshToolbarUi(active);
            } else {
                active.errorMessage = null;
                binding.viewBrowserError.layoutBrowserErrorRoot.setVisibility(View.GONE);
                wv.reload();
            }
        });

        binding.btnBrowserTabs.setOnClickListener(v -> showTabsSheet());
        binding.btnBrowserMenu.setOnClickListener(v -> showMenuSheet());

        binding.btnBrowserBack.setOnClickListener(v -> goBackInActiveTab());
        binding.btnBrowserForward.setOnClickListener(v -> {
            BrowserTab active = tabManager.getActiveTab();
            WebView wv = active != null ? tabManager.getWebView(active.id) : null;
            if (wv != null && wv.canGoForward()) wv.goForward();
        });
        binding.btnBrowserHome.setOnClickListener(v -> {
            BrowserTab active = tabManager.getActiveTab();
            if (active == null) return;
            String homeUrl = settings.getHomepageUrl();
            active.url = homeUrl;
            active.errorMessage = null;
            onClearError(active);
            WebView wv = tabManager.getWebView(active.id);
            if (wv == null) {
                attachAndShowTab(active, true);
            } else {
                webViewController.loadUrlSafely(wv, active, homeUrl);
            }
        });
        binding.btnBrowserBookmark.setOnClickListener(v -> toggleBookmarkForActiveTab());
        binding.btnBrowserShare.setOnClickListener(v -> shareActiveUrl());

        binding.viewBrowserError.btnBrowserErrorRetry.setOnClickListener(v -> {
            BrowserTab active = tabManager.getActiveTab();
            if (active == null) return;
            active.errorMessage = null;
            onClearError(active);
            WebView wv = tabManager.getWebView(active.id);
            if (wv == null) {
                attachAndShowTab(active, true);
            } else {
                webViewController.loadUrlSafely(wv, active, active.url);
            }
        });
        binding.viewBrowserError.btnBrowserErrorHome.setOnClickListener(v -> {
            BrowserTab active = tabManager.getActiveTab();
            if (active == null) return;
            String homeUrl = settings.getHomepageUrl();
            active.url = homeUrl;
            active.errorMessage = null;
            onClearError(active);
            WebView wv = tabManager.getWebView(active.id);
            if (wv == null) {
                attachAndShowTab(active, true);
            } else {
                webViewController.loadUrlSafely(wv, active, homeUrl);
            }
        });

        // Find in page
        binding.etBrowserFind.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                runFindInPage(s == null ? "" : s.toString());
            }
        });
        binding.btnBrowserFindPrev.setOnClickListener(v -> {
            WebView wv = getActiveWebView();
            if (wv != null) wv.findNext(false);
        });
        binding.btnBrowserFindNext.setOnClickListener(v -> {
            WebView wv = getActiveWebView();
            if (wv != null) wv.findNext(true);
        });
        binding.btnBrowserFindClose.setOnClickListener(v -> closeFindBar());
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (customFullscreenView != null) {
                    onHideCustomView();
                    return;
                }
                if (binding.layoutBrowserFindBar.getVisibility() == View.VISIBLE) {
                    closeFindBar();
                    return;
                }
                WebView wv = getActiveWebView();
                if (wv != null && wv.canGoBack()) {
                    wv.goBack();
                    return;
                }
                finish();
            }
        });
    }

    private void handleLaunchIntent(@Nullable Intent intent) {
        String initialUrl = null;
        String initialTitle = null;
        boolean incognito = false;
        if (intent != null) {
            incognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false);
            initialTitle = intent.getStringExtra(EXTRA_TITLE);
            String query = intent.getStringExtra(EXTRA_SEARCH_QUERY);
            String extraUrl = intent.getStringExtra(EXTRA_URL);
            if (query != null && !query.trim().isEmpty()) {
                initialUrl = settings.buildSearchUrl(query);
            } else if (extraUrl != null && !extraUrl.trim().isEmpty()) {
                initialUrl = WebSecurityManager.resolveAddressBarInput(extraUrl, settings);
            } else if (intent.getData() != null) {
                initialUrl = WebSecurityManager.resolveAddressBarInput(intent.getData().toString(), settings);
            }
        }
        if (initialUrl == null || initialUrl.trim().isEmpty()) {
            initialUrl = settings.getHomepageUrl();
        }
        openTabWithUrl(initialUrl, initialTitle, incognito);
    }

    private void openTabWithUrl(@NonNull String url, @Nullable String title, boolean incognito) {
        BrowserTab tab = tabManager.createTab(url, title, incognito, settings.isDesktopModeDefault());
        attachAndShowTab(tab, true);
    }

    private void attachAndShowTab(@NonNull BrowserTab tab, boolean loadInitialUrl) {
        WebView wv = tabManager.getWebView(tab.id);
        if (wv == null) {
            try {
                wv = webViewController.createConfiguredWebView(tab);
                wv.setFindListener((activeOrdinal, count, done) ->
                        binding.textBrowserFindCount.setText(count == 0 ? "0/0" : (activeOrdinal + 1) + "/" + count)
                );
                tabManager.attachWebView(tab.id, wv);
            } catch (Exception e) {
                // Gracefully display error overlay if System WebView provider is unavailable (e.g. headless test).
                onPageError(tab, "Web engine is unavailable in this environment.");
                refreshToolbarUi(tab);
                return;
            }
        } else {
            webViewController.applyCookiePolicy(wv, tab.isIncognito);
        }
        binding.containerBrowserWebview.removeAllViews();
        binding.containerBrowserWebview.addView(
                wv,
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                )
        );
        if (!AppMotion.INSTANCE.isSystemReducedMotion(this)) {
            binding.containerBrowserWebview.setAlpha(0f);
            binding.containerBrowserWebview.animate().alpha(1f).setDuration(180L).start();
        }
        if (tab.errorMessage != null && !tab.errorMessage.isEmpty()) {
            onPageError(tab, tab.errorMessage);
        } else {
            onClearError(tab);
        }
        if (loadInitialUrl) {
            webViewController.loadUrlSafely(wv, tab, tab.url);
        }
        refreshToolbarUi(tab);
    }

    private void navigateFromAddressBar() {
        BrowserTab active = tabManager.getActiveTab();
        WebView wv = getActiveWebView();
        if (active == null || wv == null) return;
        String input = binding.etBrowserUrl.getText() == null ? "" : binding.etBrowserUrl.getText().toString();
        hideKeyboard();
        binding.etBrowserUrl.clearFocus();
        webViewController.loadUrlSafely(wv, active, input);
    }

    private void goBackInActiveTab() {
        WebView wv = getActiveWebView();
        if (wv != null && wv.canGoBack()) {
            wv.goBack();
        }
    }

    private void toggleBookmarkForActiveTab() {
        BrowserTab active = tabManager.getActiveTab();
        if (active == null || !WebSecurityManager.isSafePublicHttpUrl(active.url)) return;
        boolean added = library.toggleBookmark(active.url, active.title);
        Toast.makeText(
                this,
                added ? R.string.browser_bookmark_added : R.string.browser_bookmark_removed,
                Toast.LENGTH_SHORT
        ).show();
        refreshToolbarUi(active);
    }

    private void copyActiveUrl() {
        BrowserTab active = tabManager.getActiveTab();
        if (active == null) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("url", active.url));
            Toast.makeText(this, R.string.msg_action_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void shareActiveUrl() {
        BrowserTab active = tabManager.getActiveTab();
        if (active == null || !WebSecurityManager.isSafePublicHttpUrl(active.url)) return;
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_SUBJECT, active.title);
        share.putExtra(Intent.EXTRA_TEXT, active.title + "\n" + active.url);
        startActivity(Intent.createChooser(share, getString(R.string.browser_share_cd)));
    }

    private void clearActiveSiteData() {
        BrowserTab active = tabManager.getActiveTab();
        if (active == null) return;
        String origin = WebSecurityManager.extractOrigin(active.url);
        if (!origin.isEmpty()) {
            webEngine.getCacheManager().clearOriginData(origin);
            library.removeSitePermissions(origin);
        }
        Toast.makeText(this, R.string.browser_site_data_cleared, Toast.LENGTH_SHORT).show();
    }

    private void runFindInPage(@NonNull String query) {
        WebView wv = getActiveWebView();
        if (wv == null) return;
        if (query.trim().isEmpty()) {
            wv.clearMatches();
            binding.textBrowserFindCount.setText("0/0");
        } else {
            wv.findAllAsync(query.trim());
        }
    }

    private void closeFindBar() {
        View findBar = binding.layoutBrowserFindBar;
        if (!AppMotion.INSTANCE.isSystemReducedMotion(this) && findBar.getVisibility() == View.VISIBLE) {
            findBar.animate().alpha(0f).translationY(-8f * getResources().getDisplayMetrics().density)
                    .setDuration(150L)
                    .withEndAction(() -> {
                        findBar.setVisibility(View.GONE);
                        findBar.setAlpha(1f);
                        findBar.setTranslationY(0f);
                    }).start();
        } else {
            findBar.setVisibility(View.GONE);
        }
        WebView wv = getActiveWebView();
        if (wv != null) wv.clearMatches();
        binding.etBrowserFind.setText("");
        hideKeyboard();
    }

    private void showTabsSheet() {
        BrowserDialogs.showTabsSheet(this, tabManager, ThemeRuntime.Companion.current(this),
                new BrowserDialogs.TabCallbacks() {
                    @Override
                    public void onSelectTab(@NonNull BrowserTab tab) {
                        tabManager.switchToTab(tab.id);
                        attachAndShowTab(tab, false);
                    }

                    @Override
                    public void onCloseTab(@NonNull BrowserTab tab) {
                        tabManager.closeTab(tab.id);
                        tabManager.ensureAtLeastOneTab(BrowserActivity.this, settings);
                        BrowserTab next = tabManager.getActiveTab();
                        if (next != null) {
                            attachAndShowTab(next, tabManager.getWebView(next.id) == null);
                        }
                    }

                    @Override
                    public void onNewTab(boolean incognito) {
                        openTabWithUrl(settings.getHomepageUrl(), "New Tab", incognito);
                    }

                    @Override
                    public void onCloseAllTabs() {
                        tabManager.closeAllTabs();
                        openTabWithUrl(settings.getHomepageUrl(), "New Tab", false);
                    }
                });
    }

    private void showMenuSheet() {
        BrowserTab active = tabManager.getActiveTab();
        if (active == null) return;
        boolean bookmarked = library.isBookmarked(active.url);
        BrowserDialogs.showMenuSheet(this, active, bookmarked, ThemeRuntime.Companion.current(this),
                new BrowserDialogs.MenuActionCallbacks() {
                    @Override public void onToggleBookmark() { toggleBookmarkForActiveTab(); }
                    @Override public void onCopyLink() { copyActiveUrl(); }
                    @Override public void onShareLink() { shareActiveUrl(); }
                    @Override public void onOpenExternal() { WebSecurityManager.openExternalSafe(BrowserActivity.this, active.url); }
                    @Override public void onOpenInCustomTab() {
                        ResolvedTheme rt = ThemeRuntime.Companion.current(BrowserActivity.this);
                        ResolvedGlobalTheme g = rt.getGlobal();
                        if (!ChromiumEngineHelper.openInCustomTab(
                                BrowserActivity.this,
                                active.url,
                                g.getSurface(),
                                g.getBackground(),
                                rt.isDark()
                        )) {
                            WebSecurityManager.openExternalSafe(BrowserActivity.this, active.url);
                        }
                    }
                    @Override public void onNewTab(boolean incognito) { openTabWithUrl(settings.getHomepageUrl(), "New Tab", incognito); }
                    @Override public void onToggleDesktopMode() {
                        WebView wv = getActiveWebView();
                        if (wv != null) webViewController.toggleDesktopMode(wv, active);
                    }
                    @Override public void onFindInPage() {
                        View findBar = binding.layoutBrowserFindBar;
                        findBar.setVisibility(View.VISIBLE);
                        if (!AppMotion.INSTANCE.isSystemReducedMotion(BrowserActivity.this)) {
                            findBar.setAlpha(0f);
                            findBar.setTranslationY(-8f * getResources().getDisplayMetrics().density);
                            findBar.animate().alpha(1f).translationY(0f).setDuration(170L).start();
                        }
                        binding.etBrowserFind.requestFocus();
                    }
                    @Override public void onTranslatePage() {
                        WebView wv = getActiveWebView();
                        if (wv != null) webViewController.translateCurrentPage(wv, active);
                    }
                    @Override public void onOpenLibrary(int tabIndex) {
                        webEngine.openLibrary(BrowserActivity.this, tabIndex);
                    }
                    @Override public void onClearSiteData() { clearActiveSiteData(); }
                });
    }

    private void refreshToolbarUi(@NonNull BrowserTab tab) {
        ResolvedTheme resolved = ThemeRuntime.Companion.current(this);
        if (!binding.etBrowserUrl.hasFocus()) {
            binding.etBrowserUrl.setText(tab.url);
        }
        binding.imgBrowserIncognitoBadge.setVisibility(tab.isIncognito ? View.VISIBLE : View.GONE);
        binding.textBrowserTabCount.setText(String.valueOf(Math.max(1, tabManager.getTabCount())));

        boolean secure = WebSecurityManager.isSecureUrl(tab.url);
        binding.btnBrowserSecurity.setImageResource(secure ? R.drawable.ic_lock_24 : R.drawable.ic_info_24);
        binding.btnBrowserSecurity.setImageTintList(ColorStateList.valueOf(
                secure ? resolved.getGlobal().getPrimary() : resolved.getGlobal().getSecondaryText()
        ));

        binding.btnBrowserReloadStop.setImageResource(tab.isLoading ? R.drawable.ic_close_24 : R.drawable.ic_refresh_24);
        binding.btnBrowserReloadStop.setContentDescription(
                getString(tab.isLoading ? R.string.browser_stop_cd : R.string.browser_reload_cd)
        );
        if (tab.isLoading && tab.progress < 100) {
            binding.progressBrowserLoad.setVisibility(View.VISIBLE);
            binding.progressBrowserLoad.setProgressCompat(Math.max(5, tab.progress), true);
        } else {
            binding.progressBrowserLoad.setVisibility(View.GONE);
        }

        binding.btnBrowserBack.setEnabled(tab.canGoBack);
        binding.btnBrowserBack.setAlpha(tab.canGoBack ? 1f : 0.38f);
        binding.btnBrowserForward.setEnabled(tab.canGoForward);
        binding.btnBrowserForward.setAlpha(tab.canGoForward ? 1f : 0.38f);

        boolean bookmarked = library.isBookmarked(tab.url);
        binding.btnBrowserBookmark.setImageResource(bookmarked ? R.drawable.ic_star_filled_24 : R.drawable.ic_star_24);
        binding.btnBrowserBookmark.setImageTintList(ColorStateList.valueOf(
                bookmarked ? resolved.getGlobal().getPrimary() : resolved.getGlobal().getPrimaryText()
        ));
    }

    @Nullable
    private WebView getActiveWebView() {
        BrowserTab active = tabManager.getActiveTab();
        return active == null ? null : tabManager.getWebView(active.id);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && binding.getRoot().getWindowToken() != null) {
            imm.hideSoftInputFromWindow(binding.getRoot().getWindowToken(), 0);
        }
    }

    @Override
    public void onTabUpdated(@NonNull BrowserTab tab) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        BrowserTab active = tabManager.getActiveTab();
        if (active != null && active.id.equals(tab.id)) {
            refreshToolbarUi(tab);
        }
    }

    @Override
    public void onPageError(@NonNull BrowserTab tab, @NonNull String message) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        binding.viewBrowserError.textBrowserErrorDesc.setText(message);
        View overlay = binding.viewBrowserError.layoutBrowserErrorRoot;
        if (overlay.getVisibility() != View.VISIBLE) {
            overlay.setVisibility(View.VISIBLE);
            if (!AppMotion.INSTANCE.isSystemReducedMotion(this)) {
                overlay.setAlpha(0f);
                overlay.animate().alpha(1f).setDuration(180L).start();
            }
        }
    }

    @Override
    public void onClearError(@NonNull BrowserTab tab) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        binding.viewBrowserError.layoutBrowserErrorRoot.setVisibility(View.GONE);
    }

    @Override
    public void onRenderProcessGone(@NonNull BrowserTab tab, @NonNull WebView deadView, boolean didCrash) {
        if (binding != null) {
            binding.containerBrowserWebview.removeView(deadView);
        }
        tabManager.detachAndDestroyWebView(tab.id);
    }

    @Override
    public void onOpenNewTabRequested(@NonNull String url, boolean incognito) {
        openTabWithUrl(url, null, incognito);
    }

    @Override
    public void onShowCustomView(@NonNull View view, @NonNull WebChromeClient.CustomViewCallback callback) {
        if (binding == null || isFinishing() || isDestroyed() || customFullscreenView != null) {
            callback.onCustomViewHidden();
            return;
        }
        customFullscreenView = view;
        customViewCallback = callback;
        binding.containerBrowserFullscreen.removeAllViews();
        binding.containerBrowserFullscreen.addView(view);
        binding.containerBrowserFullscreen.setVisibility(View.VISIBLE);
        binding.browserContentShell.setVisibility(View.GONE);
    }

    @Override
    public void onHideCustomView() {
        if (customFullscreenView == null) return;
        if (binding != null) {
            binding.containerBrowserFullscreen.removeAllViews();
            binding.containerBrowserFullscreen.setVisibility(View.GONE);
            binding.browserContentShell.setVisibility(View.VISIBLE);
        }
        customFullscreenView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
    }

    @Override
    protected void onPause() {
        tabManager.pauseAll();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        tabManager.resumeActive();
    }

    @Override
    protected void onDestroy() {
        if (settings != null && settings.isClearCacheOnExitEnabled()) {
            webEngine.getCacheManager().clearWebViewCache(this);
        }
        tabManager.destroyAll();
        binding = null;
        super.onDestroy();
    }
}
