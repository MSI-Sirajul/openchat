package com.msi.openchat

import android.content.Context
import android.graphics.Color
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import androidx.test.core.app.ApplicationProvider
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieCompositionFactory
import com.example.R
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.performance.DevicePerformanceTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionAndLottieSystemTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
        DevicePerformanceTier.resetForTesting(null)
    }

    @After
    fun tearDown() {
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
        DevicePerformanceTier.resetForTesting(null)
    }

    @Test
    fun emptyStateLottieResourcesDecodeAt30Fps() {
        val keptRawResources = listOf(
            "lottie_empty_chats" to R.raw.lottie_empty_chats,
            "lottie_call_wave" to R.raw.lottie_call_wave,
            "lottie_security_shield" to R.raw.lottie_security_shield,
            "lottie_ai_sparkle" to R.raw.lottie_ai_sparkle,
            "lottie_empty_friends" to R.raw.lottie_empty_friends
        )

        keptRawResources.forEach { (name, rawRes) ->
            val result = LottieCompositionFactory.fromRawResSync(context, rawRes)
            assertNotNull("Failed to decode $name: ${result.exception}", result.value)
            val comp = result.value!!
            assertEquals("Expected 30fps for $name", 30f, comp.frameRate, 0.01f)
            assertTrue("Duration frames must be > 0 for $name", comp.durationFrames > 0f)
            assertTrue("Layers must be non-empty for $name", comp.layers.isNotEmpty())
            assertTrue("Bounds width must be > 0 for $name", comp.bounds.width() > 0)
        }
    }

    @Test
    fun removedNonEmptyLottieResourcesAreAbsent() {
        val removed = listOf(
            "lottie_openchat_pulse",
            "lottie_sync_loading",
            "lottie_theme_switch",
            "lottie_success_check"
        )
        removed.forEach { name ->
            val id = context.resources.getIdentifier(name, "raw", context.packageName)
            assertEquals("Removed raw resource '$name' must not exist", 0, id)
        }
    }

    @Test
    fun allFixedGpuTransitionAnimationsLoadCleanly() {
        val anims = listOf(
            R.anim.slide_in_right,
            R.anim.slide_out_left,
            R.anim.slide_in_left,
            R.anim.slide_out_right,
            R.anim.chat_enter,
            R.anim.chat_exit,
            R.anim.chat_pop_enter,
            R.anim.chat_pop_exit,
            R.anim.fade_in,
            R.anim.fade_out,
            R.anim.rise_up_enter,
            R.anim.rise_up_exit,
            R.anim.rise_down_pop_enter,
            R.anim.rise_down_pop_exit,
            R.anim.call_enter,
            R.anim.call_exit,
            R.anim.dialog_enter,
            R.anim.dialog_exit,
            R.anim.theme_crossfade_in,
            R.anim.theme_crossfade_out
        )
        anims.forEach { resId ->
            val anim = AnimationUtils.loadAnimation(context, resId)
            assertNotNull("Failed to load animation resource $resId", anim)
        }

        val removedAnims = listOf(
            "m3_shared_axis_x_enter",
            "depth_zoom_enter",
            "layout_anim_fall_down",
            "item_fall_down"
        )
        removedAnims.forEach { name ->
            val id = context.resources.getIdentifier(name, "anim", context.packageName)
            assertEquals("Obsolete anim '$name' must not exist", 0, id)
        }
    }

    @Test
    fun fragmentAnimQuadsMatchFixedStylesAndRespectReducedMotion() {
        val chat = AppMotion.resolveFragmentAnimQuad(context, AppMotion.FragmentStyle.CHAT_ZOOM_FADE)
        assertEquals(R.anim.chat_enter, chat.enter)
        assertEquals(R.anim.chat_exit, chat.exit)
        assertEquals(R.anim.chat_pop_enter, chat.popEnter)
        assertEquals(R.anim.chat_pop_exit, chat.popExit)

        val slide = AppMotion.resolveFragmentAnimQuad(context, AppMotion.FragmentStyle.SLIDE)
        assertEquals(R.anim.slide_in_right, slide.enter)
        assertEquals(R.anim.slide_out_left, slide.exit)
        assertEquals(R.anim.slide_in_left, slide.popEnter)
        assertEquals(R.anim.slide_out_right, slide.popExit)

        val modal = AppMotion.resolveFragmentAnimQuad(context, AppMotion.FragmentStyle.MODAL_RISE)
        assertEquals(R.anim.rise_up_enter, modal.enter)
        assertEquals(R.anim.rise_up_exit, modal.exit)
        assertEquals(R.anim.rise_down_pop_enter, modal.popEnter)
        assertEquals(R.anim.rise_down_pop_exit, modal.popExit)

        val root = AppMotion.resolveFragmentAnimQuad(context, AppMotion.FragmentStyle.ROOT_FADE)
        assertEquals(R.anim.fade_in, root.enter)
        assertEquals(R.anim.fade_out, root.exit)
        assertEquals(R.anim.fade_in, root.popEnter)
        assertEquals(R.anim.fade_out, root.popExit)

        // Reduced motion disables transition quads
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
        val reduced = AppMotion.resolveFragmentAnimQuad(context, AppMotion.FragmentStyle.CHAT_ZOOM_FADE)
        assertEquals(AppMotion.TransitionAnimQuad(0, 0, 0, 0), reduced)
    }

    @Test
    fun activityAnimQuadsMatchFixedStylesAndRespectReducedMotion() {
        val slide = AppMotion.resolveActivityAnimQuad(context, AppMotion.ActivityStyle.SLIDE)
        assertEquals(R.anim.slide_in_right, slide.enter)
        assertEquals(R.anim.slide_out_left, slide.exit)
        assertEquals(R.anim.slide_in_left, slide.popEnter)
        assertEquals(R.anim.slide_out_right, slide.popExit)

        val modal = AppMotion.resolveActivityAnimQuad(context, AppMotion.ActivityStyle.MODAL)
        assertEquals(R.anim.rise_up_enter, modal.enter)
        assertEquals(R.anim.rise_up_exit, modal.exit)
        assertEquals(R.anim.rise_down_pop_enter, modal.popEnter)
        assertEquals(R.anim.rise_down_pop_exit, modal.popExit)

        val call = AppMotion.resolveActivityAnimQuad(context, AppMotion.ActivityStyle.CALL)
        assertEquals(R.anim.call_enter, call.enter)
        assertEquals(R.anim.fade_out, call.exit)
        assertEquals(R.anim.fade_in, call.popEnter)
        assertEquals(R.anim.call_exit, call.popExit)

        val fade = AppMotion.resolveActivityAnimQuad(context, AppMotion.ActivityStyle.FADE)
        assertEquals(R.anim.theme_crossfade_in, fade.enter)
        assertEquals(R.anim.theme_crossfade_out, fade.exit)
        assertEquals(R.anim.theme_crossfade_in, fade.popEnter)
        assertEquals(R.anim.theme_crossfade_out, fade.popExit)

        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
        val reduced = AppMotion.resolveActivityAnimQuad(context, AppMotion.ActivityStyle.SLIDE)
        assertEquals(AppMotion.TransitionAnimQuad(0, 0, 0, 0), reduced)
    }

    @Test
    fun bindEmptyStateLottieStrictlyRespectsVisibilityAndReducedMotion() {
        val lottieView = LottieAnimationView(context)
        val fallbackView = View(context)

        // When visible = true and normal motion, Lottie is visible and fallback hidden
        AppMotion.bindEmptyStateLottie(
            lottieView = lottieView,
            fallbackView = fallbackView,
            rawRes = R.raw.lottie_empty_chats,
            visible = true,
            accentColor = Color.BLUE
        )
        assertEquals(View.VISIBLE, lottieView.visibility)
        assertEquals(View.GONE, fallbackView.visibility)

        // When visible = false, Lottie pauses and hides immediately
        AppMotion.bindEmptyStateLottie(
            lottieView = lottieView,
            fallbackView = fallbackView,
            rawRes = R.raw.lottie_empty_chats,
            visible = false,
            accentColor = Color.BLUE
        )
        assertEquals(View.GONE, lottieView.visibility)
        assertFalse("Hidden empty-state Lottie must not animate", lottieView.isAnimating)

        // When system reduced motion is enabled, fallback icon is shown and Lottie stays GONE
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
        AppMotion.bindEmptyStateLottie(
            lottieView = lottieView,
            fallbackView = fallbackView,
            rawRes = R.raw.lottie_empty_chats,
            visible = true,
            accentColor = Color.GREEN
        )
        assertEquals(View.GONE, lottieView.visibility)
        assertEquals(View.VISIBLE, fallbackView.visibility)

        AppMotion.pauseLottie(lottieView)
        AppMotion.releaseLottie(lottieView)
    }

    @Test
    fun devicePerformanceTierScalesCachesAndOptimizesRecyclerView() {
        val detected = DevicePerformanceTier.getTier(context)
        assertNotNull(detected)

        DevicePerformanceTier.resetForTesting(DevicePerformanceTier.Tier.LOW)
        assertTrue(DevicePerformanceTier.isLowEnd(context))
        assertTrue(DevicePerformanceTier.useRgb565(context))
        val lowCache = DevicePerformanceTier.recommendedViewCacheSize(context)
        val lowMem = DevicePerformanceTier.coilMemoryPercent(context)
        val lowDisk = DevicePerformanceTier.coilDiskCacheBytes(context)

        DevicePerformanceTier.resetForTesting(DevicePerformanceTier.Tier.STANDARD)
        assertFalse(DevicePerformanceTier.isLowEnd(context))
        val stdCache = DevicePerformanceTier.recommendedViewCacheSize(context)
        val stdMem = DevicePerformanceTier.coilMemoryPercent(context)
        val stdDisk = DevicePerformanceTier.coilDiskCacheBytes(context)

        DevicePerformanceTier.resetForTesting(DevicePerformanceTier.Tier.HIGH)
        assertFalse(DevicePerformanceTier.isLowEnd(context))
        val highCache = DevicePerformanceTier.recommendedViewCacheSize(context)
        val highMem = DevicePerformanceTier.coilMemoryPercent(context)
        val highDisk = DevicePerformanceTier.coilDiskCacheBytes(context)

        assertTrue(lowCache < stdCache && stdCache < highCache)
        assertTrue(lowMem < stdMem && stdMem < highMem)
        assertTrue(lowDisk < stdDisk && stdDisk < highDisk)

        val recyclerView = RecyclerView(context).apply {
            itemAnimator = DefaultItemAnimator()
        }
        DevicePerformanceTier.optimizeRecyclerView(recyclerView, hasFixedSize = true)
        assertTrue(recyclerView.hasFixedSize())
        assertFalse((recyclerView.itemAnimator as SimpleItemAnimator).supportsChangeAnimations)
    }

    @Test
    fun settingsRemovesMotionStudioAndStringsNeverExposeLottie() {
        val removedId = context.resources.getIdentifier("card_motion_studio", "id", context.packageName)
        assertEquals("card_motion_studio ID must be removed", 0, removedId)

        context.setTheme(R.style.Theme_MyApplication)
        val settingsView = LayoutInflater.from(context)
            .inflate(R.layout.fragment_settings, FrameLayout(context), false)
        assertNotNull(settingsView)
        if (removedId != 0) {
            assertNull(settingsView.findViewById(removedId))
        }

        // Verify zero user-facing strings mention internal library name "Lottie"
        val offenders = mutableListOf<String>()
        R.string::class.java.fields.forEach { field ->
            if (field.type == Int::class.javaPrimitiveType) {
                val resId = field.getInt(null)
                val value = try {
                    context.getString(resId)
                } catch (_: Throwable) {
                    null
                }
                if (value != null && value.contains("lottie", ignoreCase = true)) {
                    offenders.add("${field.name}=$value")
                }
            }
        }
        assertTrue(
            "User-facing strings must never expose 'Lottie': $offenders",
            offenders.isEmpty()
        )
    }
}
