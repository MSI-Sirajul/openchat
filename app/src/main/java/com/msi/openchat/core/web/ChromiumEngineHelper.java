package com.msi.openchat.core.web;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.browser.customtabs.CustomTabColorSchemeParams;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.browser.customtabs.CustomTabsService;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.WebViewRenderProcess;
import androidx.webkit.WebViewRenderProcessClient;
import com.msi.openchat.core.theme.ThemeRuntime;

import java.util.List;
import java.util.Locale;

/**
 * Chromium engine bridge backed by official Jetpack {@code androidx.webkit} and
 * {@code androidx.browser} (Chrome Custom Tabs) libraries.
 *
 * <p>Provides safe feature-checked access to modern Chromium WebView capabilities
 * (algorithmic dark mode, Safe Browsing initialization, renderer crash/unresponsive
 * recovery, installed Chromium/WebView package diagnostics) and themed Chrome Custom Tabs
 * without bundling a raw multi-hundred-MB Chromium binary into the APK.</p>
 */
public final class ChromiumEngineHelper {

    public interface RenderProcessListener {
        void onRendererUnresponsive(@NonNull WebView view);
        void onRendererResponsive(@NonNull WebView view);
        boolean onRendererGone(@NonNull WebView view, boolean didCrash);
    }

    public static final class EngineInfo {
        @NonNull public final String packageName;
        @NonNull public final String versionName;
        public final boolean customTabsAvailable;
        public final boolean algorithmicDarkeningSupported;
        public final boolean safeBrowsingSupported;
        public final boolean renderProcessClientSupported;

        EngineInfo(
                @NonNull String packageName,
                @NonNull String versionName,
                boolean customTabsAvailable,
                boolean algorithmicDarkeningSupported,
                boolean safeBrowsingSupported,
                boolean renderProcessClientSupported
        ) {
            this.packageName = packageName;
            this.versionName = versionName;
            this.customTabsAvailable = customTabsAvailable;
            this.algorithmicDarkeningSupported = algorithmicDarkeningSupported;
            this.safeBrowsingSupported = safeBrowsingSupported;
            this.renderProcessClientSupported = renderProcessClientSupported;
        }

        @NonNull
        public String toDisplaySummary() {
            String base = versionName.isEmpty()
                    ? "System Chromium WebView"
                    : "Chromium WebView " + versionName;
            if (customTabsAvailable) {
                return base + " • Chrome Custom Tabs ready";
            }
            return base;
        }
    }

    private ChromiumEngineHelper() {}

    /**
     * Queries the active Chromium-based WebView package and supported Jetpack Webkit features.
     * Safe to call in headless Robolectric environments.
     */
    @NonNull
    public static EngineInfo inspectEngine(@NonNull Context context) {
        String pkg = "";
        String ver = "";
        try {
            PackageInfo info = WebViewCompat.getCurrentWebViewPackage(context);
            if (info != null) {
                pkg = info.packageName == null ? "" : info.packageName;
                ver = info.versionName == null ? "" : info.versionName;
            }
        } catch (Throwable ignored) {}

        boolean darkSupported = safeFeatureCheck(WebViewFeature.ALGORITHMIC_DARKENING);
        boolean safeBrowsingSupported = safeFeatureCheck(WebViewFeature.SAFE_BROWSING_ENABLE);
        boolean rendererSupported = safeFeatureCheck(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE);
        boolean customTabs = isCustomTabsAvailable(context);
        return new EngineInfo(pkg, ver, customTabs, darkSupported, safeBrowsingSupported, rendererSupported);
    }

    /**
     * Applies Jetpack Webkit Chromium enhancements onto an already hardened {@link WebView}.
     */
    public static void enhanceWebView(
            @NonNull Context context,
            @NonNull WebView webView,
            @NonNull BrowserSettingsManager settings,
            boolean isAppDarkTheme,
            @Nullable RenderProcessListener renderListener
    ) {
        // Initialize Chromium Safe Browsing asynchronously when supported.
        try {
            if (settings.isSafeBrowsingEnabled() && safeFeatureCheck(WebViewFeature.START_SAFE_BROWSING)) {
                WebViewCompat.startSafeBrowsing(context.getApplicationContext(), success -> {});
            }
        } catch (Throwable ignored) {}

        WebSettings ws = webView.getSettings();
        try {
            if (safeFeatureCheck(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                WebSettingsCompat.setSafeBrowsingEnabled(ws, settings.isSafeBrowsingEnabled());
            }
        } catch (Throwable ignored) {}

        // Apply Chromium algorithmic darkening / force-dark fallback aligned with OpenChat's active theme.
        setWebViewDarkMode(webView, isAppDarkTheme, ThemeRuntime.Companion.current(context).getGlobal().getBackground());

        // Use software compositing on emulators to avoid EGL_BAD_ATTRIBUTE / renderer crashes;
        // on real devices rely on default LAYER_TYPE_NONE (native window hardware acceleration)
        // instead of forcing an extra offscreen hardware FBO texture layer.
        try {
            boolean useSoftware = !settings.isHardwareAccelerationEnabled()
                    || com.msi.openchat.core.performance.DevicePerformanceTier.isEmulator();
            if (useSoftware) {
                webView.setLayerType(WebView.LAYER_TYPE_SOFTWARE, null);
            } else {
                webView.setLayerType(WebView.LAYER_TYPE_NONE, null);
            }
        } catch (Throwable ignored) {}

        // Attach Chromium renderer responsiveness monitor if supported.
        if (renderListener != null) {
            try {
                if (safeFeatureCheck(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) {
                    WebViewCompat.setWebViewRenderProcessClient(webView, new WebViewRenderProcessClient() {
                        @Override
                        public void onRenderProcessUnresponsive(
                                @NonNull WebView view,
                                @Nullable WebViewRenderProcess renderer
                        ) {
                            renderListener.onRendererUnresponsive(view);
                        }

                        @Override
                        public void onRenderProcessResponsive(
                                @NonNull WebView view,
                                @Nullable WebViewRenderProcess renderer
                        ) {
                            renderListener.onRendererResponsive(view);
                        }
                    });
                }
            } catch (Throwable ignored) {}
        }
    }

    /**
     * Checks whether a browser supporting Chrome Custom Tabs is installed on the device.
     */
    public static boolean isCustomTabsAvailable(@NonNull Context context) {
        return findCustomTabsPackage(context) != null;
    }

    @Nullable
    public static String findCustomTabsPackage(@NonNull Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            Intent activityIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"));
            List<ResolveInfo> resolved = pm.queryIntentActivities(activityIntent, 0);
            if (resolved == null || resolved.isEmpty()) return null;

            String preferredChrome = null;
            String fallbackPackage = null;
            for (ResolveInfo info : resolved) {
                if (info.activityInfo == null || info.activityInfo.packageName == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg.equals(context.getPackageName())) continue;
                Intent serviceIntent = new Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION);
                serviceIntent.setPackage(pkg);
                if (pm.resolveService(serviceIntent, 0) != null) {
                    if (pkg.toLowerCase(Locale.US).contains("chrome")) {
                        preferredChrome = pkg;
                        break;
                    }
                    if (fallbackPackage == null) {
                        fallbackPackage = pkg;
                    }
                }
            }
            return preferredChrome != null ? preferredChrome : fallbackPackage;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Opens a validated public HTTPS URL in a themed Chrome Custom Tab (full Chromium engine),
     * matching OpenChat's toolbar and navigation bar colors. Returns {@code false} if unavailable
     * or if the URL fails security checks.
     */
    public static boolean openInCustomTab(
            @NonNull Context context,
            @Nullable String rawUrl,
            @ColorInt int toolbarColor,
            @ColorInt int navigationBarColor,
            boolean isDarkTheme
    ) {
        if (!WebSecurityManager.isSafePublicHttpsUrl(rawUrl)) {
            return false;
        }
        String customTabsPkg = findCustomTabsPackage(context);
        if (customTabsPkg == null) {
            return false;
        }
        try {
            CustomTabColorSchemeParams colorParams = new CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(toolbarColor)
                    .setSecondaryToolbarColor(toolbarColor)
                    .setNavigationBarColor(navigationBarColor)
                    .setNavigationBarDividerColor(Color.TRANSPARENT)
                    .build();

            CustomTabsIntent.Builder builder = new CustomTabsIntent.Builder()
                    .setDefaultColorSchemeParams(colorParams)
                    .setColorScheme(isDarkTheme
                            ? CustomTabsIntent.COLOR_SCHEME_DARK
                            : CustomTabsIntent.COLOR_SCHEME_LIGHT)
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(true)
                    .setShareState(CustomTabsIntent.SHARE_STATE_ON);

            CustomTabsIntent customTabsIntent = builder.build();
            customTabsIntent.intent.setPackage(customTabsPkg);
            if (!(context instanceof Activity)) {
                customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            customTabsIntent.launchUrl(context, Uri.parse(rawUrl.trim()));
            return true;
        } catch (ActivityNotFoundException | SecurityException | IllegalStateException e) {
            return false;
        }
    }

    /**
     * Synchronizes a WebView's color scheme with OpenChat's active theme using
     * {@code ALGORITHMIC_DARKENING} (preferred) with a {@code FORCE_DARK} fallback on older WebViews.
     */
    @SuppressWarnings("deprecation")
    public static void setWebViewDarkMode(@NonNull WebView webView, boolean isAppDarkTheme, int backgroundColor) {
        try {
            webView.setBackgroundColor(backgroundColor);
        } catch (Throwable ignored) {}
        try {
            WebSettings ws = webView.getSettings();
            if (safeFeatureCheck(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(ws, isAppDarkTheme);
            } else if (safeFeatureCheck(WebViewFeature.FORCE_DARK)) {
                WebSettingsCompat.setForceDark(
                        ws,
                        isAppDarkTheme ? WebSettingsCompat.FORCE_DARK_ON : WebSettingsCompat.FORCE_DARK_OFF
                );
            }
            if (safeFeatureCheck(WebViewFeature.FORCE_DARK_STRATEGY)) {
                WebSettingsCompat.setForceDarkStrategy(
                        ws,
                        WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING
                );
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Returns whether the Android build supports hardware-accelerated WebView layers.
     */
    public static boolean supportsHardwareAcceleration() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
    }

    private static boolean safeFeatureCheck(@NonNull String featureName) {
        try {
            return WebViewFeature.isFeatureSupported(featureName);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
