package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.airbnb.lottie.LottieCompositionFactory
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.motion.MotionCatalog
import com.msi.openchat.core.motion.MotionPreferences
import com.msi.openchat.core.motion.MotionSpeed
import com.msi.openchat.core.motion.ThemeTransitionAnimator
import com.msi.openchat.core.motion.ThemeTransitionStyle
import com.msi.openchat.core.motion.TransitionPreset
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.feature.settings.MotionStudioActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionAndLottieSystemTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        MotionPreferences.resetToDefaults(context)
    }

    @Test
    fun allBundledLottieJsonResourcesDecodeCleanly() {
        assertEquals("Expected 8 bundled Lottie animations", 8, MotionCatalog.lottieItems.size)
        MotionCatalog.lottieItems.forEach { item ->
            val result = LottieCompositionFactory.fromRawResSync(context, item.rawRes)
            assertNotNull("Lottie failed for ${item.id}: ${result.exception}", result.value)
            val comp = result.value!!
            assertTrue("Duration frames must be > 0 for ${item.id}", comp.durationFrames > 0f)
            assertTrue("Layers must be non-empty for ${item.id}", comp.layers.isNotEmpty())
            assertTrue("Bounds width must be > 0 for ${item.id}", comp.bounds.width() > 0)
        }
    }

    @Test
    fun allXmlTransitionAnimationsLoadCleanly() {
        val animResIds = listOf(
            R.anim.fade_in,
            R.anim.fade_out,
            R.anim.slide_in_right,
            R.anim.slide_out_left,
            R.anim.slide_in_left,
            R.anim.slide_out_right,
            R.anim.m3_shared_axis_x_enter,
            R.anim.m3_shared_axis_x_exit,
            R.anim.m3_shared_axis_x_pop_enter,
            R.anim.m3_shared_axis_x_pop_exit,
            R.anim.depth_zoom_enter,
            R.anim.depth_zoom_exit,
            R.anim.depth_zoom_pop_enter,
            R.anim.depth_zoom_pop_exit,
            R.anim.rise_up_enter,
            R.anim.rise_up_exit,
            R.anim.rise_down_pop_enter,
            R.anim.rise_down_pop_exit,
            R.anim.theme_crossfade_in,
            R.anim.theme_crossfade_out,
            R.anim.call_enter,
            R.anim.call_exit,
            R.anim.dialog_enter,
            R.anim.dialog_exit,
            R.anim.item_fall_down
        )
        animResIds.forEach { resId ->
            val anim = AnimationUtils.loadAnimation(context, resId)
            assertNotNull("Failed to load animation resource $resId", anim)
        }
        val layoutAnim = AnimationUtils.loadLayoutAnimation(context, R.anim.layout_anim_fall_down)
        assertNotNull("Failed to load layout_anim_fall_down", layoutAnim)
    }

    @Test
    fun motionPreferencesPersistAndResetAccurately() {
        val updated = MotionPreferences.update(context) {
            it.copy(
                masterEnabled = true,
                transitionPreset = TransitionPreset.DEPTH_ZOOM,
                themeTransitionStyle = ThemeTransitionStyle.WAVE_RIPPLE,
                speed = MotionSpeed.FAST,
                layoutAnimationsEnabled = false,
                pressFeedbackEnabled = false,
                lottieEnabled = false,
                listStaggerEnabled = false
            )
        }
        assertEquals(TransitionPreset.DEPTH_ZOOM, updated.transitionPreset)
        assertEquals(ThemeTransitionStyle.WAVE_RIPPLE, updated.themeTransitionStyle)
        assertEquals(MotionSpeed.FAST, updated.speed)
        assertFalse(updated.layoutAnimationsEnabled)

        // Re-initialize from SharedPreferences to verify persistence
        MotionPreferences.initialize(context)
        val reloaded = MotionPreferences.getConfig(context)
        assertEquals(updated, reloaded)
        assertTrue(MotionPreferences.buildSettingsSummary(context).contains("Depth Zoom"))
        assertTrue(MotionPreferences.buildSettingsSummary(context).contains("Wave Ripple"))

        val reset = MotionPreferences.resetToDefaults(context)
        assertTrue(reset.masterEnabled)
        assertEquals(TransitionPreset.SHARED_AXIS, reset.transitionPreset)
        assertEquals(ThemeTransitionStyle.CIRCULAR_REVEAL, reset.themeTransitionStyle)
        assertEquals(MotionSpeed.NORMAL, reset.speed)
        assertTrue(reset.lottieEnabled)
    }

    @Test
    fun appMotionResolvesExpectedQuadsAndRespectsMasterToggle() {
        val shared = AppMotion.resolveQuadForPreset(TransitionPreset.SHARED_AXIS)
        assertEquals(R.anim.m3_shared_axis_x_enter, shared.enter)
        assertEquals(R.anim.m3_shared_axis_x_pop_exit, shared.popExit)

        val zoom = AppMotion.resolveQuadForPreset(TransitionPreset.DEPTH_ZOOM)
        assertEquals(R.anim.depth_zoom_enter, zoom.enter)

        val rise = AppMotion.resolveQuadForPreset(TransitionPreset.ELEGANT_RISE)
        assertEquals(R.anim.rise_up_enter, rise.enter)

        val fade = AppMotion.resolveQuadForPreset(TransitionPreset.CRISP_FADE)
        assertEquals(R.anim.fade_in, fade.enter)

        val reduced = AppMotion.resolveQuadForPreset(TransitionPreset.REDUCED)
        assertEquals(0, reduced.enter)
        assertEquals(0, reduced.exit)

        MotionPreferences.update(context) { it.copy(masterEnabled = false) }
        val disabledQuad = AppMotion.resolveFragmentAnimQuad(context)
        assertEquals(0, disabledQuad.enter)
        assertEquals(0, disabledQuad.popExit)
        assertTrue(MotionPreferences.buildSettingsSummary(context).contains("Reduced"))
    }

    @Test
    fun themeTransitionAnimatorExecutesActionAcrossAllStyles() {
        val controller = Robolectric.buildActivity(MotionStudioActivity::class.java).setup()
        val activity = controller.get()
        val calls = AtomicInteger(0)

        ThemeTransitionStyle.entries.forEach { style ->
            ThemeTransitionAnimator.animateThemeChange(
                activity = activity,
                anchorView = activity.findViewById(R.id.btn_preview_mode_dark),
                styleOverride = style
            ) {
                calls.incrementAndGet()
            }
        }
        assertEquals(ThemeTransitionStyle.entries.size, calls.get())
        controller.pause().stop().destroy()
    }

    @Test
    fun motionStudioActivityLaunchesAndAdaptsAcrossThemes() {
        val controller = Robolectric.buildActivity(MotionStudioActivity::class.java).setup()
        val activity = controller.get()

        assertNotNull(activity.findViewById(R.id.lottie_hero_stage))
        assertNotNull(activity.findViewById(R.id.recycler_lottie_gallery))
        assertNotNull(activity.findViewById(R.id.btn_preview_transition_replay))

        // Switch theme modes dynamically without crashing
        val runtime = ServiceLocator.themeRuntime
        val original = runtime.config.value
        runtime.applyConfig(original.copy(mode = AppThemeMode.DARK, global = original.global.copy(amoledPureBlack = true)))
        runtime.applyConfig(original.copy(mode = AppThemeMode.LIGHT, global = original.global.copy(amoledPureBlack = false)))
        runtime.applyConfig(original)

        // Trigger dual-screen preview replay safely
        activity.findViewById<View>(R.id.btn_preview_transition_replay).performClick()
        controller.pause().stop().destroy()
    }

    @Test
    fun settingsAndMotionStudioLayoutsHaveNoOverlapAt320dpAnd150PercentFont() {
        val cfg = Configuration(context.resources.configuration).apply {
            fontScale = 1.5f
            screenWidthDp = 320
            screenHeightDp = 640
        }
        val themedCtx = android.view.ContextThemeWrapper(
            context.createConfigurationContext(cfg),
            R.style.Theme_MyApplication
        )
        val widthPx = (320 * themedCtx.resources.displayMetrics.density).toInt()
        val parent = FrameLayout(themedCtx)

        val settingsView = LayoutInflater.from(themedCtx).inflate(R.layout.fragment_settings, parent, false) as android.view.ViewGroup
        settingsView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.AT_MOST)
        )
        settingsView.layout(0, 0, settingsView.measuredWidth, settingsView.measuredHeight)
        val motionCard = settingsView.findViewById<View>(R.id.card_motion_studio)
        assertNotNull("card_motion_studio must exist in fragment_settings.xml", motionCard)
        val settingsTitleRect = rectInAncestor(settingsView, settingsView.findViewById(R.id.text_motion_studio_title))
        val settingsArrowRect = rectInAncestor(settingsView, settingsView.findViewById(R.id.img_motion_studio_arrow))
        assertTrue("Settings motion title should have positive width", settingsTitleRect.width() > 0)
        assertTrue(
            "Settings motion title (${settingsTitleRect.right}) must not overlap arrow (${settingsArrowRect.left})",
            settingsTitleRect.right <= settingsArrowRect.left
        )

        val studioView = LayoutInflater.from(themedCtx).inflate(R.layout.activity_motion_studio, parent, false) as android.view.ViewGroup
        studioView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(6000, View.MeasureSpec.AT_MOST)
        )
        studioView.layout(0, 0, studioView.measuredWidth, studioView.measuredHeight)

        val pairs = listOf(
            R.id.text_toggle_master_title to R.id.switch_motion_master,
            R.id.text_toggle_layout_title to R.id.switch_motion_layout,
            R.id.text_toggle_press_title to R.id.switch_motion_press,
            R.id.text_toggle_lottie_title to R.id.switch_motion_lottie,
            R.id.text_toggle_stagger_title to R.id.switch_motion_stagger
        )
        pairs.forEach { (titleId, switchId) ->
            val tRect = rectInAncestor(studioView, studioView.findViewById(titleId))
            val sRect = rectInAncestor(studioView, studioView.findViewById(switchId))
            assertTrue("Toggle title should have positive width", tRect.width() > 0)
            assertTrue("Toggle switch should have positive width", sRect.width() > 0)
            assertTrue(
                "Toggle title (${tRect.right}) must not overlap switch (${sRect.left}) at 320dp 1.5x font scale",
                tRect.right <= sRect.left
            )
        }
    }

    private fun rectInAncestor(ancestor: android.view.ViewGroup, child: View): android.graphics.Rect {
        val rect = android.graphics.Rect(0, 0, child.width, child.height)
        ancestor.offsetDescendantRectToMyCoords(child, rect)
        return rect
    }
}
