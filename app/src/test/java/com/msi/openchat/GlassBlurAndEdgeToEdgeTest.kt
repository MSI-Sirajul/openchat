package com.msi.openchat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.commit
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.viewpager2.widget.ViewPager2
import com.example.MainActivity
import com.example.R
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.theme.GlobalThemeTokens
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ThemeCategory
import com.msi.openchat.core.theme.ThemeRepository
import com.msi.openchat.core.theme.WallpaperConfig
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.AppBlurHelper
import com.msi.openchat.feature.settings.CustomizeThemeActivity
import com.msi.openchat.feature.settings.CustomizeThemeViewModel
import com.msi.openchat.feature.settings.SettingsFragment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlassBlurAndEdgeToEdgeTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApiKey("AIzaSyDummyTestKeyForRobolectric000000")
                    .setApplicationId("1:1234567890:android:abcdef123456")
                    .setProjectId("openchat-test")
                    .setDatabaseUrl("https://openchat-test-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        BackendManager.initialize(context)
        ServiceLocator.sessionManager.clearSession()
        ServiceLocator.themeRuntime.resetAll()
        ServiceLocator.userRepository.clearCache()
    }

    @After
    fun tearDown() {
        try {
            AppBackgroundManager.clearSavedBackgroundFiles(context)
            ServiceLocator.themeRuntime.resetAll()
            ServiceLocator.onUserLoggedOut()
            ServiceLocator.sessionManager.clearSession()
            ServiceLocator.userRepository.clearCache()
        } catch (_: Exception) {}
    }

    private fun pumpMainLooper(rounds: Int = 5) {
        repeat(rounds) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setNetworkOnline(online: Boolean) {
        val monitor = ServiceLocator.networkMonitor
        val statusField = com.msi.openchat.core.common.NetworkMonitor::class.java.getDeclaredField("_status")
        statusField.isAccessible = true
        val flow = statusField.get(monitor) as kotlinx.coroutines.flow.MutableStateFlow<com.msi.openchat.core.common.NetworkStatus>
        flow.value = com.msi.openchat.core.common.NetworkStatus(
            isConnected = online,
            connectionType = if (online) com.msi.openchat.core.common.ConnectionType.WIFI else com.msi.openchat.core.common.ConnectionType.NONE,
            isMetered = false,
            isUnstable = !online
        )
    }

    @Test
    fun `first tab in CustomizeThemeActivity exposes Glass Effect toggle and continuous intensity slider with live preview and persistence`() {
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            assertEquals(ThemeCategory.HOME, vm.selectedCategory.value)

            val sectionContent = studio.findViewById<LinearLayout>(R.id.layout_theme_section_content)
            val glassSwitch = sectionContent.findViewWithTag<MaterialSwitch>("switch_glass_effect_enabled")
            val glassSlider = sectionContent.findViewWithTag<Slider>("slider_glass_effect_strength")
            val glassValueLabel = sectionContent.findViewWithTag<TextView>("text_glass_strength_value")

            assertNotNull("Glass Effect switch must appear in first (HOME) tab", glassSwitch)
            assertNotNull("Glass Effect slider must appear in first (HOME) tab", glassSlider)
            assertNotNull("Glass Effect strength value badge must appear in first tab", glassValueLabel)
            assertEquals("Glass slider must be continuous (stepSize == 0)", 0f, glassSlider.stepSize, 0.001f)
            assertTrue("Glass effect should be enabled by default", glassSwitch.isChecked)
            assertTrue("Glass slider should be enabled when Glass Effect is ON", glassSlider.isEnabled)
            assertEquals(GlobalThemeTokens.DEFAULT_GLASS_EFFECT_PERCENT, glassSlider.value, 0.5f)

            // Adjust intensity slider -> updates draftResolved without recreating the Slider instance
            vm.setGlassEffectStrength(82f)
            pumpMainLooper(4)
            val glassSliderAfter = sectionContent.findViewWithTag<Slider>("slider_glass_effect_strength")
            assertTrue("Glass slider view instance must stay intact during updates", glassSlider === glassSliderAfter)
            assertEquals(82f, glassSliderAfter.value, 0.5f)
            assertEquals("82%", glassValueLabel.text.toString())
            assertTrue(vm.draftResolved.value.glass.wallpaperBlurDp > 6.0f)
            assertTrue(vm.draftResolved.value.glass.dialogBlurPx >= 22)

            // Turn off Glass Effect via switch -> disables slider, clears blur & uses opaque surfaces
            glassSwitch.performClick()
            pumpMainLooper(4)
            assertFalse(vm.draftConfig.value.global.glassEffectEnabled)
            assertFalse(vm.draftResolved.value.glass.enabled)
            assertFalse(glassSlider.isEnabled)
            assertEquals(studio.getString(R.string.theme_glass_off_label), glassValueLabel.text.toString())
            assertEquals(0f, vm.draftResolved.value.glass.wallpaperBlurDp, 0.001f)
            assertEquals(0, vm.draftResolved.value.glass.dialogBlurPx)
            assertEquals(255, vm.draftResolved.value.glass.cardFillAlpha)

            // Re-enable, set 65%, Apply, and verify persisted in ThemeRepository
            glassSwitch.performClick()
            vm.setGlassEffectStrength(65f)
            pumpMainLooper(3)
            studio.findViewById<View>(R.id.btn_apply_theme).performClick()
            pumpMainLooper(4)

            val reloaded = ThemeRepository(context).loadConfig()
            assertTrue(reloaded.global.glassEffectEnabled)
            assertEquals(65f, reloaded.global.glassEffectStrengthPercent, 0.1f)

            // Reset current section (HOME) restores Glass Effect defaults
            vm.resetCurrentSection()
            pumpMainLooper(3)
            assertTrue(vm.draftConfig.value.global.glassEffectEnabled)
            assertEquals(GlobalThemeTokens.DEFAULT_GLASS_EFFECT_PERCENT, vm.draftConfig.value.global.glassEffectStrengthPercent, 0.1f)
        } finally {
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `GlassEffectStyler applies translucent frosted fills when enabled and respects opaque override when disabled or preserveExactBg`() {
        val themedCtx = android.view.ContextThemeWrapper(context, R.style.Theme_MyApplication)
        val card = MaterialCardView(themedCtx)
        val baseResolved = ServiceLocator.themeRuntime.resolvedTheme.value

        GlassEffectStyler.styleCard(card, baseResolved)
        val glassAlpha = Color.alpha(card.cardBackgroundColor.defaultColor)
        assertTrue("Expected translucent frosted fill (< 255) when glass enabled, was $glassAlpha", glassAlpha in 120..250)

        // With preserveExactBg = true -> keeps exact opaque base color
        val exactColor = Color.parseColor("#FF1E293B")
        GlassEffectStyler.styleCard(card, baseResolved, customBg = exactColor, preserveExactBg = true)
        assertEquals(exactColor, card.cardBackgroundColor.defaultColor)

        // When glass disabled -> opaque surface
        ServiceLocator.themeRuntime.updateConfig { cfg ->
            cfg.copy(global = cfg.global.copy(glassEffectEnabled = false))
        }
        val offResolved = ServiceLocator.themeRuntime.resolvedTheme.value
        GlassEffectStyler.styleCard(card, offResolved, customBg = exactColor)
        assertEquals(255, Color.alpha(card.cardBackgroundColor.defaultColor))
    }

    @Test
    fun `custom wallpaper renders edge-to-edge full-screen behind transparent system bars and pads screen toolbars below displayCutout`() {
        val uid = "edge_to_edge_user"
        ServiceLocator.sessionManager.saveSession("tok_e2e", "ref_e2e", uid, "e2e@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)

        val src = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF1D4ED8"))
        }
        val path = AppBackgroundManager.saveBackgroundBitmapSync(
            context = context,
            bitmap = src,
            filePrefix = "app_bg_",
            recycleAfterSave = true
        )
        assertNotNull(path)

        ServiceLocator.themeRuntime.updateConfig { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    glassEffectEnabled = true,
                    glassEffectStrengthPercent = 60f,
                    wallpaper = WallpaperConfig(
                        type = AppBackgroundConfig.TYPE_IMAGE,
                        value = path!!,
                        applyToHome = true,
                        opacityPercent = 90f
                    )
                )
            )
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            pumpMainLooper(6)

            // Custom wallpaper sets transparent system bars for full-screen edge-to-edge canvas
            @Suppress("DEPRECATION")
            assertEquals(Color.TRANSPARENT, activity.window.statusBarColor)
            @Suppress("DEPRECATION")
            assertEquals(Color.TRANSPARENT, activity.window.navigationBarColor)

            // Ensure online validated network so offline banner does not consume top inset
            setNetworkOnline(true)
            pumpMainLooper(3)
            activity.findViewById<View>(R.id.layout_network_banner).visibility = View.GONE

            // Navigate to SettingsFragment and verify card translucency + top statusBar/cutout inset
            activity.supportFragmentManager.commit(allowStateLoss = true) {
                replace(R.id.fragment_container, SettingsFragment())
            }
            pumpMainLooper(5)

            val rootCoordinator = activity.findViewById<View>(R.id.root_coordinator)
            val syntheticInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 96, 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 112, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 56))
                .build()
            ViewCompat.dispatchApplyWindowInsets(rootCoordinator, syntheticInsets)
            pumpMainLooper(3)

            val toolbarSettings = activity.findViewById<View>(R.id.toolbar_settings)!!
            assertTrue(
                "Settings toolbar should receive top status+cutout padding (>= 112px), got ${toolbarSettings.paddingTop}",
                toolbarSettings.paddingTop >= 112
            )

            val cardCustomizeTheme = activity.findViewById<View>(R.id.card_customize_theme)!!
            val rowBg = cardCustomizeTheme.background as ColorDrawable
            assertTrue(
                "Settings row should receive translucent frosted glass alpha (< 255) over custom wallpaper",
                Color.alpha(rowBg.color) < 255
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `AppBlurHelper and smoother AppMotion helpers execute cleanly without errors`() {
        assertTrue(com.msi.openchat.core.performance.DevicePerformanceTier.isRobolectric())
        assertFalse(AppBlurHelper.canUseGpuRenderEffect(context))
        assertFalse(AppBlurHelper.canUseCrossWindowBlur(null))

        val iv = ImageView(context)
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.parseColor("#FF0EA5E9"))
        iv.setImageBitmap(bmp)

        AppBlurHelper.applyWallpaperBlur(iv, 5.5f)
        AppBlurHelper.applyWallpaperBlur(iv, 0f)
        AppBlurHelper.applyDialogWindowBlur(null, 16)

        val pager = ViewPager2(context)
        AppMotion.attachSmoothPagerTransformer(pager)

        val controller = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val activity = controller.get()
        try {
            pumpMainLooper(4)
            assertFalse(AppBlurHelper.canUseCrossWindowBlur(activity.window))
            AppBlurHelper.applyDialogWindowBlur(activity.window, 24)
            AppMotion.animateThemeCrossfade(activity)
            pumpMainLooper(3)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            bmp.recycle()
        }
    }

    @Test
    fun `MainActivity offline network banner eliminates duplicate top inset gap above Home toolbar`() {
        val uid = "banner_inset_user"
        ServiceLocator.sessionManager.saveSession("tok_bn", "ref_bn", uid, "banner@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            pumpMainLooper(6)

            val rootCoordinator = activity.findViewById<View>(R.id.root_coordinator)
            val networkBanner = activity.findViewById<View>(R.id.layout_network_banner)
            val appBarHome = activity.findViewById<View>(R.id.appBarHome)
            assertNotNull("HomeFragment appBarHome should be inflated", appBarHome)

            val baseAppBarTop = appBarHome.paddingTop
            val syntheticInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 88, 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 96, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .build()

            // When banner is visible, banner takes top inset (96px+) and Home toolbar gets 0 extra top inset
            networkBanner.visibility = View.VISIBLE
            ViewCompat.dispatchApplyWindowInsets(rootCoordinator, syntheticInsets)
            pumpMainLooper(3)

            assertTrue(
                "Network banner must receive top status+cutout padding (>= 96px), got ${networkBanner.paddingTop}",
                networkBanner.paddingTop >= 96
            )
            assertEquals(
                "Home app bar must NOT receive duplicate top inset when banner is visible",
                0,
                appBarHome.paddingTop - baseAppBarTop.coerceAtMost(appBarHome.paddingTop)
            )
            val withBannerTop = appBarHome.paddingTop

            // When banner is hidden, top inset restores to Home app bar
            networkBanner.visibility = View.GONE
            ViewCompat.dispatchApplyWindowInsets(rootCoordinator, syntheticInsets)
            pumpMainLooper(3)

            assertTrue(
                "Home app bar must restore top inset (>= 96px added) once banner is gone; was $withBannerTop -> ${appBarHome.paddingTop}",
                appBarHome.paddingTop >= withBannerTop + 96
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `OverflowMenuPopup renders minimal frosted menu and dispatches item click safely`() {
        val controller = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val activity = controller.get()
        try {
            pumpMainLooper(4)
            val anchor = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(48, 48)
            }
            var clicked = false
            val popup = com.msi.openchat.core.ui.OverflowMenuPopup.show(
                anchor = anchor,
                items = listOf(
                    com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                        id = 1,
                        title = "Edit",
                        iconRes = R.drawable.ic_edit_24
                    ) { clicked = true },
                    com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                        id = 2,
                        title = "Delete",
                        iconRes = R.drawable.ic_delete_24,
                        isDestructive = true,
                        dividerAbove = true
                    ) {}
                ),
                hostWindow = activity.window
            )
            assertNotNull(popup)
            assertTrue(popup!!.isShowing)
            val lp = popup.contentView.rootView?.layoutParams as? android.view.WindowManager.LayoutParams
            if (lp != null) {
                assertEquals(
                    "Overflow menu must never set full-screen FLAG_BLUR_BEHIND",
                    0,
                    lp.flags and android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                )
            }
            val itemView = popup.contentView.findViewWithTag<View>("overflow_menu_item_1")
            assertNotNull(itemView)
            itemView.performClick()
            assertTrue(clicked)
            assertFalse(popup.isShowing)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `ChatFragment 3-dot overflow menu omits AI options while keeping dedicated chat actions`() {
        val uid = "chat_menu_user"
        ServiceLocator.sessionManager.saveSession("tok_cm", "ref_cm", uid, "cm@openchat.app")
        ServiceLocator.sessionManager.setOpenChatAiEnabled(true)

        val hostController = Robolectric.buildActivity(androidx.fragment.app.FragmentActivity::class.java).setup()
        val activity = hostController.get()
        activity.setTheme(R.style.Theme_MyApplication)
        try {
            val chatFragment = com.msi.openchat.feature.chat.ChatFragment.newInstance(
                conversationId = "conv_menu_test",
                contactName = "Alice",
                contactId = "user_alice"
            )
            activity.supportFragmentManager.commit(allowStateLoss = true) {
                replace(android.R.id.content, chatFragment)
            }
            pumpMainLooper(5)

            chatFragment.requireView().findViewById<View>(R.id.btn_chat_more).performClick()
            pumpMainLooper(3)

            val popup = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).latestPopupWindow
            assertNotNull(popup)
            val content = popup!!.contentView
            assertNotNull(content.findViewWithTag<View>("overflow_menu_item_1"))
            assertNotNull(content.findViewWithTag<View>("overflow_menu_item_2"))
            assertEquals(null, content.findViewWithTag<View>("overflow_menu_item_6"))
            assertEquals(null, content.findViewWithTag<View>("overflow_menu_item_7"))
            assertEquals(null, content.findViewWithTag<View>("overflow_menu_item_8"))
            popup.dismiss()
        } finally {
            hostController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `PostLoginSyncFragment uses gear-spring Lottie with transparent cardless progress backdrop`() {
        val uid = "sync_ui_user"
        ServiceLocator.sessionManager.saveSession("tok_sync", "ref_sync", uid, "sync@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.reset()

        val hostController = Robolectric.buildActivity(androidx.fragment.app.FragmentActivity::class.java).setup()
        val activity = hostController.get()
        activity.setTheme(R.style.Theme_MyApplication)
        try {
            val syncFragment = com.msi.openchat.feature.sync.PostLoginSyncFragment.newInstance(forceRefresh = false)
            activity.supportFragmentManager.commit(allowStateLoss = true) {
                replace(android.R.id.content, syncFragment)
            }
            pumpMainLooper(5)

            val root = syncFragment.requireView()
            val gearLottie = root.findViewById<com.airbnb.lottie.LottieAnimationView>(R.id.lottieSyncGear)
            val cardLogo = root.findViewById<View>(R.id.cardSyncLogo)
            val cardProgress = root.findViewById<View>(R.id.cardSyncProgress)
            val progressBar = root.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(
                R.id.progressSyncBar
            )
            assertNotNull(gearLottie)
            assertNotNull(cardLogo)
            assertNotNull(cardProgress)
            assertNotNull(progressBar)

            assertEquals(Color.TRANSPARENT, (cardLogo.background as? ColorDrawable)?.color)
            assertEquals(Color.TRANSPARENT, (cardProgress.background as? ColorDrawable)?.color)
        } finally {
            hostController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
