package com.msi.openchat

import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.google.android.material.materialswitch.MaterialSwitch
import com.msi.openchat.core.ai.OpenChatAIEngine
import com.msi.openchat.core.ai.OpenChatAiRepository
import com.msi.openchat.core.ai.model.AIModelInfo
import com.msi.openchat.core.ai.model.ModelAvailabilityStatus
import com.msi.openchat.core.ai.model.ModelCapabilities
import com.msi.openchat.core.ai.model.PricingInfo
import com.msi.openchat.core.ai.provider.AIProviderType
import com.msi.openchat.core.ai.request.AIExecutionMode
import com.msi.openchat.core.ai.storage.OpenChatAIDatabase
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.privacy.LocalCryptoManager
import com.msi.openchat.feature.ai.DeepSeekModelOption
import com.msi.openchat.feature.ai.OpenChatAiFragment
import com.msi.openchat.feature.ai.OpenChatAiViewModel
import com.msi.openchat.feature.ai.settings.OpenChatAISettingsActivity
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenChatAiOverflowRedesignTest {

    private lateinit var context: Context
    private lateinit var engine: OpenChatAIEngine
    private val testUid = "overflow_redesign_user"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
        ServiceLocator.initialize(context)
        ServiceLocator.resetOpenChatAIEngineForTests()
        LocalCryptoManager.setTestMasterKeyOverride(LocalCryptoManager.generateEphemeralTestAesKey())
        context.getSharedPreferences("openchat_ai_encrypted_credentials", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("openchat_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("openchat_prefs_user_$testUid", Context.MODE_PRIVATE)
            .edit().clear().commit()
        ServiceLocator.sessionManager.clearSession()
        ServiceLocator.sessionManager.saveSession("tok_test", "ref_test", testUid, "user@openchat.test")
        OpenChatAIDatabase.setInMemoryInstanceForTests(context)
        engine = ServiceLocator.openChatAIEngine
    }

    @After
    fun tearDown() {
        ServiceLocator.sessionManager.clearSession()
        ServiceLocator.resetOpenChatAIEngineForTests()
        OpenChatAIDatabase.resetForTests()
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        AppMotion.refreshSystemReducedMotion(context, force = true)
    }

    private fun drainMainAndIo(rounds: Int = 5) {
        repeat(rounds) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(25)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun seedOpenRouterModels() {
        engine.modelManager.cacheModels(
            testUid,
            AIProviderType.OPENROUTER,
            listOf(
                AIModelInfo(
                    AIProviderType.OPENROUTER,
                    "google/gemma-3-27b-it:free",
                    "Gemma 3 27B",
                    "",
                    ModelCapabilities.Builder()
                        .contextLength(8192)
                        .maxOutputTokens(2048)
                        .streamingSupported(true)
                        .functionCallingSupported(true)
                        .structuredOutputSupported(true)
                        .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                        .pricing(PricingInfo.verifiedFree("openrouter", null))
                        .build(),
                    System.currentTimeMillis()
                ),
                AIModelInfo(
                    AIProviderType.OPENROUTER,
                    "deepseek/deepseek-r1:free",
                    "DeepSeek R1",
                    "",
                    ModelCapabilities.Builder()
                        .contextLength(32768)
                        .maxOutputTokens(4096)
                        .streamingSupported(true)
                        .functionCallingSupported(true)
                        .structuredOutputSupported(true)
                        .availabilityStatus(ModelAvailabilityStatus.AVAILABLE)
                        .pricing(PricingInfo.verifiedFree("openrouter", null))
                        .build(),
                    System.currentTimeMillis()
                )
            )
        )
    }

    @Test
    fun `short provider and model name formatters simplify display strings`() {
        assertEquals("Gemini", OpenChatAiRepository.formatProviderShortName(AIProviderType.GEMINI))
        assertEquals("OpenRouter", OpenChatAiRepository.formatProviderShortName(AIProviderType.OPENROUTER))
        assertEquals("Custom", OpenChatAiRepository.formatProviderShortName(AIProviderType.CUSTOM_OPENAI))

        assertEquals("gemma-3-27b", OpenChatAiRepository.formatShortModelName("google/gemma-3-27b-it:free"))
        assertEquals("deepseek-r1", OpenChatAiRepository.formatShortModelName("deepseek/deepseek-r1:free"))
        assertEquals("gpt-4o-mini", OpenChatAiRepository.formatShortModelName("openai/gpt-4o-mini"))
        assertEquals("gemini-2.5-flash", OpenChatAiRepository.formatShortModelName("gemini-2.5-flash"))
        assertEquals("Auto", OpenChatAiRepository.formatShortModelName("", autoSelectFree = false))
        assertEquals("Auto Free", OpenChatAiRepository.formatShortModelName("", autoSelectFree = true))
    }

    @Test
    fun `repository and viewmodel update mode, web search, global ai prefs, and selected model`() {
        val repo = OpenChatAiRepository()
        val vm = OpenChatAiViewModel(repo)

        engine.providerManager.saveProviderApiKey(testUid, AIProviderType.OPENROUTER, "sk-or-test-123")
        engine.providerManager.setActiveProvider(testUid, AIProviderType.OPENROUTER)
        seedOpenRouterModels()

        vm.selectProviderModel("deepseek/deepseek-r1:free", autoSelectFree = false)
        drainMainAndIo()
        assertEquals("OpenRouter", vm.screenState.value.providerTitle)
        assertEquals("deepseek-r1", vm.screenState.value.modelShortName)

        vm.setFastMode(true)
        drainMainAndIo()
        assertEquals(DeepSeekModelOption.REASONER, vm.screenState.value.selectedModel)
        assertEquals(AIExecutionMode.FAST.name, engine.getPersonalSettings(testUid).executionMode)

        vm.setFastMode(false)
        drainMainAndIo()
        assertEquals(DeepSeekModelOption.CHAT, vm.screenState.value.selectedModel)
        assertEquals(AIExecutionMode.BALANCED.name, engine.getPersonalSettings(testUid).executionMode)

        vm.setWebSearchEnabled(false)
        drainMainAndIo()
        assertFalse(vm.screenState.value.isWebSearchEnabled)
        assertFalse(engine.getPersonalSettings(testUid).externalSearchEnabled)

        vm.setGlobalAiEnabled(true)
        drainMainAndIo()
        assertTrue(vm.screenState.value.isGlobalAiEnabled)
        assertTrue(ServiceLocator.sessionManager.isGlobalAiEnabled(testUid))
        assertTrue(engine.getPersonalSettings(testUid).globalAiEnabled)

        vm.setGlobalAiEnabled(false)
        drainMainAndIo()
        assertFalse(vm.screenState.value.isGlobalAiEnabled)
        assertFalse(ServiceLocator.sessionManager.isGlobalAiEnabled(testUid))
        assertFalse(engine.getPersonalSettings(testUid).globalAiEnabled)
    }

    @Test
    fun `fragment toolbar and 3-dot overflow menu support all 6 actions and confirmations`() {
        engine.providerManager.saveProviderApiKey(testUid, AIProviderType.OPENROUTER, "sk-or-test-ui")
        engine.providerManager.setActiveProvider(testUid, AIProviderType.OPENROUTER)
        seedOpenRouterModels()
        engine.providerManager.saveSelectedModel(testUid, AIProviderType.OPENROUTER, "google/gemma-3-27b-it:free", false)

        val activityController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = activityController.get()
        activity.setTheme(R.style.Theme_MyApplication)
        val container = LinearLayout(activity).apply { id = android.R.id.content }
        activity.setContentView(container)

        val fragment = OpenChatAiFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        drainMainAndIo(8)

        val root = fragment.requireView()
        val titleView = root.findViewById<TextView>(R.id.text_openchat_ai_title)
        val subtitleView = root.findViewById<TextView>(R.id.text_openchat_ai_subtitle)
        val overflowBtn = root.findViewById<ImageButton>(R.id.btn_openchat_ai_overflow)

        assertNotNull(titleView)
        assertNotNull(subtitleView)
        assertNotNull(overflowBtn)
        assertEquals("OpenRouter", titleView.text.toString())
        assertEquals("gemma-3-27b", subtitleView.text.toString())

        // Open 3-dot overflow popup
        overflowBtn.performClick()
        drainMainAndIo(3)

        val popup = Shadows.shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow
        assertNotNull("Expected 3-dot overflow popup to open", popup)
        assertTrue(popup!!.isShowing)
        val popupView = popup.contentView

        // 1. Mode Fast / Smart
        val fastBtn = popupView.findViewById<View>(R.id.btn_overflow_mode_fast)
        val smartBtn = popupView.findViewById<View>(R.id.btn_overflow_mode_smart)
        assertNotNull(fastBtn)
        assertNotNull(smartBtn)
        fastBtn.performClick()
        drainMainAndIo()
        assertEquals(AIExecutionMode.FAST.name, engine.getPersonalSettings(testUid).executionMode)

        // 3. Web Search toggle
        val webSearchSwitch = popupView.findViewById<MaterialSwitch>(R.id.switch_overflow_web_search)
        assertNotNull(webSearchSwitch)
        val initialWeb = webSearchSwitch.isChecked
        webSearchSwitch.performClick()
        drainMainAndIo()
        assertEquals(!initialWeb, engine.getPersonalSettings(testUid).externalSearchEnabled)

        // 4. Global AI toggle backed by SharedPreferences
        val globalAiSwitch = popupView.findViewById<MaterialSwitch>(R.id.switch_overflow_global_ai)
        assertNotNull(globalAiSwitch)
        val initialGlobal = globalAiSwitch.isChecked
        globalAiSwitch.performClick()
        drainMainAndIo()
        assertEquals(!initialGlobal, ServiceLocator.sessionManager.isGlobalAiEnabled(testUid))
        assertEquals(!initialGlobal, engine.getPersonalSettings(testUid).globalAiEnabled)

        // 2. Select Model opens model picker dialog
        popupView.findViewById<View>(R.id.row_overflow_select_model).performClick()
        drainMainAndIo(5)
        val modelDlg = ShadowAlertDialog.getLatestDialog()
        assertNotNull("Expected Select Model dialog to appear", modelDlg)
        assertTrue(modelDlg!!.isShowing)
        modelDlg.dismiss()
        drainMainAndIo(2)

        // Compact overflow layout hides secondary verbose subtitles
        assertEquals(View.GONE, popupView.findViewById<View>(R.id.text_overflow_web_search_sub).visibility)
        assertEquals(View.GONE, popupView.findViewById<View>(R.id.text_overflow_global_ai_sub).visibility)

        // 5. Clear Conversation shows confirmation dialog before clearing
        overflowBtn.performClick()
        drainMainAndIo(3)
        val popup2 = Shadows.shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow!!
        popup2.contentView.findViewById<View>(R.id.row_overflow_clear_conversation).performClick()
        drainMainAndIo(3)
        val clearDlg = ShadowAlertDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
        assertNotNull("Expected Clear Conversation confirmation dialog", clearDlg)
        assertTrue(clearDlg!!.isShowing)
        clearDlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
        drainMainAndIo(3)

        // 6. Settings launches OpenChatAISettingsActivity
        overflowBtn.performClick()
        drainMainAndIo(3)
        val popup3 = Shadows.shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow!!
        popup3.contentView.findViewById<View>(R.id.row_overflow_settings).performClick()
        drainMainAndIo(3)
        val nextIntent = Shadows.shadowOf(activity).nextStartedActivity
        assertNotNull(nextIntent)
        assertEquals(OpenChatAISettingsActivity::class.java.name, nextIntent.component?.className)
    }

    @Test
    fun `Room chat history persists sessions and floating 3-line sidebar loads or creates conversations in 1 click`() {
        val repo = OpenChatAiRepository()
        kotlinx.coroutines.runBlocking {
            repo.saveChatMessage(
                sessionId = "sess_1",
                messageId = "msg_1a",
                isUser = true,
                content = "Summarize my week goals",
                modelOptionKey = DeepSeekModelOption.CHAT.name,
                timestampMs = 1_000L
            )
            repo.saveChatMessage(
                sessionId = "sess_1",
                messageId = "msg_1b",
                isUser = false,
                content = "Here is your weekly summary.",
                modelOptionKey = DeepSeekModelOption.CHAT.name,
                timestampMs = 1_500L
            )
            repo.saveChatMessage(
                sessionId = "sess_2",
                messageId = "msg_2a",
                isUser = true,
                content = "Draft dinner invite",
                modelOptionKey = DeepSeekModelOption.CHAT.name,
                timestampMs = 2_000L
            )
        }

        val activityController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = activityController.get()
        activity.setTheme(R.style.Theme_MyApplication)
        val container = LinearLayout(activity).apply { id = android.R.id.content }
        activity.setContentView(container)

        val fragment = OpenChatAiFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        drainMainAndIo(8)

        val root = fragment.requireView()
        val drawerBtn = root.findViewById<View>(R.id.btn_openchat_ai_history_drawer)
        val drawerPanel = root.findViewById<View>(R.id.layout_openchat_ai_history_drawer)
        val historyRecycler = root.findViewById<androidx.recyclerview.widget.RecyclerView>(
            R.id.recycler_ai_history_sessions
        )
        val messagesRecycler = root.findViewById<androidx.recyclerview.widget.RecyclerView>(
            R.id.recycler_openchat_ai_messages
        )
        val newChatBtn = root.findViewById<View>(R.id.btn_ai_history_new_chat)

        assertNotNull(drawerBtn)
        assertNotNull(drawerPanel)
        assertEquals(View.GONE, drawerPanel.visibility)

        // Tap floating 3-line menu button -> opens left sidebar with both saved sessions
        drawerBtn.performClick()
        drainMainAndIo(5)

        assertEquals(View.VISIBLE, drawerPanel.visibility)
        assertEquals(2, historyRecycler.adapter?.itemCount)

        // Layout and click the second session row ("Summarize my week goals") -> loads into AI chat
        historyRecycler.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.AT_MOST)
        )
        historyRecycler.layout(0, 0, 800, 1200)
        val secondItem = historyRecycler.findViewHolderForAdapterPosition(1)?.itemView
        assertNotNull(secondItem)
        secondItem!!.findViewById<View>(R.id.row_ai_history_item).performClick()
        drainMainAndIo(6)

        assertEquals(View.GONE, drawerPanel.visibility)
        assertEquals(View.VISIBLE, messagesRecycler.visibility)
        assertEquals(2, messagesRecycler.adapter?.itemCount)

        // Open sidebar again and click New Chat -> resets to empty welcome screen
        drawerBtn.performClick()
        drainMainAndIo(4)
        newChatBtn.performClick()
        drainMainAndIo(4)

        assertEquals(View.GONE, drawerPanel.visibility)
        assertEquals(0, messagesRecycler.adapter?.itemCount)
    }
}
