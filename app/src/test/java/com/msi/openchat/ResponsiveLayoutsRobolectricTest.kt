package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import com.example.R
import org.junit.Assert.assertEquals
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
class ResponsiveLayoutsRobolectricTest {

    private lateinit var baseContext: Context

    @Before
    fun setUp() {
        baseContext = ApplicationProvider.getApplicationContext()
    }

    private fun createConfiguredContext(
        widthDp: Int,
        heightDp: Int,
        smallestWidthDp: Int = minOf(widthDp, heightDp),
        densityDpi: Int = DisplayMetrics.DENSITY_XHIGH,
        fontScale: Float = 1.0f,
        orientation: Int = if (widthDp > heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
    ): Context {
        val config = Configuration(baseContext.resources.configuration).apply {
            screenWidthDp = widthDp
            screenHeightDp = heightDp
            smallestScreenWidthDp = smallestWidthDp
            this.densityDpi = densityDpi
            this.fontScale = fontScale
            this.orientation = orientation
        }
        val localized = baseContext.createConfigurationContext(config)
        return ContextThemeWrapper(localized, R.style.Theme_MyApplication)
    }

    private fun dpToPx(ctx: Context, dp: Int): Int {
        return (dp * ctx.resources.displayMetrics.density).toInt()
    }

    private fun inflateMeasureAndLayout(
        ctx: Context,
        layoutRes: Int,
        widthDp: Int,
        heightDp: Int,
        wrapHeight: Boolean = false,
        beforeMeasure: ((View) -> Unit)? = null
    ): View {
        val root = LayoutInflater.from(ctx).inflate(layoutRes, null, false)
        beforeMeasure?.invoke(root)
        val widthPx = dpToPx(ctx, widthDp)
        val heightPx = dpToPx(ctx, heightDp)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val heightSpec = if (wrapHeight) {
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
        } else {
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        }
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        return root
    }

    private fun boundsRelativeTo(root: View, child: View): Rect {
        val rect = Rect(0, 0, child.width, child.height)
        (root as ViewGroup).offsetDescendantRectToMyCoords(child, rect)
        return rect
    }

    @Test
    fun resourceQualifiers_resolveScaledDimensAcrossWidthsAndOrientations() {
        val sw320 = createConfiguredContext(320, 533, smallestWidthDp = 320, densityDpi = DisplayMetrics.DENSITY_MEDIUM)
        val sw360 = createConfiguredContext(360, 780, smallestWidthDp = 360, densityDpi = DisplayMetrics.DENSITY_XXHIGH)
        val sw400 = createConfiguredContext(411, 891, smallestWidthDp = 400, densityDpi = DisplayMetrics.DENSITY_XXHIGH)
        val sw480 = createConfiguredContext(480, 854, smallestWidthDp = 480, densityDpi = DisplayMetrics.DENSITY_XHIGH)
        val sw600 = createConfiguredContext(600, 960, smallestWidthDp = 600, densityDpi = DisplayMetrics.DENSITY_XHIGH)
        val sw720 = createConfiguredContext(800, 1280, smallestWidthDp = 720, densityDpi = DisplayMetrics.DENSITY_XHIGH)
        val phoneLand = createConfiguredContext(780, 360, smallestWidthDp = 360, densityDpi = DisplayMetrics.DENSITY_XHIGH)
        val tabletLand = createConfiguredContext(1024, 600, smallestWidthDp = 600, densityDpi = DisplayMetrics.DENSITY_XHIGH)

        fun dimenDp(ctx: Context, id: Int): Float =
            ctx.resources.getDimension(id) / ctx.resources.displayMetrics.density

        assertTrue(
            dimenDp(sw320, R.dimen.oc_audio_call_btn_size) <
                dimenDp(sw360, R.dimen.oc_audio_call_btn_size)
        )
        assertTrue(
            dimenDp(sw360, R.dimen.oc_row_horizontal_padding) <
                dimenDp(sw600, R.dimen.oc_row_horizontal_padding)
        )
        assertTrue(
            dimenDp(sw600, R.dimen.oc_content_max_width) <=
                dimenDp(sw720, R.dimen.oc_content_max_width)
        )
        assertEquals(640f, dimenDp(sw720, R.dimen.oc_content_max_width), 0.5f)

        // Phone landscape gets compact vertical preview & wider local video box (width > height)
        val landLocalW = dimenDp(phoneLand, R.dimen.oc_video_local_preview_width)
        val landLocalH = dimenDp(phoneLand, R.dimen.oc_video_local_preview_height)
        assertTrue("Expected landscape PiP width > height", landLocalW > landLocalH)
        assertTrue(
            dimenDp(phoneLand, R.dimen.oc_theme_preview_stage_height) <
                dimenDp(sw360, R.dimen.oc_theme_preview_stage_height)
        )

        // Tablet landscape (h600dp) preserves tall theme preview stage instead of shrinking to phone landscape height
        assertEquals(
            dimenDp(sw600, R.dimen.oc_theme_preview_stage_height),
            dimenDp(tabletLand, R.dimen.oc_theme_preview_stage_height),
            0.5f
        )
        assertTrue(
            dimenDp(sw400, R.dimen.oc_chat_media_width) >=
                dimenDp(sw360, R.dimen.oc_chat_media_width)
        )
        assertTrue(
            dimenDp(sw480, R.dimen.oc_content_max_width) >=
                dimenDp(sw400, R.dimen.oc_content_max_width)
        )
    }

    @Test
    fun allPrimaryLayouts_inflateMeasureAndLayoutCleanlyAt320dpWithLargeFontScale() {
        val ctx320 = createConfiguredContext(
            widthDp = 320,
            heightDp = 533,
            smallestWidthDp = 320,
            densityDpi = DisplayMetrics.DENSITY_MEDIUM,
            fontScale = 1.5f
        )

        val fullScreenLayouts = listOf(
            R.layout.activity_main,
            R.layout.activity_login,
            R.layout.activity_signup,
            R.layout.fragment_auth,
            R.layout.fragment_app_lock,
            R.layout.fragment_post_login_sync,
            R.layout.fragment_home,
            R.layout.fragment_chats,
            R.layout.fragment_chat,
            R.layout.fragment_openchat_ai,
            R.layout.fragment_new_chat,
            R.layout.fragment_calls,
            R.layout.fragment_video_calls,
            R.layout.fragment_friends,
            R.layout.fragment_add_friend,
            R.layout.fragment_friend_requests,
            R.layout.fragment_profile,
            R.layout.fragment_settings,
            R.layout.activity_audio_call,
            R.layout.activity_video_call,
            R.layout.activity_customize_theme,
            R.layout.activity_sound_notification
        )

        fullScreenLayouts.forEach { layoutRes ->
            val view = inflateMeasureAndLayout(ctx320, layoutRes, 320, 533)
            assertTrue("Measured width should be > 0 for $layoutRes", view.measuredWidth > 0)
            assertTrue("Measured height should be > 0 for $layoutRes", view.measuredHeight > 0)
        }

        val dialogAndItemLayouts = listOf(
            R.layout.dialog_auth_status,
            R.layout.dialog_color_picker,
            R.layout.dialog_edit_profile,
            R.layout.dialog_mute_duration,
            R.layout.dialog_set_pin,
            R.layout.dialog_sound_picker,
            R.layout.dialog_vibration_pattern,
            R.layout.item_chat_conversation,
            R.layout.item_chat_message,
            R.layout.item_contact_activity,
            R.layout.item_friend,
            R.layout.item_friend_request,
            R.layout.item_openchat_ai_message,
            R.layout.item_profile_bio,
            R.layout.item_profile_email,
            R.layout.item_profile_name,
            R.layout.item_profile_status,
            R.layout.item_profile_username,
            R.layout.item_sound_option,
            R.layout.item_user_search,
            R.layout.item_vibration_option
        )

        dialogAndItemLayouts.forEach { layoutRes ->
            val view = inflateMeasureAndLayout(ctx320, layoutRes, 300, 480, wrapHeight = true)
            assertTrue("Measured width should be > 0 for $layoutRes", view.measuredWidth > 0)
            assertTrue("Measured height should be > 0 for $layoutRes", view.measuredHeight > 0)
        }
    }

    @Test
    fun settingsFragment_preventsTextSwitchAndButtonOverlapAtLargeFontScale() {
        val ctx = createConfiguredContext(320, 533, smallestWidthDp = 320, fontScale = 1.5f)
        val root = inflateMeasureAndLayout(ctx, R.layout.fragment_settings, 320, 533)

        val privacyCard = root.findViewById<View>(R.id.card_privacy_security)
        val privacyTitle = root.findViewById<View>(R.id.text_privacy_security_title)
        val privacySummary = root.findViewById<View>(R.id.text_privacy_security_summary)
        val privacyArrow = root.findViewById<View>(R.id.img_privacy_security_arrow)
        assertNotNull("Privacy & Security card must exist in Settings", privacyCard)
        assertTrue(
            "Privacy & Security title must not overlap chevron arrow",
            boundsRelativeTo(root, privacyTitle).right <= boundsRelativeTo(root, privacyArrow).left
        )
        assertTrue(
            "Privacy & Security summary must not overlap chevron arrow",
            boundsRelativeTo(root, privacySummary).right <= boundsRelativeTo(root, privacyArrow).left
        )

        val cacheTitle = root.findViewById<View>(R.id.text_settings_offline_cache_title)
        val clearBtn = root.findViewById<View>(R.id.btn_clear_cache)
        assertTrue(
            "Cache title must not overlap Clear Cache button",
            boundsRelativeTo(root, cacheTitle).right <= boundsRelativeTo(root, clearBtn).left
        )
    }

    @Test
    fun privacySecurityActivity_preventsTextSwitchOverlapAtLargeFontScale() {
        val ctx = createConfiguredContext(320, 533, smallestWidthDp = 320, fontScale = 1.5f)
        val root = inflateMeasureAndLayout(ctx, R.layout.activity_privacy_security, 320, 1600)

        val appLockTitle = root.findViewById<View>(R.id.title_app_lock)
        val appLockSwitch = root.findViewById<View>(R.id.switch_privacy_app_lock)
        assertTrue(
            "App Lock title must not overlap switch at 320dp 1.5x font scale",
            boundsRelativeTo(root, appLockTitle).right <= boundsRelativeTo(root, appLockSwitch).left
        )

        val bioTitle = root.findViewById<View>(R.id.title_biometric)
        val bioSwitch = root.findViewById<View>(R.id.switch_privacy_biometric)
        assertTrue(
            "Biometric title must not overlap switch at 320dp 1.5x font scale",
            boundsRelativeTo(root, bioTitle).right <= boundsRelativeTo(root, bioSwitch).left
        )

        val lockBgTitle = root.findViewById<View>(R.id.title_lock_background)
        val lockBgSwitch = root.findViewById<View>(R.id.switch_lock_background)
        assertTrue(
            "Lock on Background title must not overlap switch at 320dp 1.5x font scale",
            boundsRelativeTo(root, lockBgTitle).right <= boundsRelativeTo(root, lockBgSwitch).left
        )
    }

    @Test
    fun videoCallControls_fitWithin320dpCompactScreenWithoutHorizontalClipping() {
        val ctx = createConfiguredContext(320, 533, smallestWidthDp = 320, densityDpi = DisplayMetrics.DENSITY_MEDIUM)
        val density = ctx.resources.displayMetrics.density
        val btnSize = ctx.resources.getDimensionPixelSize(R.dimen.oc_video_call_btn_size)
        val endSize = ctx.resources.getDimensionPixelSize(R.dimen.oc_video_call_end_btn_size)
        val gap = ctx.resources.getDimensionPixelSize(R.dimen.oc_video_call_btn_gap)
        val root = inflateMeasureAndLayout(ctx, R.layout.fragment_call_control_bar, 320, 140) { view ->
            val active = view.findViewById<View>(R.id.layout_active_controls)
            active.setPadding((10f * density).toInt(), (12f * density).toInt(), (10f * density).toInt(), (12f * density).toInt())
            view.findViewById<View>(R.id.group_camera_toggle).visibility = View.VISIBLE
            view.findViewById<View>(R.id.group_switch_camera).visibility = View.VISIBLE
            view.findViewById<View>(R.id.text_mute_label).visibility = View.GONE
            view.findViewById<View>(R.id.text_speaker_label).visibility = View.GONE
            view.findViewById<View>(R.id.text_end_label).visibility = View.GONE
            listOf(R.id.btn_mute, R.id.btn_camera_toggle, R.id.btn_switch_camera, R.id.btn_speaker).forEach { id ->
                view.findViewById<View>(id).apply {
                    layoutParams = layoutParams.apply { width = btnSize; height = btnSize }
                }
            }
            view.findViewById<View>(R.id.btn_end_call).apply {
                layoutParams = layoutParams.apply { width = endSize; height = endSize }
            }
            listOf(R.id.group_mute, R.id.group_camera_toggle, R.id.group_switch_camera, R.id.group_speaker).forEach { id ->
                (view.findViewById<View>(id).layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = gap
            }
        }

        val controlsRow = root.findViewById<View>(R.id.layout_active_controls)
        val firstBtn = root.findViewById<View>(R.id.btn_mute)
        val lastBtn = root.findViewById<View>(R.id.btn_end_call)
        assertNotNull(controlsRow)
        assertTrue(boundsRelativeTo(root, firstBtn).left >= 0)
        assertTrue(
            "Video call buttons overflowed 320dp screen: right=${boundsRelativeTo(root, lastBtn).right}, rootWidth=${root.width}",
            boundsRelativeTo(root, lastBtn).right <= root.width
        )
    }

    @Test
    fun phoneLandscape_keepsAudioCallAndCustomizeThemeNonOverlapping() {
        val ctxLand = createConfiguredContext(780, 360, smallestWidthDp = 360, densityDpi = DisplayMetrics.DENSITY_XHIGH)

        val headerRoot = inflateMeasureAndLayout(ctxLand, R.layout.fragment_call_header, 780, 72)
        val profileRoot = inflateMeasureAndLayout(ctxLand, R.layout.fragment_call_profile, 780, 200)
        val dockRoot = inflateMeasureAndLayout(ctxLand, R.layout.fragment_call_control_bar, 780, 120)
        val topCapsule = headerRoot.findViewById<View>(R.id.layout_top_capsule)
        val avatarContainer = profileRoot.findViewById<View>(R.id.layout_avatar_container)
        assertNotNull(topCapsule)
        assertTrue(avatarContainer.measuredHeight > 0)
        assertTrue(dockRoot.measuredHeight > 0)

        val themeRoot = inflateMeasureAndLayout(ctxLand, R.layout.activity_customize_theme, 780, 360)
        val header = themeRoot.findViewById<View>(R.id.layout_customize_header)
        val tabBar = themeRoot.findViewById<View>(R.id.scroll_theme_category_tabs)
        val chipGroup = themeRoot.findViewById<View>(R.id.chip_group_theme_categories)
        val scrollSections = themeRoot.findViewById<View>(R.id.scroll_theme_sections)
        assertEquals(0, ctxLand.resources.getIdentifier("card_theme_preview", "id", ctxLand.packageName))
        assertNotNull("Expected AI-style pill ChipGroup inside category bar", chipGroup)
        assertTrue(header.bottom <= scrollSections.top)
        assertTrue(tabBar.measuredHeight > 0)
        assertTrue("Scroll section collapsed in landscape", scrollSections.measuredHeight > dpToPx(ctxLand, 60))
    }

    @Test
    fun tabletLayout_constrainsContentCardsToReadableMaxWidth() {
        val ctxTablet = createConfiguredContext(1024, 768, smallestWidthDp = 720, densityDpi = DisplayMetrics.DENSITY_XHIGH)
        val maxContentPx = ctxTablet.resources.getDimensionPixelSize(R.dimen.oc_content_max_width)
        val maxAuthPx = ctxTablet.resources.getDimensionPixelSize(R.dimen.oc_auth_max_width)

        val settingsRoot = inflateMeasureAndLayout(ctxTablet, R.layout.fragment_settings, 1024, 768)
        val profileCard = settingsRoot.findViewById<View>(R.id.card_settings_profile)
        assertTrue(
            "Settings card should be constrained to max width on tablet",
            profileCard.measuredWidth <= maxContentPx
        )

        val loginRoot = inflateMeasureAndLayout(ctxTablet, R.layout.activity_login, 1024, 768)
        val loginBtn = loginRoot.findViewById<View>(R.id.buttonLogin)
        assertTrue(
            "Auth primary button should be constrained to auth max width on tablet",
            loginBtn.measuredWidth <= maxAuthPx
        )
    }
}
