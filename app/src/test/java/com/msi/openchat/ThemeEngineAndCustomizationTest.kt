package com.msi.openchat

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.commit
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentChatBinding
import com.example.databinding.FragmentHomeBinding
import com.example.databinding.FragmentProfileBinding
import com.example.databinding.FragmentSettingsBinding
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.tabs.TabLayout
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeAdapter
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ChatThemeTokens
import com.msi.openchat.core.theme.ComponentThemeOverride
import com.msi.openchat.core.theme.GlobalThemeTokens
import com.msi.openchat.core.theme.HomeThemeTokens
import com.msi.openchat.core.theme.ProfileThemeTokens
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeAware
import com.msi.openchat.core.theme.ThemeCategory
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemeRegistry
import com.msi.openchat.core.theme.ThemeRepository
import com.msi.openchat.core.theme.ThemeResolver
import com.msi.openchat.core.theme.WallpaperConfig
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.ChatFragment
import com.msi.openchat.feature.home.HomeFragment
import com.msi.openchat.feature.notifications.SoundNotificationActivity
import com.msi.openchat.feature.profile.ProfileFragment
import com.msi.openchat.feature.security.AppLockFragment
import com.msi.openchat.feature.settings.ColorPickerDialogHelper
import com.msi.openchat.feature.settings.CustomizeThemeActivity
import com.msi.openchat.feature.settings.CustomizeThemeViewModel
import com.msi.openchat.feature.settings.PreviewMode
import com.msi.openchat.feature.settings.SettingsFragment
import com.msi.openchat.feature.settings.ThemeTokenIconResolver
import com.msi.openchat.feature.settings.WallpaperCropView
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeEngineAndCustomizationTest {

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
    fun `ThemeRepository migrates legacy preferences and persists full schema-v2 Moshi JSON`() {
        // Clear engine prefs and seed legacy preferences
        context.getSharedPreferences(ThemeRepository.ENGINE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences(ThemeRepository.LEGACY_THEME_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(ThemeRepository.KEY_LEGACY_THEME_MODE, AppThemeMode.DARK.storageKey).commit()
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("show_nav_labels", true)
            .putFloat("chat_bubble_corner_radius_dp", 22f)
            .putFloat("chat_bubble_size_scale", 1.15f)
            .putFloat("chat_bubble_transparency_percent", 35f)
            .putString("openchat_app_bg_type", AppBackgroundConfig.TYPE_PRESET)
            .putString("openchat_app_bg_value", "ocean")
            .putBoolean("openchat_app_bg_apply_home", false)
            .putFloat("openchat_app_bg_opacity_percent", 70f)
            .commit()

        val repo = ThemeRepository(context)
        val migrated = repo.loadConfig()
        assertEquals(ThemeConfig.CURRENT_SCHEMA_VERSION, migrated.schemaVersion)
        assertEquals(AppThemeMode.DARK, migrated.mode)
        assertTrue(migrated.home.showNavLabels)
        assertEquals(22f, migrated.bubbles.cornerRadiusDp, 0.01f)
        assertEquals(1.15f, migrated.bubbles.sizeScale, 0.01f)
        assertEquals(35f, migrated.bubbles.transparencyPercent, 0.01f)
        assertEquals(AppBackgroundConfig.TYPE_PRESET, migrated.global.wallpaper.type)
        assertEquals("ocean", migrated.global.wallpaper.value)
        assertFalse(migrated.global.wallpaper.applyToHome)
        assertEquals(70f, migrated.global.wallpaper.opacityPercent, 0.01f)

        // Round-trip save with custom overrides across all sections
        val richConfig = migrated.copy(
            global = migrated.global.copy(
                amoledPureBlack = true,
                primaryColor = Color.parseColor("#FF1D4ED8"),
                accentColor = Color.parseColor("#FF059669")
            ),
            home = migrated.home.copy(
                toolbarSubtitleText = "Studio",
                bottomNavSelectedIconColor = Color.parseColor("#FF9333EA"),
                bottomNavUnselectedTextColor = Color.parseColor("#FF64748B")
            ),
            chat = ChatThemeTokens(
                toolbarBackgroundColor = Color.parseColor("#FF1E293B"),
                inheritGlobalBackground = false,
                chatWallpaper = WallpaperConfig(type = AppBackgroundConfig.TYPE_SOLID, value = "#DCEBFB", applyToHome = false),
                composerSendBgColor = Color.parseColor("#FFE11D48")
            ),
            bubbles = migrated.bubbles.copy(
                cornerStyle = BubbleCornerStyle.PILL,
                horizontalPaddingDp = 18f,
                verticalPaddingDp = 10f,
                itemSpacingDp = 8f,
                maxWidthPercent = 76,
                outgoingBgColor = Color.parseColor("#FF0F766E")
            ),
            componentOverrides = mapOf(
                ThemeConfig.COMPONENT_CARD to ComponentThemeOverride(
                    backgroundColor = Color.parseColor("#FF111827"),
                    borderColor = Color.parseColor("#FF334155"),
                    cornerRadiusDp = 24f
                )
            )
        )
        repo.saveConfig(richConfig)

        val reloaded = ThemeRepository(context).loadConfig()
        assertTrue(reloaded.global.amoledPureBlack)
        assertEquals(Color.parseColor("#FF1D4ED8"), reloaded.global.primaryColor)
        assertEquals("Studio", reloaded.home.toolbarSubtitleText)
        assertEquals(Color.parseColor("#FF9333EA"), reloaded.home.bottomNavSelectedIconColor)
        assertEquals(Color.parseColor("#FF64748B"), reloaded.home.bottomNavUnselectedTextColor)
        assertFalse(reloaded.chat.inheritGlobalBackground)
        assertEquals("#DCEBFB", reloaded.chat.chatWallpaper?.value)
        assertEquals(Color.parseColor("#FFE11D48"), reloaded.chat.composerSendBgColor)
        assertEquals(BubbleCornerStyle.PILL, reloaded.bubbles.cornerStyle)
        assertEquals(18f, reloaded.bubbles.horizontalPaddingDp, 0.01f)
        assertEquals(10f, reloaded.bubbles.verticalPaddingDp, 0.01f)
        assertEquals(8f, reloaded.bubbles.itemSpacingDp, 0.01f)
        assertEquals(76, reloaded.bubbles.maxWidthPercent)
        assertEquals(24f, reloaded.componentOverrides[ThemeConfig.COMPONENT_CARD]?.cornerRadiusDp ?: 0f, 0.01f)
    }

    @Test
    fun `ThemeResolver cascades tokens across Component, Section, Global, and Light Dark AMOLED bases`() {
        val resolver = ThemeResolver()
        val globalPrimary = Color.parseColor("#FF7C3AED")
        val homeNavOverride = Color.parseColor("#FFDB2777")
        val cardOverrideBg = Color.parseColor("#FFFEF3C7")

        val cfg = ThemeConfig(
            mode = AppThemeMode.DARK,
            global = GlobalThemeTokens(
                amoledPureBlack = true,
                primaryColor = globalPrimary
            ),
            home = HomeThemeTokens(
                bottomNavSelectedIconColor = homeNavOverride
            ),
            componentOverrides = mapOf(
                ThemeConfig.COMPONENT_CARD to ComponentThemeOverride(
                    backgroundColor = cardOverrideBg,
                    cornerRadiusDp = 26f
                )
            )
        )

        val resolvedAmoled = resolver.resolve(context, cfg)
        assertTrue(resolvedAmoled.isDark)
        assertTrue(resolvedAmoled.isAmoled)
        assertEquals(ContextCompat.getColor(context, R.color.amoled_black), resolvedAmoled.global.background)
        // Global primary cascades into Home profile ring & Bubble file icon
        assertEquals(globalPrimary, resolvedAmoled.home.toolbarProfileRing)
        assertEquals(globalPrimary, resolvedAmoled.bubbles.fileIcon)
        // Explicit Home section token overrides global primary
        assertEquals(homeNavOverride, resolvedAmoled.home.bottomNavSelectedIcon)
        assertEquals(homeNavOverride, resolvedAmoled.home.bottomNavSelectedText)
        // Component override applies specifically to Card while Primary Button still derives from globalPrimary
        assertEquals(cardOverrideBg, resolvedAmoled.component(ThemeConfig.COMPONENT_CARD).backgroundColor)
        assertEquals(26f, resolvedAmoled.component(ThemeConfig.COMPONENT_CARD).cornerRadiusDp, 0.01f)
        assertEquals(globalPrimary, resolvedAmoled.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY).backgroundColor)

        // Contrast & HEX utilities
        assertTrue(ThemeResolver.isLowContrast(Color.parseColor("#FFCBD5E1"), Color.WHITE))
        assertFalse(ThemeResolver.isLowContrast(Color.BLACK, Color.WHITE))
        assertEquals(Color.WHITE, ThemeResolver.suggestReadableOnColor(Color.parseColor("#FF0F172A")))
        assertEquals("#FF1D4ED8", ThemeResolver.formatHex(Color.parseColor("#FF1D4ED8"), includeAlpha = true))
        assertEquals("#1D4ED8", ThemeResolver.formatHex(Color.parseColor("#FF1D4ED8"), includeAlpha = false))
        assertEquals(Color.parseColor("#FF1D4ED8"), ThemeResolver.parseHexOrNull("1D4ED8"))
        assertEquals(Color.parseColor("#801D4ED8"), ThemeResolver.parseHexOrNull("#801D4ED8"))
        assertNull(ThemeResolver.parseHexOrNull("not-hex"))
    }

    @Test
    fun `ThemeRuntime dispatches domain-scoped updates and synchronizes SessionManager bidirectionally`() {
        val runtime = ServiceLocator.themeRuntime
        val received = mutableListOf<Set<ThemeDomain>>()

        val observer = object : ThemeAware {
            override val themeDomains: Set<ThemeDomain> = setOf(ThemeDomain.HOME, ThemeDomain.BUBBLES)
            override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
                received.add(changedDomains)
            }
        }
        runtime.registerObserver(observer, dispatchImmediately = false)

        try {
            // Mutate only bubbles -> observer receives BUBBLES domain
            val customOutgoing = Color.parseColor("#FF0EA5E9")
            runtime.updateConfig {
                it.copy(
                    bubbles = it.bubbles.copy(
                        outgoingBgColor = customOutgoing,
                        cornerStyle = BubbleCornerStyle.UNIFORM
                    )
                )
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(received.any { ThemeDomain.BUBBLES in it })
            assertEquals(customOutgoing, runtime.resolvedTheme.value.bubbles.outgoingBg)

            // Mutate showNavLabels via ThemeRuntime -> SessionManager mirrors automatically
            runtime.updateConfig { it.copy(home = it.home.copy(showNavLabels = false)) }
            assertFalse(ServiceLocator.sessionManager.isShowNavLabelsEnabled())
            runtime.updateConfig { it.copy(home = it.home.copy(showNavLabels = true)) }
            assertTrue(ServiceLocator.sessionManager.isShowNavLabelsEnabled())

            // Reset individual token restores default
            runtime.resetIndividual("bubbles.outgoingBgColor")
            assertNull(runtime.config.value.bubbles.outgoingBgColor)

            // Reset component override
            runtime.updateConfig {
                it.copy(componentOverrides = mapOf(ThemeConfig.COMPONENT_BADGE to ComponentThemeOverride(backgroundColor = Color.MAGENTA)))
            }
            assertTrue(runtime.config.value.componentOverrides.containsKey(ThemeConfig.COMPONENT_BADGE))
            runtime.resetComponent(ThemeConfig.COMPONENT_BADGE)
            assertFalse(runtime.config.value.componentOverrides.containsKey(ThemeConfig.COMPONENT_BADGE))
        } finally {
            runtime.unregisterObserver(observer)
        }
    }

    @Test
    fun `SettingsFragment displays single Customize Theme entry with dynamic summary and launches CustomizeThemeActivity`() {
        ServiceLocator.themeRuntime.updateConfig {
            it.copy(
                mode = AppThemeMode.DARK,
                global = it.global.copy(amoledPureBlack = true, primaryColor = Color.parseColor("#FF2563EB"))
            )
        }

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        try {
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)

            val settingsFragment = SettingsFragment.newInstance()
            activity.supportFragmentManager.beginTransaction()
                .replace(container.id, settingsFragment)
                .commitNow()
            pumpMainLooper(6)

            val binding = FragmentSettingsBinding.bind(settingsFragment.requireView())
            // Duplicate legacy bubble/wallpaper/nav-label views must not exist in fragment_settings
            assertEquals(0, settingsFragment.requireView().resources.getIdentifier("slider_bubble_corner_radius", "id", context.packageName))
            assertEquals(0, settingsFragment.requireView().resources.getIdentifier("card_show_nav_labels", "id", context.packageName))
            assertEquals(0, settingsFragment.requireView().resources.getIdentifier("switch_show_nav_labels", "id", context.packageName))
            // Bottom nav labels remain enabled by default in ThemeRuntime + SessionManager (toggled in Customize Theme)
            assertTrue(ServiceLocator.sessionManager.isShowNavLabelsEnabled())
            assertTrue(ServiceLocator.themeRuntime.config.value.home.showNavLabels)

            val summary = binding.textCustomizeThemeSummary.text.toString()
            assertTrue("Expected AMOLED tag in summary, got: $summary", summary.contains("AMOLED"))
            assertTrue("Expected custom token count in summary, got: $summary", summary.contains("Customizations", ignoreCase = true))

            binding.cardCustomizeTheme.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val startedIntent = shadowOf(activity).nextStartedActivity
            assertNotNull(startedIntent)
            assertEquals(CustomizeThemeActivity::class.java.name, startedIntent.component?.className)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `CustomizeThemeActivity edits preview live, applies Home, Chat, Bubble styles to live fragments without recreate, and supports Discard & Reset All`() {
        val uid = "theme_live_user"
        val peerId = "theme_live_peer"
        val convId = "direct_${peerId}_${uid}"
        ServiceLocator.sessionManager.saveSession("tok_th", "ref_th", uid, "th@openchat.app")
        ServiceLocator.sessionManager.setNotificationSetupPrompted(true)
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)

        // Launch live MainActivity hosting HomeFragment
        val mainController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainActivity = mainController.get()
        pumpMainLooper(6)

        val homeFragment = mainActivity.supportFragmentManager.findFragmentById(R.id.fragment_container) as HomeFragment
        val homeBinding = FragmentHomeBinding.bind(homeFragment.requireView())

        // Launch CustomizeThemeActivity
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(6)
            val studioVm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val chipGroup = studio.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            assertEquals(ThemeCategory.values().size, chipGroup.childCount)
            ThemeCategory.values().forEach { cat ->
                val chip = chipGroup.getChildAt(cat.ordinal) as? Chip
                assertNotNull("Missing chip for $cat", chip)
                assertNotNull("Expected icon for chip $cat", chip!!.chipIcon)
                assertEquals(studio.getString(cat.titleRes), chip.text?.toString())
                assertTrue("Expected capsule chip corner radius", chip.chipCornerRadius >= 900f)
            }
            assertEquals(0, studio.resources.getIdentifier("card_theme_preview", "id", studio.packageName))

            // Switch chips -> updates selectedCategory & previewMode cleanly
            chipGroup.getChildAt(ThemeCategory.CHAT_BAR.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.CHAT_TITLE_BAR, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.BUBBLES.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.CHAT_BUBBLES, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.COMPOSER.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.CHAT_COMPOSER, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.PROFILE.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.PROFILE, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.AI_STUDIO.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.AI_STUDIO, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.TITLE_BAR.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.HOME_TITLE_BAR, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.BOTTOM_NAV.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.HOME_BOTTOM_NAV, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.COMPONENTS.ordinal).performClick()
            pumpMainLooper(3)
            assertEquals(PreviewMode.COMPONENT, studioVm.previewMode.value)

            chipGroup.getChildAt(ThemeCategory.HOME.ordinal).performClick()
            pumpMainLooper(2)
            assertEquals(PreviewMode.HOME_SCREEN, studioVm.previewMode.value)

            // Customize Home toolbar, bottom nav selected/unselected icon & text, Chat toolbar & composer, and PILL bubbles
            val customHomeToolbarBg = Color.parseColor("#FF0F172A")
            val customHomeTitle = Color.parseColor("#FFF8FAFC")
            val customNavSelIcon = Color.parseColor("#FF38BDF8")
            val customNavUnselIcon = Color.parseColor("#FF94A3B8")
            val customNavSelText = Color.parseColor("#FF7DD3FC")
            val customNavUnselText = Color.parseColor("#FFCBD5E1")
            val customChatToolbarBg = Color.parseColor("#FF312E81")
            val customChatSendBg = Color.parseColor("#FF10B981")

            studioVm.setShowNavLabels(true)
            studioVm.setHomeToolbarSubtitle("Workspace")
            studioVm.updateTokenColor("home.toolbarBackgroundColor", customHomeToolbarBg)
            studioVm.updateTokenColor("home.toolbarTitleColor", customHomeTitle)
            studioVm.updateTokenColor("home.bottomNavSelectedIconColor", customNavSelIcon)
            studioVm.updateTokenColor("home.bottomNavUnselectedIconColor", customNavUnselIcon)
            studioVm.updateTokenColor("home.bottomNavSelectedTextColor", customNavSelText)
            studioVm.updateTokenColor("home.bottomNavUnselectedTextColor", customNavUnselText)
            studioVm.updateTokenColor("chat.toolbarBackgroundColor", customChatToolbarBg)
            studioVm.updateTokenColor("chat.composerSendBgColor", customChatSendBg)
            studioVm.setBubbleCornerStyle(BubbleCornerStyle.PILL)
            studioVm.setBubbleHorizontalPadding(18f)
            studioVm.setBubbleVerticalPadding(11f)
            pumpMainLooper(4)

            assertTrue(studioVm.hasUnsavedChanges.value)
            // Unapplied draft must NOT mutate live HomeFragment yet
            assertNotEquals(customHomeTitle, homeBinding.textHomeAppName.currentTextColor)

            // Click Apply -> updates MainActivity / HomeFragment reactively WITHOUT recreate()
            assertFalse(mainActivity.isChangingConfigurations)
            assertFalse(mainActivity.isFinishing)
            studio.findViewById<View>(R.id.btn_apply_theme).performClick()
            pumpMainLooper(6)

            assertFalse(studioVm.hasUnsavedChanges.value)
            assertEquals(customHomeTitle, homeBinding.textHomeAppName.currentTextColor)
            assertEquals("Workspace", homeBinding.textHomeSubtitle.text.toString())
            assertEquals(View.VISIBLE, homeBinding.textHomeSubtitle.visibility)
            val appBarLayer = homeBinding.appBarHome.background as LayerDrawable
            assertEquals(customHomeToolbarBg, (appBarLayer.getDrawable(1) as ColorDrawable).color)
            assertEquals(
                customNavSelIcon,
                homeBinding.homeBottomNavigation.itemIconTintList?.getColorForState(intArrayOf(android.R.attr.state_checked), 0)
            )
            assertEquals(
                customNavUnselIcon,
                homeBinding.homeBottomNavigation.itemIconTintList?.defaultColor
            )
            assertEquals(
                customNavSelText,
                homeBinding.homeBottomNavigation.itemTextColor?.getColorForState(intArrayOf(android.R.attr.state_checked), 0)
            )
            assertEquals(
                customNavUnselText,
                homeBinding.homeBottomNavigation.itemTextColor?.defaultColor
            )

            // Verify ChatFragment picks up customized toolbar, send button, and PILL bubble style
            mainActivity.navigateToChat(convId, "Peer Theme", peerId)
            pumpMainLooper(6)
            val chatFragment = mainActivity.supportFragmentManager.findFragmentById(R.id.fragment_container) as ChatFragment
            val chatBinding = FragmentChatBinding.bind(chatFragment.requireView())
            assertEquals(customChatToolbarBg, (chatBinding.toolbarChat.background as ColorDrawable).color)
            assertEquals(customChatSendBg, (chatBinding.btnChatSendOrMic.background as GradientDrawable).color?.defaultColor)

            // Check BubbleThemeAdapter PILL radii
            val bubbleAdapter = ChatMessageAdapter(
                currentUserId = uid,
                isDark = false,
                onPlayVoice = {},
                onResolveUrl = { _, _ -> }
            )
            bubbleAdapter.updateResolvedBubbleTheme(ServiceLocator.themeRuntime.resolvedTheme.value.bubbles)
            bubbleAdapter.submitList(
                listOf(Message(id = "pill_1", conversationId = convId, senderId = uid, content = "Pill", createdAt = Instant.now().toString()))
            )
            pumpMainLooper(3)
            val holder = bubbleAdapter.onCreateViewHolder(LinearLayout(context), 0)
            bubbleAdapter.onBindViewHolder(holder, 0)
            val pillBg = holder.itemView.findViewById<LinearLayout>(R.id.layoutBubbleContainer).background as GradientDrawable
            val expectedPillPx = 22f * context.resources.displayMetrics.density
            assertArrayEquals(FloatArray(8) { expectedPillPx }, pillBg.cornerRadii, 0.5f)

            // Unsaved changes back-press shows prompt and supports Discard
            studioVm.updateTokenColor("home.toolbarTitleColor", Color.RED)
            assertTrue(studioVm.hasUnsavedChanges.value)
            studio.onBackPressedDispatcher.onBackPressed()
            pumpMainLooper(3)
            val unsavedDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            unsavedDialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick() // Discard
            pumpMainLooper(3)
            assertFalse(studioVm.hasUnsavedChanges.value)
            assertTrue(studio.isFinishing)
        } finally {
            studioController.pause().stop().destroy()
            mainController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `ColorPickerDialogHelper parses HEX, warns on low contrast, and invokes selected or reset callbacks`() {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        try {
            var pickedColor: Int? = null
            var wasReset = false

            ColorPickerDialogHelper.show(
                context = activity,
                title = "Test Token",
                initialColor = Color.parseColor("#FF2563EB"),
                supportsAlpha = true,
                contrastPartnerColor = Color.WHITE,
                showReset = true,
                previewMode = PreviewMode.CHAT_BUBBLES,
                previewMutator = { cfg, color ->
                    cfg.copy(bubbles = cfg.bubbles.copy(outgoingBgColor = color))
                },
                onColorSelected = { pickedColor = it },
                onReset = { wasReset = true }
            )
            shadowOf(Looper.getMainLooper()).idle()

            val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            val container = dialog.findViewById<LinearLayout>(R.id.layout_color_picker_container)!!
            val hexInput = dialog.findViewById<EditText>(R.id.et_color_hex)!!
            val hexTil = dialog.findViewById<View>(R.id.til_color_hex)!!
            val colorSpectrumPanel = dialog.findViewById<View>(R.id.layout_picker_spectrum_panel)!!
            val previewStage = dialog.findViewById<View>(R.id.include_dialog_preview_stage)!!
            val previewBubbleOut = dialog.findViewById<View>(R.id.preview_bubble_outgoing)!!
            val contrastText = dialog.findViewById<TextView>(R.id.text_color_contrast_status)!!
            val alphaRow = dialog.findViewById<View>(R.id.layout_color_alpha_row)!!
            val alphaSlider = dialog.findViewById<Slider>(R.id.slider_color_alpha)!!
            assertEquals(View.VISIBLE, alphaRow.visibility)
            assertNotNull(alphaSlider)
            assertEquals(View.VISIBLE, previewStage.visibility)
            assertEquals(View.VISIBLE, dialog.findViewById<View>(R.id.layout_preview_chat)!!.visibility)
            // Verify Live Preview sits BELOW color importer and HEX importer
            assertTrue(container.indexOfChild(previewStage) > container.indexOfChild(colorSpectrumPanel))
            assertTrue(container.indexOfChild(previewStage) > container.indexOfChild(hexTil))

            // Set near-white color against WHITE contrast partner -> triggers Low Contrast warning & updates live preview
            hexInput.setText("#FFF8FAFC")
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(contrastText.text.toString().contains("Low", ignoreCase = true))
            val lowColorBg = previewBubbleOut.background as GradientDrawable
            assertEquals(Color.parseColor("#FFF8FAFC"), lowColorBg.color?.defaultColor)

            // Set strong dark indigo color -> passes WCAG contrast, updates live preview, returns exact color on Save
            hexInput.setText("#FF1E3A8A")
            shadowOf(Looper.getMainLooper()).idle()
            val indigoBg = previewBubbleOut.background as GradientDrawable
            assertEquals(Color.parseColor("#FF1E3A8A"), indigoBg.color?.defaultColor)
            assertEquals(activity.getString(R.string.color_picker_apply), dialog.getButton(DialogInterface.BUTTON_POSITIVE).text.toString())
            assertEquals(activity.getString(R.string.common_cancel), dialog.getButton(DialogInterface.BUTTON_NEGATIVE).text.toString())
            assertEquals(activity.getString(R.string.color_picker_reset), dialog.getButton(DialogInterface.BUTTON_NEUTRAL).text.toString())
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Color.parseColor("#FF1E3A8A"), pickedColor)

            // Neutral reset button invokes reset callback
            ColorPickerDialogHelper.show(
                context = activity,
                title = "Test Token Reset",
                initialColor = Color.BLUE,
                supportsAlpha = false,
                contrastPartnerColor = null,
                showReset = true,
                onColorSelected = {},
                onReset = { wasReset = true }
            )
            shadowOf(Looper.getMainLooper()).idle()
            val resetDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            resetDialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(wasReset)

            // Verify AOSP spectrum/hue views and Spectrum <-> RGB mode toggle
            ColorPickerDialogHelper.show(
                context = activity,
                title = "AOSP Picker",
                initialColor = Color.parseColor("#FF2563EB"),
                supportsAlpha = false,
                contrastPartnerColor = Color.WHITE,
                showReset = false,
                onColorSelected = {},
                onReset = null
            )
            shadowOf(Looper.getMainLooper()).idle()
            val aospDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            val spectrumPanel = aospDialog.findViewById<View>(R.id.layout_picker_spectrum_panel)!!
            val rgbPanel = aospDialog.findViewById<View>(R.id.layout_picker_rgb_panel)!!
            val spectrumBtn = aospDialog.findViewById<View>(R.id.btn_picker_mode_spectrum)!!
            val rgbBtn = aospDialog.findViewById<View>(R.id.btn_picker_mode_rgb)!!
            val spectrumView = aospDialog.findViewById<View>(R.id.view_aosp_color_spectrum)!!
            val hueView = aospDialog.findViewById<View>(R.id.view_aosp_hue_bar)!!
            assertNotNull(spectrumView)
            assertNotNull(hueView)
            assertEquals(View.VISIBLE, spectrumPanel.visibility)
            assertEquals(View.GONE, rgbPanel.visibility)

            rgbBtn.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.GONE, spectrumPanel.visibility)
            assertEquals(View.VISIBLE, rgbPanel.visibility)

            spectrumBtn.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.VISIBLE, spectrumPanel.visibility)
            assertEquals(View.GONE, rgbPanel.visibility)
            aospDialog.dismiss()
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `AMOLED Pure Black checkbox is shown only in Dark or System-Dark mode and theme mode uses icon buttons`() {
        val resolver = ThemeResolver()
        val lightOsCtx = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
            }
        )
        val darkOsCtx = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
        )

        // SYSTEM preserves amoledPureBlack preference, activating isAmoled only when OS is in night mode
        val rawSystem = ThemeConfig(
            mode = AppThemeMode.SYSTEM,
            global = GlobalThemeTokens(amoledPureBlack = true)
        )
        assertTrue(rawSystem.normalized().global.amoledPureBlack)
        assertFalse(resolver.resolve(lightOsCtx, rawSystem).isAmoled)
        assertTrue(resolver.resolve(darkOsCtx, rawSystem).isAmoled)

        // LIGHT strictly strips amoledPureBlack
        val rawLight = ThemeConfig(
            mode = AppThemeMode.LIGHT,
            global = GlobalThemeTokens(amoledPureBlack = true)
        )
        assertFalse(rawLight.normalized().global.amoledPureBlack)
        assertFalse(resolver.resolve(darkOsCtx, rawLight).isAmoled)

        // DARK supports amoledPureBlack regardless of OS night mode
        val rawDark = ThemeConfig(
            mode = AppThemeMode.DARK,
            global = GlobalThemeTokens(amoledPureBlack = true)
        )
        assertTrue(rawDark.normalized().global.amoledPureBlack)
        assertTrue(resolver.resolve(lightOsCtx, rawDark).isAmoled)

        // Launch CustomizeThemeActivity and verify icon-based mode buttons & conditional AMOLED checkbox
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val sectionContent = studio.findViewById<LinearLayout>(R.id.layout_theme_section_content)

            // Verify compact Material 3 pill-shaped segmented control (System, Light, Dark)
            val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST)
            studio.window.decorView.measure(widthSpec, heightSpec)
            studio.window.decorView.layout(0, 0, 1080, studio.window.decorView.measuredHeight)

            val pillTrack = sectionContent.findViewWithTag<View>("container_theme_mode_pill")
            val pillIndicator = sectionContent.findViewWithTag<View>("indicator_theme_mode_pill")
            assertNotNull("Expected compact pill track", pillTrack)
            assertNotNull("Expected sliding active indicator", pillIndicator)
            assertTrue("Pill track must be wider than it is tall", pillTrack.measuredWidth > pillTrack.measuredHeight)

            AppThemeMode.values().forEach { mode ->
                val tile = sectionContent.findViewWithTag<MaterialCardView>("btn_theme_mode_${mode.storageKey}")
                val icon = sectionContent.findViewWithTag<ImageView>("icon_theme_mode_${mode.storageKey}")
                val label = sectionContent.findViewWithTag<TextView>("label_theme_mode_${mode.storageKey}")
                assertNotNull("Expected pill mode segment for $mode", tile)
                assertNotNull("Mode segment should have an icon", icon?.drawable)
                assertFalse("Mode segment needs visible label", label?.text.isNullOrBlank())
                assertFalse("Mode segment needs contentDescription", tile.contentDescription.isNullOrBlank())
                assertTrue("Mode segment should have positive measured width", tile.measuredWidth > 0)
                assertTrue("Mode segment should be compact pill proportion (width > height)", tile.measuredWidth > tile.measuredHeight)
            }

            // Force Light OS context in SYSTEM mode -> AMOLED dropdown checkbox must be GONE
            vm.refreshPreviewResolution(lightOsCtx)
            pumpMainLooper(3)
            val amoledDropdown = sectionContent.findViewWithTag<View>("container_amoled_dropdown")
            val amoledCheckBox = sectionContent.findViewWithTag<MaterialCheckBox>("checkbox_amoled_pure_black")
            assertNotNull(amoledDropdown)
            assertNotNull(amoledCheckBox)
            assertEquals(View.GONE, amoledDropdown.visibility)
            assertFalse(amoledCheckBox.isChecked)

            // Attempting to enable AMOLED in SYSTEM+Light OS must stay false
            vm.setAmoledPureBlack(true)
            pumpMainLooper(2)
            assertFalse(vm.draftConfig.value.global.amoledPureBlack)

            // Switch to Dark OS context while still in SYSTEM mode -> AMOLED dropdown checkbox becomes VISIBLE
            vm.refreshPreviewResolution(darkOsCtx)
            pumpMainLooper(3)
            assertEquals(View.VISIBLE, amoledDropdown.visibility)
            assertTrue(amoledCheckBox.isEnabled)
            amoledCheckBox.performClick()
            pumpMainLooper(3)
            assertTrue(vm.draftConfig.value.global.amoledPureBlack)
            assertTrue(vm.draftResolved.value.isAmoled)

            // Add custom color, then switch to DARK -> custom colors reset, AMOLED checkbox stays VISIBLE
            vm.updateTokenColor("global.primaryColor", Color.RED)
            vm.updateTokenColor("bubbles.outgoingBgColor", Color.MAGENTA)
            assertEquals(Color.RED, vm.draftConfig.value.global.primaryColor)

            vm.setThemeMode(AppThemeMode.DARK)
            pumpMainLooper(4)
            assertNull(vm.draftConfig.value.global.primaryColor)
            assertNull(vm.draftConfig.value.bubbles.outgoingBgColor)
            assertEquals(View.VISIBLE, amoledDropdown.visibility)
            assertTrue(amoledCheckBox.isEnabled)
            assertFalse(amoledCheckBox.isChecked)

            // Enable AMOLED in DARK mode, add color, then switch to LIGHT -> AMOLED hidden/unchecked & colors reset
            vm.setAmoledPureBlack(true)
            vm.updateTokenColor("global.surfaceColor", Color.DKGRAY)
            pumpMainLooper(3)
            assertTrue(vm.draftConfig.value.global.amoledPureBlack)

            vm.setThemeMode(AppThemeMode.LIGHT)
            pumpMainLooper(4)
            assertFalse(vm.draftConfig.value.global.amoledPureBlack)
            assertNull(vm.draftConfig.value.global.surfaceColor)
            assertEquals(View.GONE, amoledDropdown.visibility)
            assertFalse(amoledCheckBox.isChecked)
        } finally {
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `CustomizeThemeActivity keeps Slider instances intact during value updates and updates preview bubble geometry`() {
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val chipGroup = studio.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            chipGroup.getChildAt(ThemeCategory.BUBBLES.ordinal).performClick()
            pumpMainLooper(4)

            val sectionContent = studio.findViewById<LinearLayout>(R.id.layout_theme_section_content)
            val slidersBefore = findViewsOfType(sectionContent, Slider::class.java)
            assertTrue("Expected 7 bubble sliders, got ${slidersBefore.size}", slidersBefore.size >= 7)

            val cornerSlider = slidersBefore[0]
            val spacingSlider = slidersBefore[5]
            val maxWidthSlider = slidersBefore[6]

            slidersBefore.forEach { slider ->
                assertEquals("All theme sliders must be smooth continuous (stepSize == 0)", 0f, slider.stepSize, 0.001f)
            }

            // Mutate slider-backed properties -> must update in-place in smooth percent space without recreating Slider instances
            vm.setBubbleCornerRadius(24f)
            vm.setBubbleItemSpacing(12f)
            vm.setBubbleMaxWidthPercent(64)
            pumpMainLooper(4)

            val slidersAfter = findViewsOfType(sectionContent, Slider::class.java)
            assertEquals(slidersBefore.size, slidersAfter.size)
            assertTrue("Slider instance must remain identical during drag/updates", cornerSlider === slidersAfter[0])
            assertTrue(spacingSlider === slidersAfter[5])
            assertTrue(maxWidthSlider === slidersAfter[6])
            val expectedCornerPct = ((24f - com.msi.openchat.core.security.SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP) /
                (com.msi.openchat.core.security.SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP - com.msi.openchat.core.security.SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP)) * 100f
            val expectedSpacingPct = ((12f - BubbleThemeTokens.MIN_ITEM_SPACING_DP) /
                (BubbleThemeTokens.MAX_ITEM_SPACING_DP - BubbleThemeTokens.MIN_ITEM_SPACING_DP)) * 100f
            assertEquals(expectedCornerPct, cornerSlider.value, 0.05f)
            assertEquals(expectedSpacingPct, spacingSlider.value, 0.05f)
            assertEquals(64f, maxWidthSlider.value, 0.05f)

            // Open a bubble color dialog and verify the in-dialog preview renders updated bubble geometry
            val outSwatch = sectionContent.findViewWithTag<View>("swatch_token:bubbles.outgoingBgColor")!!
            (outSwatch.parent as View).performClick()
            pumpMainLooper(4)
            val bubbleDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            val outBubble = bubbleDialog.findViewById<View>(R.id.preview_bubble_outgoing)!!
            val outLp = outBubble.layoutParams as LinearLayout.LayoutParams
            assertTrue("Outgoing bubble topMargin should reflect itemSpacing", outLp.topMargin > 0)
            assertTrue("Outgoing bubble marginStart should reflect narrower maxWidth", outLp.marginStart > 0)
            bubbleDialog.dismiss()
        } finally {
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `CustomizeThemeActivity toolbar handles displayCutout insets, removes inline preview, and dialog switches all 8 stages`() {
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val root = studio.findViewById<View>(R.id.customize_theme_root)
            val header = studio.findViewById<View>(R.id.layout_customize_header)
            val toolbar = studio.findViewById<MaterialToolbar>(R.id.toolbar_customize_theme)
            val scrollView = studio.findViewById<View>(R.id.scroll_theme_sections)
            val resetBtnInToolbar = toolbar.findViewById<MaterialButton>(R.id.btn_reset_all_theme)
            val saveBtnInToolbar = toolbar.findViewById<MaterialButton>(R.id.btn_apply_theme)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]

            assertEquals("Inline preview must be removed from CustomizeThemeActivity", 0, studio.resources.getIdentifier("card_theme_preview", "id", studio.packageName))
            assertNotNull("Reset button must live inside top toolbar", resetBtnInToolbar)
            assertNotNull("Save button must live inside top toolbar beside Reset", saveBtnInToolbar)
            assertNotNull("Reset button must have an icon", resetBtnInToolbar.icon)
            assertNotNull("Save button must have an icon", saveBtnInToolbar.icon)

            val baseToolbarPx = studio.resources.getDimensionPixelSize(R.dimen.oc_toolbar_height)
            assertEquals(baseToolbarPx, toolbar.layoutParams.height)
            val syntheticInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 120, 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 120, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 64))
                .build()
            ViewCompat.dispatchApplyWindowInsets(root, syntheticInsets)
            pumpMainLooper(3)

            assertEquals(120, header.paddingTop)
            assertEquals(0, toolbar.paddingTop)
            assertTrue("Expected scrollView paddingBottom >= 64, got ${scrollView.paddingBottom}", scrollView.paddingBottom >= 64)
            assertEquals(PreviewMode.HOME_SCREEN, vm.previewMode.value)

            // Verify all 8 preview stages activate exclusively inside ColorPickerDialogHelper
            val stagePairs = listOf(
                PreviewMode.HOME_TITLE_BAR to R.id.layout_preview_home_title_bar,
                PreviewMode.HOME_BOTTOM_NAV to R.id.layout_preview_home_bottom_nav,
                PreviewMode.HOME_SCREEN to R.id.layout_preview_home,
                PreviewMode.CHAT_TITLE_BAR to R.id.layout_preview_chat_title_bar,
                PreviewMode.CHAT_BUBBLES to R.id.layout_preview_chat,
                PreviewMode.CHAT_COMPOSER to R.id.layout_preview_chat_composer,
                PreviewMode.PROFILE to R.id.layout_preview_profile,
                PreviewMode.COMPONENT to R.id.layout_preview_component
            )
            val allStageIds = stagePairs.map { it.second }

            stagePairs.forEach { (expectedMode, activeStageId) ->
                ColorPickerDialogHelper.show(
                    context = studio,
                    title = expectedMode.name,
                    initialColor = Color.BLUE,
                    previewMode = expectedMode,
                    previewConfig = vm.draftConfig.value,
                    componentId = ThemeConfig.COMPONENT_CARD,
                    onColorSelected = {}
                )
                pumpMainLooper(2)
                val dlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
                allStageIds.forEach { stageId ->
                    val expectedVis = if (stageId == activeStageId) View.VISIBLE else View.GONE
                    assertEquals("Stage mismatch for $expectedMode", expectedVis, dlg.findViewById<View>(stageId)!!.visibility)
                }
                dlg.dismiss()
                pumpMainLooper(1)
            }
        } finally {
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `Profile theme tokens persist, render in Profile preview and live ProfileFragment, and reset cleanly`() {
        val uid = "profile_theme_user"
        ServiceLocator.sessionManager.saveSession("tok_pr", "ref_pr", uid, "pr@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val customScreenBg = Color.parseColor("#FF0B1120")
        val customWave = Color.parseColor("#FF1D4ED8")
        val customCardBg = Color.parseColor("#FF1E293B")
        val customCardStroke = Color.parseColor("#FF334155")
        val customBtnBg = Color.parseColor("#FF10B981")
        val customBtnText = Color.parseColor("#FF052E16")
        val customName = Color.parseColor("#FFF8FAFC")

        // 1. Repository round-trip persistence for ProfileThemeTokens
        val repo = ThemeRepository(context)
        val savedCfg = ThemeConfig(
            profile = ProfileThemeTokens(
                screenBgColor = customScreenBg,
                headerWaveColor = customWave,
                nameTextColor = customName,
                cardBgColor = customCardBg,
                cardStrokeColor = customCardStroke,
                actionButtonBgColor = customBtnBg,
                actionButtonTextColor = customBtnText,
                showHeaderWave = false,
                cardCornerRadiusDp = 28f
            )
        )
        repo.saveConfig(savedCfg)
        val reloaded = ThemeRepository(context).loadConfig()
        assertFalse(reloaded.profile.showHeaderWave)
        assertEquals(28f, reloaded.profile.cardCornerRadiusDp, 0.01f)
        assertEquals(customScreenBg, reloaded.profile.screenBgColor)
        assertEquals(customCardBg, reloaded.profile.cardBgColor)
        assertEquals(customBtnBg, reloaded.profile.actionButtonBgColor)

        val resolvedProfile = ThemeResolver().resolve(context, reloaded).profile
        assertFalse(resolvedProfile.showHeaderWave)
        assertEquals(customScreenBg, resolvedProfile.statusBarColor)
        assertEquals(customBtnBg, resolvedProfile.actionButtonBg)
        assertEquals(customBtnText, resolvedProfile.actionButtonText)

        // 2. CustomizeThemeActivity Profile tab edits live preview and applies to live ProfileFragment
        ServiceLocator.themeRuntime.resetAll()
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val chipGroup = studio.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            chipGroup.getChildAt(ThemeCategory.PROFILE.ordinal).performClick()
            pumpMainLooper(4)
            assertEquals(PreviewMode.PROFILE, vm.previewMode.value)

            vm.setProfileShowHeaderWave(false)
            vm.setProfileCardCornerRadius(28f)
            vm.updateTokenColor("profile.screenBgColor", customScreenBg)
            vm.updateTokenColor("profile.cardBgColor", customCardBg)
            vm.updateTokenColor("profile.actionButtonBgColor", customBtnBg)
            vm.updateTokenColor("profile.actionButtonTextColor", customBtnText)
            vm.updateTokenColor("profile.nameTextColor", customName)
            pumpMainLooper(4)

            val sectionContent = studio.findViewById<View>(R.id.layout_theme_section_content)
            val profileBgSwatch = sectionContent.findViewWithTag<View>("swatch_token:profile.screenBgColor")!!
            (profileBgSwatch.parent as View).performClick()
            pumpMainLooper(4)
            val profileDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            val previewStage = profileDialog.findViewById<View>(R.id.layout_preview_profile)!!
            val previewWave = profileDialog.findViewById<View>(R.id.preview_profile_wave)!!
            val previewCard = profileDialog.findViewById<View>(R.id.preview_profile_card)!!
            val previewActionText = profileDialog.findViewById<TextView>(R.id.preview_profile_action_text)!!
            assertEquals(customScreenBg, (previewStage.background as ColorDrawable).color)
            assertEquals(View.GONE, previewWave.visibility)
            assertEquals(customCardBg, (previewCard.background as ColorDrawable).color)
            assertEquals(customBtnText, previewActionText.currentTextColor)
            profileDialog.dismiss()
            pumpMainLooper(2)

            // Apply and verify live ProfileFragment consumes ResolvedProfileTheme
            studio.findViewById<View>(R.id.btn_apply_theme).performClick()
            pumpMainLooper(5)

            val hostController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val host = hostController.get()
            try {
                val container = FrameLayout(host).apply { id = View.generateViewId() }
                host.setContentView(container)
                val profileFragment = ProfileFragment.newInstance(uid)
                host.supportFragmentManager.beginTransaction()
                    .replace(container.id, profileFragment)
                    .commitNow()
                pumpMainLooper(6)

                val pBinding = FragmentProfileBinding.bind(profileFragment.requireView())
                assertEquals(customScreenBg, (pBinding.root.background as ColorDrawable).color)
                assertEquals(View.GONE, pBinding.imgProfileHeaderWave.visibility)
                assertEquals(Color.TRANSPARENT, (pBinding.profileDetailsCard.background as ColorDrawable).color)
                assertEquals(28f, vm.draftResolved.value.profile.cardCornerRadiusDp, 0.01f)
                assertEquals(customBtnBg, (pBinding.btnEditProfile.background as GradientDrawable).color?.defaultColor)
                assertEquals(customBtnText, pBinding.btnEditProfile.currentTextColor)
            } finally {
                hostController.pause().stop().destroy()
            }

            // Section reset restores wave + default radius
            vm.resetCurrentSection()
            pumpMainLooper(4)
            assertTrue(vm.draftConfig.value.profile.showHeaderWave)
            assertEquals(ProfileThemeTokens.DEFAULT_CARD_CORNER_RADIUS_DP, vm.draftConfig.value.profile.cardCornerRadiusDp, 0.01f)
            assertTrue(vm.draftResolved.value.profile.showHeaderWave)
        } finally {
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `CustomizeThemeActivity toolbar save adapts across themes and every customization row renders token icon`() {
        // Every registered color token has an explicit representative icon mapping
        ThemeRegistry.colorTokens.forEach { token ->
            val spec = ThemeTokenIconResolver.forToken(token.id)
            assertNotNull("Drawable missing for ${token.id}", ContextCompat.getDrawable(context, spec.iconRes))
            if (token.id != "global.primaryColor") {
                assertNotEquals(
                    "Token ${token.id} fell back to generic ic_palette_24",
                    R.drawable.ic_palette_24,
                    spec.iconRes
                )
            }
        }
        ThemeRegistry.componentSpecs.forEach { comp ->
            val iconRes = ThemeTokenIconResolver.forComponentChip(comp.id)
            assertNotNull("Chip drawable missing for ${comp.id}", ContextCompat.getDrawable(context, iconRes))
            assertNotEquals(
                "Component ${comp.id} fell back to generic ic_palette_24",
                R.drawable.ic_palette_24,
                iconRes
            )
        }

        ServiceLocator.themeRuntime.resetAll()
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val toolbar = studio.findViewById<MaterialToolbar>(R.id.toolbar_customize_theme)
            val saveBtn = toolbar.findViewById<MaterialButton>(R.id.btn_apply_theme)

            // Saved state starts as tonal outlined pill
            assertTrue("Saved state save button should have visible stroke", saveBtn.strokeWidth > 0)
            val savedLightOrSystemBg = saveBtn.backgroundTintList?.defaultColor

            // Switch to Light (unsaved) -> filled primary pill with no stroke
            vm.setThemeMode(AppThemeMode.LIGHT)
            pumpMainLooper(3)
            assertEquals("Unsaved state save button should be filled without stroke", 0, saveBtn.strokeWidth)
            val unsavedLightBg = saveBtn.backgroundTintList?.defaultColor
            assertNotEquals(savedLightOrSystemBg, unsavedLightBg)

            // Apply Light, capture saved tonal background
            saveBtn.performClick()
            pumpMainLooper(3)
            assertTrue(saveBtn.strokeWidth > 0)
            val savedLightBg = saveBtn.backgroundTintList?.defaultColor
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()

            // Switch to Dark mode and launch a fresh CustomizeThemeActivity (night-mode changes recreate activities)
            ServiceLocator.themeRuntime.applyConfig(ThemeConfig(mode = AppThemeMode.DARK))
            val darkController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
            val darkStudio = darkController.get()
            try {
                pumpMainLooper(5)
                val darkVm = ViewModelProvider(darkStudio)[CustomizeThemeViewModel::class.java]
                val darkToolbar = darkStudio.findViewById<MaterialToolbar>(R.id.toolbar_customize_theme)
                val darkSaveBtn = darkToolbar.findViewById<MaterialButton>(R.id.btn_apply_theme)
                val darkTabs = darkStudio.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
                val darkSectionContent = darkStudio.findViewById<View>(R.id.layout_theme_section_content)

                assertTrue(darkSaveBtn.strokeWidth > 0)
                val savedDarkBg = darkSaveBtn.backgroundTintList?.defaultColor
                assertNotEquals("Saved toolbar save button should adapt between Light and Dark", savedLightBg, savedDarkBg)

                // Toggle AMOLED Pure Black within Dark mode (no night-mode recreation)
                darkVm.setAmoledPureBlack(true)
                pumpMainLooper(3)
                assertEquals("Unsaved AMOLED change should fill save button", 0, darkSaveBtn.strokeWidth)
                darkSaveBtn.performClick()
                pumpMainLooper(3)
                assertTrue("Saved AMOLED state should restore tonal stroke", darkSaveBtn.strokeWidth > 0)
                val savedAmoledBg = darkSaveBtn.backgroundTintList?.defaultColor
                assertNotEquals("Saved toolbar save button should adapt for AMOLED black", savedDarkBg, savedAmoledBg)
                assertEquals(darkVm.draftResolved.value.global.surfaceVariant, savedAmoledBg)

                // Verify every color token row in every category renders badge + icon drawable + swatch dot
                listOf(
                    ThemeCategory.HOME,
                    ThemeCategory.TITLE_BAR,
                    ThemeCategory.BOTTOM_NAV,
                    ThemeCategory.CHAT_BAR,
                    ThemeCategory.BUBBLES,
                    ThemeCategory.COMPOSER,
                    ThemeCategory.PROFILE,
                    ThemeCategory.AI_STUDIO
                ).forEach { category ->
                    darkTabs.getChildAt(category.ordinal).performClick()
                    pumpMainLooper(3)
                    val expectedTokens = ThemeRegistry.colorTokens.filter { it.category == category }
                    assertTrue("Expected tokens for $category", expectedTokens.isNotEmpty())
                    expectedTokens.forEach { token ->
                        val badge = darkSectionContent.findViewWithTag<View>("badge_token:${token.id}")
                        val icon = darkSectionContent.findViewWithTag<ImageView>("icon_token:${token.id}")
                        val swatch = darkSectionContent.findViewWithTag<View>("swatch_token:${token.id}")
                        assertNotNull("Missing badge_token for ${token.id}", badge)
                        assertNotNull("Missing icon_token for ${token.id}", icon)
                        assertNotNull("Missing icon drawable for ${token.id}", icon.drawable)
                        assertNotNull("Missing swatch_token for ${token.id}", swatch)
                    }
                }

                // Components tab: verify component selector chips and color rows carry icons
                darkTabs.getChildAt(ThemeCategory.COMPONENTS.ordinal).performClick()
                pumpMainLooper(3)
                val chips = findViewsOfType(darkSectionContent, Chip::class.java)
                assertEquals(ThemeRegistry.componentSpecs.size, chips.size)
                chips.forEach { chip ->
                    assertNotNull("Component chip '${chip.text}' must render an icon", chip.chipIcon)
                }
                val firstCompId = ThemeRegistry.componentSpecs.first().id
                listOf("background", "text", "secondaryText", "icon", "accent", "border").forEach { suffix ->
                    val icon = darkSectionContent.findViewWithTag<ImageView>("icon_token:$firstCompId.$suffix")
                    assertNotNull("Missing component icon for $firstCompId.$suffix", icon)
                    assertNotNull("Missing drawable for $firstCompId.$suffix", icon.drawable)
                }
            } finally {
                darkController.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            if (!studio.isDestroyed) {
                studioController.pause().stop().destroy()
            }
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `CustomizeThemeActivity renders compact pill tabs and inline live bubble preview only in Bubbles tab`() {
        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = studioController.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val tabs = studio.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            val scrollView = studio.findViewById<ScrollView>(R.id.scroll_theme_sections)
            val sectionContent = studio.findViewById<LinearLayout>(R.id.layout_theme_section_content)
            val pinnedContainer = studio.findViewById<LinearLayout>(R.id.layout_pinned_bubbles_preview_container)
            val density = studio.resources.displayMetrics.density

            // Pinned preview must live outside the ScrollView so it does not scroll away with sliders
            assertNull(sectionContent.findViewById<View>(R.id.layout_pinned_bubbles_preview_container))
            assertNull(scrollView.findViewById<View>(R.id.layout_pinned_bubbles_preview_container))

            // 1. Pill category chips must match AI Intelligence capsule design with icons and 48dp touch targets
            val tabCount = tabs.childCount
            assertEquals(ThemeCategory.values().size, tabCount)
            for (i in 0 until tabCount) {
                val chip = tabs.getChildAt(i) as Chip
                assertTrue("Expected chip icon visible", chip.isChipIconVisible)
                assertEquals(16f * density, chip.chipIconSize, 0.5f)
                assertEquals(999f * density, chip.chipCornerRadius, 1f)
            }

            // 2. Pinned live preview must NOT be visible in any non-Bubbles category
            ThemeCategory.values().filter { it != ThemeCategory.BUBBLES }.forEach { category ->
                tabs.getChildAt(category.ordinal).performClick()
                pumpMainLooper(3)
                assertEquals(
                    "Pinned bubble preview must stay GONE in $category tab",
                    View.GONE,
                    pinnedContainer.visibility
                )
                assertNull(
                    "Bubble preview must NOT be inside ScrollView content in $category tab",
                    sectionContent.findViewWithTag<View>("inline_bubbles_live_preview")
                )
            }

            // 3. Pinned live bubble preview MUST appear exclusively in Bubbles tab outside ScrollView and update live
            tabs.getChildAt(ThemeCategory.BUBBLES.ordinal).performClick()
            pumpMainLooper(4)
            assertEquals(View.VISIBLE, pinnedContainer.visibility)
            assertNull(sectionContent.findViewWithTag<View>("inline_bubbles_live_preview"))

            val inlinePreview = pinnedContainer.findViewWithTag<View>("inline_bubbles_live_preview")
            assertNotNull("Bubbles tab must display pinned live bubble preview", inlinePreview)
            assertEquals(View.VISIBLE, inlinePreview!!.visibility)

            val chatStage = inlinePreview.findViewById<View>(R.id.layout_preview_chat)!!
            assertEquals(View.VISIBLE, chatStage.visibility)

            val outBubble = inlinePreview.findViewById<View>(R.id.preview_bubble_outgoing)!!
            val sliders = findViewsOfType(sectionContent, Slider::class.java)
            assertTrue("Expected bubble sliders in ScrollView, got ${sliders.size}", sliders.size >= 7)

            // Adjust transparency & corner radius and verify live preview updates without recreating preview view
            vm.setBubbleTransparency(40f)
            vm.setBubbleCornerRadius(24f)
            pumpMainLooper(4)
            val inlinePreviewAfter = pinnedContainer.findViewWithTag<View>("inline_bubbles_live_preview")
            assertTrue("Pinned preview view instance should stay intact on slider update", inlinePreview === inlinePreviewAfter)
            val outDrawable = outBubble.background as GradientDrawable
            val expectedAlpha = AppBackgroundManager.computeBubbleBackgroundAlpha(40f)
            assertEquals(expectedAlpha, Color.alpha(outDrawable.color!!.defaultColor))
            assertEquals(24f * density, outDrawable.cornerRadii!![0], 0.5f)
        } finally {
            studioController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `global custom background applies across non-Profile screens and excludes ProfileFragment`() {
        val uid = "user_global_bg_test"
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)

        val srcBitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF2563EB"))
        }
        val savedImagePath = AppBackgroundManager.saveBackgroundBitmapSync(
            context = context,
            bitmap = srcBitmap,
            filePrefix = "app_bg_",
            recycleAfterSave = true
        )
        assertNotNull(savedImagePath)

        try {
            ServiceLocator.themeRuntime.updateConfig { cfg ->
                cfg.copy(
                    global = cfg.global.copy(
                        wallpaper = WallpaperConfig(
                            type = AppBackgroundConfig.TYPE_IMAGE,
                            value = savedImagePath!!,
                            applyToHome = true,
                            opacityPercent = 90f
                        )
                    )
                )
            }

            val mainController = Robolectric.buildActivity(MainActivity::class.java).setup()
            val mainActivity = mainController.get()
            try {
                pumpMainLooper(5)
                val mainBg = mainActivity.findViewById<ImageView>(R.id.img_main_app_background)

                // SettingsFragment -> shows global background
                mainActivity.supportFragmentManager.commit(allowStateLoss = true) {
                    replace(R.id.fragment_container, SettingsFragment())
                }
                pumpMainLooper(5)
                assertEquals(View.VISIBLE, mainBg.visibility)
                assertNotNull(mainBg.drawable)

                // AppLockFragment -> shows global background & transparent root scroll
                mainActivity.supportFragmentManager.commit(allowStateLoss = true) {
                    replace(R.id.fragment_container, AppLockFragment())
                }
                pumpMainLooper(5)
                assertEquals(View.VISIBLE, mainBg.visibility)
                val lockScroll = mainActivity.findViewById<View>(R.id.scroll_app_lock)
                assertEquals(Color.TRANSPARENT, (lockScroll.background as ColorDrawable).color)

                // ProfileFragment -> shares the fixed full-screen global background with transparent root
                mainActivity.supportFragmentManager.commit(allowStateLoss = true) {
                    replace(R.id.fragment_container, ProfileFragment())
                }
                pumpMainLooper(5)
                assertEquals(View.VISIBLE, mainBg.visibility)
                assertNotNull(mainBg.drawable)
                val profileRoot = mainActivity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container)!!
                    .requireView()
                assertEquals(Color.TRANSPARENT, (profileRoot.background as ColorDrawable).color)
            } finally {
                mainController.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
            }

            // CustomizeThemeActivity -> displays custom global background
            val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
            val studio = studioController.get()
            try {
                pumpMainLooper(4)
                val studioBg = studio.findViewById<ImageView>(R.id.img_customize_theme_background)
                assertEquals(View.VISIBLE, studioBg.visibility)
                assertNotNull(studioBg.drawable)
            } finally {
                studioController.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
            }

            // SoundNotificationActivity -> displays custom global background
            val soundController = Robolectric.buildActivity(SoundNotificationActivity::class.java).setup()
            val sound = soundController.get()
            try {
                pumpMainLooper(4)
                val soundBg = sound.findViewById<ImageView>(R.id.img_sound_notif_background)
                assertEquals(View.VISIBLE, soundBg.visibility)
                assertNotNull(soundBg.drawable)
            } finally {
                soundController.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            AppBackgroundManager.clearSavedBackgroundFiles(context)
        }
    }

    @Test
    fun `WallpaperCropView transforms crop output and active image preview tile appears in solids row`() {
        val sample = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF0F766E"))
        }
        var cropped: Bitmap? = null
        try {
            val cropView = WallpaperCropView(context)
            cropView.layout(0, 0, 1080, 1600)
            cropView.setAspectRatio(1f)
            cropView.setBitmap(sample)

            cropView.rotateBy(90)
            assertEquals(90, cropView.getRotationDegrees())
            cropView.rotateBy(-180)
            assertEquals(270, cropView.getRotationDegrees())

            cropView.setZoom(10f, notifyListener = false)
            assertEquals(WallpaperCropView.MAX_ZOOM, cropView.getZoom(), 0.001f)
            cropView.setZoom(0.2f, notifyListener = false)
            assertEquals(WallpaperCropView.MIN_ZOOM, cropView.getZoom(), 0.001f)
            cropView.setZoom(2.0f, notifyListener = false)
            assertEquals(2.0f, cropView.getZoom(), 0.001f)

            cropped = cropView.renderCroppedBitmap(maxOutputPx = 512)
            assertNotNull(cropped)
            assertTrue(cropped!!.width in 1..512)
            assertTrue(cropped.height in 1..512)

            val savedPath = AppBackgroundManager.saveBackgroundBitmapSync(
                context = context,
                bitmap = cropped,
                filePrefix = "app_bg_",
                recycleAfterSave = false
            )
            assertNotNull(savedPath)

            ServiceLocator.themeRuntime.updateConfig { cfg ->
                cfg.copy(
                    global = cfg.global.copy(
                        wallpaper = WallpaperConfig(
                            type = AppBackgroundConfig.TYPE_IMAGE,
                            value = savedPath!!
                        )
                    )
                )
            }

            val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
            val studio = studioController.get()
            try {
                pumpMainLooper(5)
                val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
                val sectionContent = studio.findViewById<LinearLayout>(R.id.layout_theme_section_content)

                val photoCard = sectionContent.findViewWithTag<MaterialCardView>("swatch_custom_image")
                val photoCheck = sectionContent.findViewWithTag<ImageView>("check_swatch_custom_image")
                assertNotNull("Custom photo swatch must exist in Solid Color row", photoCard)
                assertEquals(View.VISIBLE, (photoCard!!.parent as View).visibility)
                assertEquals(View.VISIBLE, photoCheck!!.visibility)
                assertEquals(vm.draftResolved.value.global.primary, photoCard.strokeColor)

                // Selecting a solid color deactivates photo checkmark while preserving the photo preview tile
                vm.setGlobalWallpaperOption(AppBackgroundConfig.TYPE_SOLID, "#DCEBFB")
                pumpMainLooper(3)
                assertEquals(View.VISIBLE, (photoCard.parent as View).visibility)
                assertEquals(View.GONE, photoCheck.visibility)
                val solidCard = sectionContent.findViewWithTag<MaterialCardView>("swatch_solid:#DCEBFB")!!
                assertEquals(vm.draftResolved.value.global.primary, solidCard.strokeColor)
            } finally {
                studioController.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            cropped?.recycle()
            sample.recycle()
            AppBackgroundManager.clearSavedBackgroundFiles(context)
        }
    }

    @Test
    fun `AI Studio theme tokens persist, resolve, and render sleek top bar icons and live AI preview`() {
        val customAccent = Color.parseColor("#FF7C3AED")
        val customGreen = Color.parseColor("#FF059669")
        val customSidebar = Color.parseColor("#FF1E1B4B")
        val customMediaBg = Color.parseColor("#FF312E81")
        val customActionBtn = Color.parseColor("#FFEC4899")
        val customCodeBg = Color.parseColor("#FF0F172A")

        ServiceLocator.themeRuntime.resetAll()
        val controller = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studio = controller.get()
        try {
            pumpMainLooper(5)
            val vm = ViewModelProvider(studio)[CustomizeThemeViewModel::class.java]
            val density = studio.resources.displayMetrics.density

            // Verify refined capsule top bar action icons maintain 48dp accessible touch targets
            val resetBtn = studio.findViewById<MaterialButton>(R.id.btn_reset_all_theme)
            val applyBtn = studio.findViewById<MaterialButton>(R.id.btn_apply_theme)
            assertEquals((16f * density).toInt(), resetBtn.iconSize)
            assertEquals((16f * density).toInt(), applyBtn.iconSize)
            assertTrue(resetBtn.minWidth >= (48f * density).toInt())
            assertTrue(applyBtn.minWidth >= (48f * density).toInt())

            // Select AI Studio chip
            val chipGroup = studio.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            chipGroup.getChildAt(ThemeCategory.AI_STUDIO.ordinal).performClick()
            pumpMainLooper(4)
            assertEquals(PreviewMode.AI_STUDIO, vm.previewMode.value)

            val sectionContent = studio.findViewById<View>(R.id.layout_theme_section_content)
            assertNotNull("Expected live AI preview card", sectionContent.findViewWithTag<View>("ai_studio_live_preview"))
            assertNotNull("Expected open AI Intelligence shortcut button", sectionContent.findViewWithTag<View>("btn_open_ai_intelligence_from_theme"))

            // Update AI Studio tokens & verify live resolution + persistence
            vm.updateTokenColor("aiStudio.accentColor", customAccent)
            vm.updateTokenColor("aiStudio.activeGreenColor", customGreen)
            vm.updateTokenColor("aiStudio.sidebarBgColor", customSidebar)
            vm.updateTokenColor("aiStudio.mediaCardBgColor", customMediaBg)
            vm.updateTokenColor("aiStudio.actionButtonColor", customActionBtn)
            vm.updateTokenColor("aiStudio.codeBlockBgColor", customCodeBg)
            vm.setAiMediaCornerRadius(22f)
            vm.setAiShowMediaBorders(false)
            vm.applyTheme()
            pumpMainLooper(3)

            val persisted = ThemeRepository(context).loadConfig()
            assertEquals(customAccent, persisted.aiStudio.accentColor)
            assertEquals(customGreen, persisted.aiStudio.activeGreenColor)
            assertEquals(customSidebar, persisted.aiStudio.sidebarBgColor)
            assertEquals(customMediaBg, persisted.aiStudio.mediaCardBgColor)
            assertEquals(customActionBtn, persisted.aiStudio.actionButtonColor)
            assertEquals(customCodeBg, persisted.aiStudio.codeBlockBgColor)
            assertEquals(22f, persisted.aiStudio.mediaCornerRadiusDp, 0.01f)
            assertFalse(persisted.aiStudio.showMediaBorders)

            val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
            assertEquals(customAccent, resolved.aiStudio.accent)
            assertEquals(customGreen, com.msi.openchat.feature.ai.settings.OpenChatAIThemeApplier.resolveActiveGreen(context, resolved))
            assertEquals(customSidebar, resolved.aiStudio.sidebarBg)
            assertEquals(customMediaBg, resolved.aiStudio.mediaCardBg)
            assertEquals(customActionBtn, resolved.aiStudio.actionButton)
            assertEquals(customCodeBg, resolved.aiStudio.codeBlockBg)
            assertEquals(22f, resolved.aiStudio.mediaCornerRadiusDp, 0.01f)
            assertFalse(resolved.aiStudio.showMediaBorders)

            // Reset AI Studio section restores defaults cleanly
            vm.resetCurrentSection()
            vm.applyTheme()
            pumpMainLooper(2)
            val resetCfg = ServiceLocator.themeRuntime.config.value
            assertNull(resetCfg.aiStudio.accentColor)
            assertTrue(resetCfg.aiStudio.showMediaBorders)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun <T : View> findViewsOfType(root: View, clazz: Class<T>): List<T> {
        val results = mutableListOf<T>()
        if (clazz.isInstance(root)) {
            results.add(clazz.cast(root)!!)
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                results.addAll(findViewsOfType(root.getChildAt(i), clazz))
            }
        }
        return results
    }
}
