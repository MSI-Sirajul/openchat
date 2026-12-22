package com.msi.openchat.feature.browser;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Environment;
import android.os.Message;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.example.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.webkit.GeolocationPermissions;
import android.webkit.RenderProcessGoneDetail;
import androidx.core.content.ContextCompat;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ThemeRuntime;
import com.msi.openchat.core.web.BrowserSettingsManager;
import com.msi.openchat.core.web.ChromiumEngineHelper;
import com.msi.openchat.core.web.WebLibraryManager;
import com.msi.openchat.core.web.WebSecurityManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Configures and governs System WebView instances for each browser tab with strict
 * HTTPS/SSL warnings, permission gating, safe downloads, pop-up handling, JS dialogs,
 * find-in-page, translate helper, and fullscreen HTML5 video support.
 */
public final class WebViewController {

    public interface TabCallbacks {
        void onTabUpdated(@NonNull BrowserTab tab);
        void onPageError(@NonNull BrowserTab tab, @NonNull String message);
        void onClearError(@NonNull BrowserTab tab);
        void onOpenNewTabRequested(@NonNull String url, boolean incognito);
        void onShowCustomView(@NonNull View view, @NonNull WebChromeClient.CustomViewCallback callback);
        void onHideCustomView();
        default void onRenderProcessGone(@NonNull BrowserTab tab, @NonNull WebView deadView, boolean didCrash) {}
    }

    private final Activity activity;
    private final BrowserSettingsManager settings;
    private final WebLibraryManager library;
    private final TabCallbacks callbacks;

    public WebViewController(
            @NonNull Activity activity,
            @NonNull BrowserSettingsManager settings,
            @NonNull WebLibraryManager library,
            @NonNull TabCallbacks callbacks
    ) {
        this.activity = activity;
        this.settings = settings;
        this.library = library;
        this.callbacks = callbacks;
    }

    @NonNull
    public WebView createConfiguredWebView(@NonNull BrowserTab tab) {
        WebView webView = new WebView(activity);
        WebSecurityManager.configureHardenedWebView(webView, settings, tab.isDesktopMode);
        if (tab.isIncognito) {
            webView.getSettings().setCacheMode(android.webkit.WebSettings.LOAD_NO_CACHE);
            webView.getSettings().setDomStorageEnabled(false);
        }
        applyCookiePolicy(webView, tab.isIncognito);

        boolean isAppDark = ThemeRuntime.Companion.current(activity).isDark();
        ChromiumEngineHelper.enhanceWebView(
                activity,
                webView,
                settings,
                isAppDark,
                new ChromiumEngineHelper.RenderProcessListener() {
                    @Override
                    public void onRendererUnresponsive(@NonNull WebView view) {
                        activity.runOnUiThread(() -> {
                            if (!activity.isFinishing() && !activity.isDestroyed()) {
                                callbacks.onPageError(tab, "The page became unresponsive. Tap Retry to reload.");
                            }
                        });
                    }

                    @Override
                    public void onRendererResponsive(@NonNull WebView view) {
                        activity.runOnUiThread(() -> {
                            if (!activity.isFinishing() && !activity.isDestroyed()) {
                                callbacks.onClearError(tab);
                            }
                        });
                    }

                    @Override
                    public boolean onRendererGone(@NonNull WebView view, boolean didCrash) {
                        return true;
                    }
                }
        );

        webView.setWebViewClient(new OpenChatWebViewClient(tab));
        webView.setWebChromeClient(new OpenChatWebChromeClient(tab));
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) ->
                handleDownload(url, contentDisposition, mimeType, contentLength)
        );
        webView.setFindListener((activeMatchOrdinal, numberOfMatches, isDoneCounting) -> {
            // Forwarded through activity's find bar listener if attached externally.
        });
        return webView;
    }

    public void applyCookiePolicy(@NonNull WebView webView, boolean incognito) {
        try {
            CookieManager cm = CookieManager.getInstance();
            if (incognito) {
                cm.setAcceptCookie(false);
                cm.setAcceptThirdPartyCookies(webView, false);
            } else {
                boolean allow = settings.isCookiesEnabled();
                cm.setAcceptCookie(allow);
                cm.setAcceptThirdPartyCookies(webView, allow && settings.isThirdPartyCookiesEnabled());
            }
        } catch (Exception ignored) {
            // Headless tests may lack WebView CookieManager provider.
        }
    }

    public void loadUrlSafely(@NonNull WebView webView, @NonNull BrowserTab tab, @Nullable String rawInput) {
        String resolved = WebSecurityManager.resolveAddressBarInput(rawInput, settings);
        tab.url = resolved;
        tab.errorMessage = null;
        callbacks.onClearError(tab);
        callbacks.onTabUpdated(tab);
        webView.loadUrl(resolved);
    }

    public void toggleDesktopMode(@NonNull WebView webView, @NonNull BrowserTab tab) {
        tab.isDesktopMode = !tab.isDesktopMode;
        WebSecurityManager.applyDesktopMode(webView.getSettings(), tab.isDesktopMode);
        webView.reload();
        callbacks.onTabUpdated(tab);
    }

    public void translateCurrentPage(@NonNull WebView webView, @NonNull BrowserTab tab) {
        if (!WebSecurityManager.isSafePublicHttpUrl(tab.url)) return;
        try {
            String lang = Locale.getDefault().getLanguage();
            if (lang == null || lang.trim().isEmpty()) lang = "en";
            String encoded = URLEncoder.encode(tab.url, StandardCharsets.UTF_8.name());
            String translateUrl = "https://translate.google.com/translate?sl=auto&tl=" + lang + "&u=" + encoded;
            loadUrlSafely(webView, tab, translateUrl);
        } catch (Exception ignored) {}
    }

    private void handleDownload(
            @Nullable String url,
            @Nullable String contentDisposition,
            @Nullable String mimeType,
            long contentLength
    ) {
        String guessed = URLUtil.guessFileName(url, contentDisposition, mimeType);
        String safeName = WebSecurityManager.sanitizeDownloadFilename(guessed, "download");
        if (!WebSecurityManager.isSafeDownload(url, safeName)) {
            Toast.makeText(activity, R.string.browser_download_blocked, Toast.LENGTH_LONG).show();
            return;
        }
        String finalUrl = url.trim();
        String finalMime = (mimeType == null || mimeType.trim().isEmpty())
                ? "application/octet-stream"
                : mimeType.trim();

        Runnable enqueue = () -> enqueueDownload(finalUrl, safeName, finalMime, contentLength);
        if (settings.isConfirmDownloadsEnabled() && !activity.isFinishing() && !activity.isDestroyed()) {
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle("Download file?")
                    .setMessage(safeName + "\nFrom: " + WebSecurityManager.extractHost(finalUrl))
                    .setPositiveButton("Download", (d, w) -> enqueue.run())
                    .setNegativeButton(R.string.common_cancel, null)
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
        } else {
            enqueue.run();
        }
    }

    private void enqueueDownload(
            @NonNull String url,
            @NonNull String filename,
            @NonNull String mimeType,
            long contentLength
    ) {
        try {
            DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                WebSecurityManager.openExternalSafe(activity, url);
                return;
            }
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(filename);
            req.setMimeType(mimeType);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            // App-scoped Downloads directory requires zero storage permissions on all Android versions.
            req.setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, filename);
            long id = dm.enqueue(req);
            library.recordDownload(new WebLibraryManager.DownloadEntry(
                    id,
                    filename,
                    url,
                    mimeType,
                    Math.max(0L, contentLength),
                    System.currentTimeMillis(),
                    "Downloading"
            ));
            Toast.makeText(
                    activity,
                    activity.getString(R.string.browser_download_started, filename),
                    Toast.LENGTH_SHORT
            ).show();
        } catch (Exception e) {
            Toast.makeText(activity, "Could not start download", Toast.LENGTH_SHORT).show();
        }
    }

    private final class OpenChatWebViewClient extends WebViewClient {
        private final BrowserTab tab;

        OpenChatWebViewClient(@NonNull BrowserTab tab) {
            this.tab = tab;
        }

        @Override
        public boolean shouldOverrideUrlLoading(@NonNull WebView view, @NonNull WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (uri == null) return true;
            String url = uri.toString();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);

            if ("about".equals(scheme) && "blank".equalsIgnoreCase(uri.getSchemeSpecificPart())) {
                return false;
            }
            if ("mailto".equals(scheme) || "tel".equals(scheme)) {
                WebSecurityManager.openExternalSafe(activity, url);
                return true;
            }
            if ("http".equals(scheme)) {
                // Upgrade cleartext navigation to HTTPS.
                String upgraded = "https://" + url.substring("http://".length());
                if (WebSecurityManager.isSafePublicHttpsUrl(upgraded)) {
                    view.loadUrl(upgraded);
                }
                return true;
            }
            if (!"https".equals(scheme) || !WebSecurityManager.isSafePublicHttpsUrl(url)) {
                Toast.makeText(activity, "Blocked unsafe or local address", Toast.LENGTH_SHORT).show();
                return true;
            }
            return false;
        }

        @Override
        public void onPageStarted(@NonNull WebView view, @NonNull String url, @Nullable Bitmap favicon) {
            tab.url = url;
            tab.isLoading = true;
            tab.progress = 10;
            tab.errorMessage = null;
            tab.canGoBack = view.canGoBack();
            tab.canGoForward = view.canGoForward();
            callbacks.onClearError(tab);
            callbacks.onTabUpdated(tab);
        }

        @Override
        public void onPageFinished(@NonNull WebView view, @NonNull String url) {
            tab.url = url;
            tab.isLoading = false;
            tab.progress = 100;
            String pageTitle = view.getTitle();
            if (pageTitle != null && !pageTitle.trim().isEmpty()) {
                tab.title = pageTitle.trim();
            } else {
                tab.title = WebSecurityManager.extractHost(url);
            }
            tab.canGoBack = view.canGoBack();
            tab.canGoForward = view.canGoForward();
            if (!tab.isIncognito && WebSecurityManager.isSafePublicHttpUrl(url)) {
                library.recordHistory(url, tab.title, false);
            }
            callbacks.onTabUpdated(tab);
        }

        @Override
        public void onReceivedError(
                @NonNull WebView view,
                @NonNull WebResourceRequest request,
                @NonNull WebResourceError error
        ) {
            if (!request.isForMainFrame()) return;
            tab.isLoading = false;
            String desc = error.getDescription() != null
                    ? error.getDescription().toString()
                    : "Unable to load this webpage.";
            tab.errorMessage = desc;
            callbacks.onPageError(tab, desc);
            callbacks.onTabUpdated(tab);
        }

        @Override
        public void onReceivedSslError(
                @NonNull WebView view,
                @NonNull SslErrorHandler handler,
                @NonNull SslError error
        ) {
            // Security rule: NEVER blindly call handler.proceed(). Always warn the user explicitly
            // and default to cancelling the insecure connection.
            if (activity.isFinishing() || activity.isDestroyed()) {
                handler.cancel();
                return;
            }
            String message = WebSecurityManager.describeSslError(error)
                    + "\n\nHost: " + WebSecurityManager.extractHost(error.getUrl());
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.browser_ssl_warning_title)
                    .setMessage(message)
                    .setCancelable(true)
                    .setPositiveButton(R.string.browser_ssl_go_back, (d, w) -> handler.cancel())
                    .setNeutralButton(R.string.browser_ssl_proceed, (d, w) -> handler.proceed())
                    .setOnCancelListener(d -> handler.cancel())
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
        }

        @Override
        public boolean onRenderProcessGone(@NonNull WebView view, @NonNull RenderProcessGoneDetail detail) {
            tab.isLoading = false;
            boolean crashed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && detail.didCrash();
            tab.errorMessage = crashed
                    ? "The browser engine restarted after an unexpected error. Tap Retry to reload."
                    : "This tab was closed to free memory. Tap Retry to reload.";
            callbacks.onRenderProcessGone(tab, view, crashed);
            callbacks.onPageError(tab, tab.errorMessage);
            callbacks.onTabUpdated(tab);
            return true;
        }
    }

    private final class OpenChatWebChromeClient extends WebChromeClient {
        private final BrowserTab tab;

        OpenChatWebChromeClient(@NonNull BrowserTab tab) {
            this.tab = tab;
        }

        @Override
        public void onProgressChanged(@NonNull WebView view, int newProgress) {
            tab.progress = newProgress;
            tab.isLoading = newProgress < 100;
            callbacks.onTabUpdated(tab);
        }

        @Override
        public void onReceivedTitle(@NonNull WebView view, @Nullable String title) {
            if (title != null && !title.trim().isEmpty()) {
                tab.title = title.trim();
                callbacks.onTabUpdated(tab);
            }
        }

        @Override
        public boolean onCreateWindow(
                @NonNull WebView view,
                boolean isDialog,
                boolean isUserGesture,
                @NonNull Message resultMsg
        ) {
            String origin = WebSecurityManager.extractOrigin(tab.url);
            boolean popupAllowed = !settings.isBlockPopupsEnabled()
                    || library.isPermissionAllowed(origin, WebLibraryManager.PERM_POPUPS);
            if (!isUserGesture && !popupAllowed) {
                Toast.makeText(activity, "Pop-up blocked", Toast.LENGTH_SHORT).show();
                return false;
            }
            if (!(resultMsg.obj instanceof WebView.WebViewTransport)) {
                return false;
            }
            WebView temp = new WebView(activity);
            android.webkit.WebSettings tempSettings = temp.getSettings();
            tempSettings.setJavaScriptEnabled(false);
            tempSettings.setAllowFileAccess(false);
            tempSettings.setAllowContentAccess(false);
            tempSettings.setGeolocationEnabled(false);
            tempSettings.setSaveFormData(false);
            tempSettings.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            temp.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(@NonNull WebView wv, @NonNull WebResourceRequest req) {
                    if (req.getUrl() != null) {
                        String url = req.getUrl().toString();
                        String scheme = req.getUrl().getScheme() == null ? "" : req.getUrl().getScheme().toLowerCase(Locale.US);
                        if ("http".equals(scheme)) {
                            url = "https://" + url.substring("http://".length());
                        }
                        if (WebSecurityManager.isSafePublicHttpsUrl(url)) {
                            callbacks.onOpenNewTabRequested(url, tab.isIncognito);
                        }
                    }
                    BrowserTabManager.destroyWebViewSafely(temp);
                    return true;
                }

                @Override
                public boolean onRenderProcessGone(@NonNull WebView wv, @NonNull RenderProcessGoneDetail detail) {
                    BrowserTabManager.destroyWebViewSafely(wv);
                    return true;
                }
            });
            WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
            transport.setWebView(temp);
            resultMsg.sendToTarget();
            return true;
        }

        @Override
        public void onPermissionRequest(@NonNull PermissionRequest request) {
            String origin = request.getOrigin() != null ? request.getOrigin().toString() : "";
            String[] resources = request.getResources();
            if (resources == null
                    || resources.length == 0
                    || origin.isEmpty()
                    || activity.isFinishing()
                    || activity.isDestroyed()
                    || !WebSecurityManager.isSecureUrl(origin)) {
                request.deny();
                return;
            }
            java.util.List<String> filteredList = new java.util.ArrayList<>();
            boolean needsCam = false;
            boolean needsMic = false;
            for (String r : resources) {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) {
                    needsCam = true;
                    filteredList.add(r);
                } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) {
                    needsMic = true;
                    filteredList.add(r);
                }
            }
            if (filteredList.isEmpty()) {
                request.deny();
                return;
            }
            boolean hasCamPerm = !needsCam
                    || ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
            boolean hasMicPerm = !needsMic
                    || ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (!hasCamPerm || !hasMicPerm) {
                request.deny();
                return;
            }
            final String[] filteredResources = filteredList.toArray(new String[0]);
            if ((!needsCam || library.isPermissionAllowed(origin, WebLibraryManager.PERM_CAMERA))
                    && (!needsMic || library.isPermissionAllowed(origin, WebLibraryManager.PERM_MICROPHONE))) {
                request.grant(filteredResources);
                return;
            }
            String what = needsCam && needsMic ? "camera & microphone" : needsCam ? "camera" : "microphone";
            final boolean fCam = needsCam;
            final boolean fMic = needsMic;
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle("Website permission request")
                    .setMessage(WebSecurityManager.extractHost(origin) + " wants to use your " + what + ".")
                    .setPositiveButton("Allow", (d, w) -> {
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            request.deny();
                            return;
                        }
                        if (fCam) library.setPermissionAllowed(origin, WebLibraryManager.PERM_CAMERA, true);
                        if (fMic) library.setPermissionAllowed(origin, WebLibraryManager.PERM_MICROPHONE, true);
                        request.grant(filteredResources);
                    })
                    .setNegativeButton("Deny", (d, w) -> request.deny())
                    .setOnCancelListener(d -> request.deny())
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(
                @NonNull String origin,
                @NonNull GeolocationPermissions.Callback callback
        ) {
            if (activity.isFinishing() || activity.isDestroyed() || !WebSecurityManager.isSecureUrl(origin)) {
                callback.invoke(origin, false, false);
                return;
            }
            boolean hasRuntimeLoc =
                    ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION)
                            == PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
                            == PackageManager.PERMISSION_GRANTED;
            if (!hasRuntimeLoc) {
                callback.invoke(origin, false, false);
                return;
            }
            if (library.isPermissionAllowed(origin, WebLibraryManager.PERM_LOCATION)) {
                callback.invoke(origin, true, false);
                return;
            }
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle("Location permission request")
                    .setMessage(origin + " wants to know your approximate location.")
                    .setPositiveButton("Allow", (d, w) -> {
                        library.setPermissionAllowed(origin, WebLibraryManager.PERM_LOCATION, true);
                        callback.invoke(origin, true, false);
                    })
                    .setNegativeButton("Deny", (d, w) -> callback.invoke(origin, false, false))
                    .setOnCancelListener(d -> callback.invoke(origin, false, false))
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
        }

        @Override
        public boolean onJsAlert(@NonNull WebView view, @NonNull String url, @NonNull String message, @NonNull JsResult result) {
            if (activity.isFinishing() || activity.isDestroyed()) {
                result.cancel();
                return true;
            }
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle(WebSecurityManager.extractHost(url))
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
            return true;
        }

        @Override
        public boolean onJsConfirm(@NonNull WebView view, @NonNull String url, @NonNull String message, @NonNull JsResult result) {
            if (activity.isFinishing() || activity.isDestroyed()) {
                result.cancel();
                return true;
            }
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle(WebSecurityManager.extractHost(url))
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                    .setNegativeButton(R.string.common_cancel, (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
            return true;
        }

        @Override
        public boolean onJsPrompt(
                @NonNull WebView view,
                @NonNull String url,
                @NonNull String message,
                @NonNull String defaultValue,
                @NonNull JsPromptResult result
        ) {
            if (activity.isFinishing() || activity.isDestroyed()) {
                result.cancel();
                return true;
            }
            EditText input = new EditText(activity);
            input.setText(defaultValue);
            int pad = (int) (18 * activity.getResources().getDisplayMetrics().density);
            input.setPadding(pad, pad / 2, pad, pad / 2);
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle(WebSecurityManager.extractHost(url))
                    .setMessage(message)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm(input.getText().toString()))
                    .setNegativeButton(R.string.common_cancel, (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
            return true;
        }

        @Override
        public void onShowCustomView(@NonNull View view, @NonNull CustomViewCallback callback) {
            callbacks.onShowCustomView(view, callback);
        }

        @Override
        public void onHideCustomView() {
            callbacks.onHideCustomView();
        }
    }
}
