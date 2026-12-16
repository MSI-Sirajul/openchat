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
}
