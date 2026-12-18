package com.msi.openchat

import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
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
        clearFileProviderCache()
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
        clearFileProviderCache()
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

    private fun clearFileProviderCache() {
        try {
            val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            val cache = cacheField.get(null) as? MutableMap<*, *>
            synchronized(cache ?: Any()) {
                cache?.clear()
            }
        } catch (_: Throwable) {
        }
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

    @Test
    fun `AI welcome screen renders borderless hero, equal-size 2x2 frosted grid, and bottom capsule new chat button`() {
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
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(2200, View.MeasureSpec.EXACTLY)
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, 1080, 2200)

        // 1. Hero sparkle & greeting has no card background
        val hero = root.findViewById<View>(R.id.layout_openchat_ai_hero)
        assertNotNull(hero)
        assertEquals(null, hero.background)

        // 2. All 4 prompt cards form an equal-size 2x2 frosted grid
        val c1 = root.findViewById<View>(R.id.card_suggest_draft)
        val c2 = root.findViewById<View>(R.id.card_suggest_translate)
        val c3 = root.findViewById<View>(R.id.card_suggest_summarize)
        val c4 = root.findViewById<View>(R.id.card_suggest_brainstorm)

        assertTrue(c1.width > 0)
        assertEquals(c1.width, c2.width)
        assertEquals(c1.width, c3.width)
        assertEquals(c1.width, c4.width)
        assertEquals(c1.height, c2.height)
        assertEquals(c1.height, c3.height)
        assertEquals(c1.height, c4.height)
        val row1 = root.findViewById<View>(R.id.row_openchat_ai_suggest_1)
        val row2 = root.findViewById<View>(R.id.row_openchat_ai_suggest_2)
        assertTrue(row2.top > row1.top)
        assertTrue(c2.left > c1.left)
        assertTrue(c1.background is android.graphics.drawable.GradientDrawable)

        // 3. Left sidebar has bottom capsule New Chat button below RecyclerView container
        val drawerBtn = root.findViewById<View>(R.id.btn_openchat_ai_history_drawer)
        val drawerPanel = root.findViewById<LinearLayout>(R.id.layout_openchat_ai_history_drawer)
        drawerBtn.performClick()
        drainMainAndIo(8)
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, 1080, 2200)

        val historyRecycler = root.findViewById<View>(R.id.recycler_ai_history_sessions)
        val historyContainer = historyRecycler.parent as View
        val newChatBtn = root.findViewById<View>(R.id.btn_ai_history_new_chat)
        val footer = root.findViewById<View>(R.id.layout_ai_history_footer)
        assertTrue(drawerPanel.background is android.graphics.drawable.ColorDrawable)
        assertFalse(drawerPanel.clipToOutline)
        assertEquals(0f, drawerPanel.elevation, 0.01f)
        assertTrue(footer.top >= historyContainer.bottom)
        val newChatBg = newChatBtn.background as? android.graphics.drawable.GradientDrawable
        assertNotNull(newChatBg)
        assertTrue(newChatBg!!.cornerRadius >= 500f)
        drainMainAndIo(4)
    }

    @Test
    fun `AI message bubble shows only response text and displays clean main model name with sparkle icon above bubble`() {
        assertEquals(
            "Gemini",
            com.msi.openchat.feature.ai.OpenChatAiMessageAdapter.extractMainModelName("Gemini • gemini-2.5-flash • In-App")
        )
        assertEquals(
            "DeepSeek",
            com.msi.openchat.feature.ai.OpenChatAiMessageAdapter.extractMainModelName("OpenRouter • deepseek/deepseek-chat-v3-0324:free • Global")
        )
        assertEquals(
            "Meta",
            com.msi.openchat.feature.ai.OpenChatAiMessageAdapter.extractMainModelName("OpenRouter • meta-llama/llama-3.3-70b-instruct:free")
        )
        assertEquals(
            "Claude",
            com.msi.openchat.feature.ai.OpenChatAiMessageAdapter.extractMainModelName("OpenRouter • anthropic/claude-3.7-sonnet")
        )
        assertEquals(
            "GPT",
            com.msi.openchat.feature.ai.OpenChatAiMessageAdapter.extractMainModelName("OpenRouter • openai/gpt-4o-mini")
        )

        val context = android.view.ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_MyApplication
        )
        val adapter = com.msi.openchat.feature.ai.OpenChatAiMessageAdapter {}
        val parent = LinearLayout(context)
        val vh = adapter.onCreateViewHolder(parent, 0)
        val msg = com.msi.openchat.feature.ai.OpenChatAiMessage(
            id = "msg_ds",
            isUser = false,
            text = "Here is a clean response.",
            resolvedAgentLabel = "OpenRouter • deepseek/deepseek-r1:free • In-App"
        )
        vh.bind(msg, com.msi.openchat.core.theme.ThemeRuntime.current(context))

        vh.itemView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.AT_MOST)
        )
        vh.itemView.layout(0, 0, 1000, vh.itemView.measuredHeight)

        val header = vh.itemView.findViewById<View>(R.id.layout_openchat_ai_msg_header)
        val bubble = vh.itemView.findViewById<android.view.ViewGroup>(R.id.layout_openchat_ai_model_bubble)
        val modelLabel = vh.itemView.findViewById<android.widget.TextView>(R.id.text_openchat_ai_model_badge)
        val animatedIcon = vh.itemView.findViewById<View>(R.id.lottie_openchat_ai_msg_icon)
        val fallbackIcon = vh.itemView.findViewById<View>(R.id.img_openchat_ai_badge_icon)

        assertNotNull(animatedIcon)
        assertNotNull(fallbackIcon)
        assertEquals("DeepSeek", modelLabel.text.toString())
        assertTrue(header.bottom <= bubble.top)
        assertEquals(1, bubble.childCount)
        assertEquals(R.id.text_openchat_ai_model_msg, bubble.getChildAt(0).id)
        assertEquals(
            com.msi.openchat.feature.ai.OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT,
            vh.itemView.findViewById<android.widget.TextView>(R.id.text_openchat_ai_model_msg).highlightColor
        )
    }

    @Test
    fun `AI message supports copy full markdown, code block corner copy with blue highlight, regenerate, and share sheet`() {
        val context = android.view.ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_MyApplication
        )
        val markdownWithCode = "Here is an example:\n\n```kotlin\nval greeting = \"Hello\"\nprintln(greeting)\n```\n\nTry running it."

        var copiedFull: String? = null
        var copiedCode: String? = null
        var regeneratedMsg: com.msi.openchat.feature.ai.OpenChatAiMessage? = null
        var sharedMsg: com.msi.openchat.feature.ai.OpenChatAiMessage? = null

        val adapter = com.msi.openchat.feature.ai.OpenChatAiMessageAdapter(
            onCopyClick = { copiedFull = it },
            onRegenerateClick = { regeneratedMsg = it },
            onShareClick = { sharedMsg = it },
            onCopyCodeClick = { copiedCode = it }
        )

        val vh = adapter.onCreateViewHolder(LinearLayout(context), 0)
        val aiMsg = com.msi.openchat.feature.ai.OpenChatAiMessage(
            id = "ai_code_1",
            isUser = false,
            text = markdownWithCode,
            resolvedAgentLabel = "Gemini • gemini-2.5-flash"
        )
        vh.bind(aiMsg, com.msi.openchat.core.theme.ThemeRuntime.current(context))

        val actionsBar = vh.itemView.findViewById<View>(R.id.layout_openchat_ai_msg_actions)
        assertEquals(View.VISIBLE, actionsBar.visibility)

        // 1. Copy action copies raw full markdown
        vh.itemView.findViewById<View>(R.id.btn_openchat_ai_copy).performClick()
        assertEquals(markdownWithCode, copiedFull)

        // 2. Regenerate & Share invoke callbacks with exact message
        vh.itemView.findViewById<View>(R.id.btn_openchat_ai_regenerate).performClick()
        assertEquals("ai_code_1", regeneratedMsg?.id)
        vh.itemView.findViewById<View>(R.id.btn_openchat_ai_share).performClick()
        assertEquals("ai_code_1", sharedMsg?.id)

        // 3. Dedicated code block card has corner Copy button and selectable blue-highlighted code
        val bubble = vh.itemView.findViewById<android.view.ViewGroup>(R.id.layout_openchat_ai_model_bubble)
        val codeBlockRoot = vh.itemView.findViewById<View>(R.id.layout_ai_code_block)
        assertNotNull("Expected dedicated code block container", codeBlockRoot)
        val langView = codeBlockRoot.findViewById<android.widget.TextView>(R.id.text_ai_code_language)
        val codeBody = codeBlockRoot.findViewById<android.widget.TextView>(R.id.text_ai_code_body)
        assertEquals("kotlin", langView.text.toString())
        assertTrue(codeBody.isTextSelectable)
        assertEquals(
            com.msi.openchat.feature.ai.OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT,
            codeBody.highlightColor
        )
        assertTrue(bubble.childCount >= 3)

        codeBlockRoot.findViewById<View>(R.id.btn_ai_code_copy).performClick()
        assertEquals("val greeting = \"Hello\"\nprintln(greeting)", copiedCode)

        // 4. Share helper builds device-style sheet with Save .txt and External .txt intent
        val activityController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        try {
            val activity = activityController.get()
            activity.setTheme(R.style.Theme_MyApplication)
            var requestedTxtSaveName: String? = null
            var requestedTxtSaveContent: String? = null
            val shareHelper = com.msi.openchat.feature.ai.OpenChatAiShareHelper(
                contextProvider = { activity },
                lifecycleScope = activity.lifecycleScope,
                onRequestSaveTxt = { name, body ->
                    requestedTxtSaveName = name
                    requestedTxtSaveContent = body
                }
            )
            shareHelper.showShareSheet(markdownWithCode)
            drainMainAndIo(4)
            val sheetDialog = ShadowAlertDialog.getLatestDialog()
            assertNotNull("Expected Share bottom sheet dialog", sheetDialog)
            assertTrue(sheetDialog!!.isShowing)

            val saveTxtBtn = sheetDialog.findViewById<View>(R.id.btn_ai_share_save_txt)
            val moreAppsBtn = sheetDialog.findViewById<View>(R.id.btn_ai_share_more_external)
            assertNotNull(saveTxtBtn)
            assertNotNull(moreAppsBtn)

            saveTxtBtn.performClick()
            drainMainAndIo(2)
            assertTrue(requestedTxtSaveName?.endsWith(".txt") == true)
            assertEquals(markdownWithCode, requestedTxtSaveContent)

            // Test More apps external .txt chooser intent
            shareHelper.shareExternallyAsTxt(markdownWithCode, "test_response.txt")
            var chooserIntent: android.content.Intent? = null
            repeat(40) {
                if (chooserIntent == null) {
                    drainMainAndIo(1)
                    chooserIntent = Shadows.shadowOf(activity).nextStartedActivity
                }
            }
            assertNotNull(chooserIntent)
            assertEquals(android.content.Intent.ACTION_CHOOSER, chooserIntent!!.action)
            @Suppress("DEPRECATION")
            val targetSend = chooserIntent!!.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)
            assertNotNull(targetSend)
            assertEquals(android.content.Intent.ACTION_SEND, targetSend!!.action)
            assertEquals("text/plain", targetSend.type)
        } finally {
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun `ViewModel regenerateResponse replaces previous AI reply without duplicating user prompt`() {
        val repo = OpenChatAiRepository()
        val vm = OpenChatAiViewModel(repo)
        drainMainAndIo(4)

        val userMsg = com.msi.openchat.feature.ai.OpenChatAiMessage(
            id = "u_1",
            isUser = true,
            text = "Write a concise greeting"
        )
        val oldAiMsg = com.msi.openchat.feature.ai.OpenChatAiMessage(
            id = "a_1",
            isUser = false,
            text = "Old AI reply"
        )
        val stateField = OpenChatAiViewModel::class.java.getDeclaredField("_screenState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.msi.openchat.feature.ai.OpenChatAiScreenState>
        stateFlow.value = stateFlow.value.copy(
            messages = listOf(userMsg, oldAiMsg),
            activeSessionId = "regen_sess"
        )

        vm.regenerateResponse("a_1")
        val msgsRightAfter = vm.screenState.value.messages
        assertEquals(2, msgsRightAfter.size)
        assertEquals("u_1", msgsRightAfter[0].id)
        assertEquals("Write a concise greeting", msgsRightAfter[0].text)
        assertEquals("a_1", msgsRightAfter[1].id)
        assertTrue(msgsRightAfter[1].isStreaming)
    }

    @Test
    fun `AI sidebar opens strictly below title bar and above composer bar and closes on horizontal swipe`() {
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
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(2200, View.MeasureSpec.EXACTLY)
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, 1080, 2200)

        val toolbar = root.findViewById<View>(R.id.toolbar_openchat_ai)
        val topDivider = root.findViewById<View>(R.id.view_openchat_ai_top_divider)
        val composer = root.findViewById<View>(R.id.layout_openchat_ai_composer)
        val drawerBtn = root.findViewById<View>(R.id.btn_openchat_ai_history_drawer)
        val drawerPanel = root.findViewById<com.msi.openchat.feature.ai.SwipeableSidebarLayout>(
            R.id.layout_openchat_ai_history_drawer
        )
        val stage = root.findViewById<View>(R.id.layout_openchat_ai_content_stage)

        assertTrue(drawerPanel.parent === stage)
        drawerBtn.performClick()
        drainMainAndIo(6)
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, 1080, 2200)

        assertEquals(View.VISIBLE, drawerPanel.visibility)
        assertTrue("Sidebar top must start below title bar", stage.top >= topDivider.bottom)
        assertTrue("Toolbar must sit strictly above stage", toolbar.bottom <= stage.top)
        assertTrue("Sidebar bottom must end above composer bar", stage.bottom <= composer.top)

        // Simulate horizontal swipe-left gesture across drawer to close it
        var closedBySwipe = false
        val origClose = drawerPanel.onSwipeCloseRequested
        drawerPanel.onSwipeCloseRequested = {
            closedBySwipe = true
            origClose?.invoke()
        }
        val downTime = android.os.SystemClock.uptimeMillis()
        drawerPanel.dispatchTouchEvent(
            android.view.MotionEvent.obtain(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, 500f, 400f, 0)
        )
        drawerPanel.dispatchTouchEvent(
            android.view.MotionEvent.obtain(downTime, downTime + 20, android.view.MotionEvent.ACTION_MOVE, 380f, 402f, 0)
        )
        drawerPanel.dispatchTouchEvent(
            android.view.MotionEvent.obtain(downTime, downTime + 40, android.view.MotionEvent.ACTION_MOVE, 120f, 404f, 0)
        )
        drawerPanel.dispatchTouchEvent(
            android.view.MotionEvent.obtain(downTime, downTime + 60, android.view.MotionEvent.ACTION_UP, 90f, 404f, 0)
        )
        drainMainAndIo(6)

        assertTrue("Left swipe should request sidebar close", closedBySwipe)
        assertEquals(View.GONE, drawerPanel.visibility)
    }

    @Test
    fun `sidebar long press enables multi-select header with batch share and delete`() {
        val repo = OpenChatAiRepository()
        kotlinx.coroutines.runBlocking {
            repo.saveChatMessage("ms_1", "m1", true, "First topic prompt", DeepSeekModelOption.CHAT.name, timestampMs = 1_000L)
            repo.saveChatMessage("ms_1", "m1_r", false, "First reply", DeepSeekModelOption.CHAT.name, timestampMs = 1_100L)
            repo.saveChatMessage("ms_2", "m2", true, "Second topic prompt", DeepSeekModelOption.CHAT.name, timestampMs = 2_000L)
            repo.saveChatMessage("ms_3", "m3", true, "Third topic prompt", DeepSeekModelOption.CHAT.name, timestampMs = 3_000L)
        }

        val activityController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        try {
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
            root.findViewById<View>(R.id.btn_openchat_ai_history_drawer).performClick()
            drainMainAndIo(6)

            val historyRecycler = root.findViewById<androidx.recyclerview.widget.RecyclerView>(
                R.id.recycler_ai_history_sessions
            )
            historyRecycler.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.AT_MOST)
            )
            historyRecycler.layout(0, 0, 800, 1200)

            val normalHeader = root.findViewById<View>(R.id.layout_ai_history_header_normal)
            val selectionHeader = root.findViewById<View>(R.id.layout_ai_history_header_selection)
            val selectionCount = root.findViewById<TextView>(R.id.text_ai_history_selection_count)

            assertEquals(View.VISIBLE, normalHeader.visibility)
            assertEquals(View.GONE, selectionHeader.visibility)

            // Long press first item -> enters selection mode with Share, Export, Delete header
            val firstRow = historyRecycler.findViewHolderForAdapterPosition(0)!!.itemView
                .findViewById<View>(R.id.row_ai_history_item)
            firstRow.performLongClick()
            drainMainAndIo(4)

            assertEquals(View.GONE, normalHeader.visibility)
            assertEquals(View.VISIBLE, selectionHeader.visibility)
            assertEquals("1 selected", selectionCount.text.toString())

            // Tap second item in selection mode -> toggles selection count to 2
            val secondRow = historyRecycler.findViewHolderForAdapterPosition(1)!!.itemView
                .findViewById<View>(R.id.row_ai_history_item)
            secondRow.performClick()
            drainMainAndIo(4)
            assertEquals("2 selected", selectionCount.text.toString())

            // Share button opens multi-session share sheet & More apps launches ACTION_SEND_MULTIPLE
            root.findViewById<View>(R.id.btn_ai_history_selection_share).performClick()
            drainMainAndIo(6)
            val sheet = ShadowAlertDialog.getLatestDialog()
            assertNotNull("Expected multi-session share sheet", sheet)
            assertTrue(sheet!!.isShowing)
            sheet.findViewById<View>(R.id.btn_ai_share_more_external).performClick()
            var chooserIntent: android.content.Intent? = null
            repeat(40) {
                if (chooserIntent == null) {
                    drainMainAndIo(1)
                    chooserIntent = Shadows.shadowOf(activity).nextStartedActivity
                }
            }
            assertNotNull(chooserIntent)
            @Suppress("DEPRECATION")
            val targetSend = chooserIntent!!.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)
            assertNotNull(targetSend)
            assertEquals(android.content.Intent.ACTION_SEND_MULTIPLE, targetSend!!.action)
            assertEquals("text/plain", targetSend.type)

            // Delete button confirms and deletes both selected conversations
            root.findViewById<View>(R.id.btn_ai_history_selection_delete).performClick()
            drainMainAndIo(4)
            val deleteDlg = ShadowAlertDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
            assertNotNull(deleteDlg)
            deleteDlg!!.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            drainMainAndIo(8)

            assertEquals(1, historyRecycler.adapter?.itemCount)
            assertEquals(View.VISIBLE, normalHeader.visibility)
            assertEquals(View.GONE, selectionHeader.visibility)
        } finally {
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun `user AI prompt renders Markdown preview spans and fenced code block cards`() {
        val context = android.view.ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_MyApplication
        )
        var copiedCode: String? = null
        val adapter = com.msi.openchat.feature.ai.OpenChatAiMessageAdapter(
            onCopyClick = {},
            onRegenerateClick = {},
            onShareClick = {},
            onCopyCodeClick = { copiedCode = it }
        )

        val vhBold = adapter.onCreateViewHolder(LinearLayout(context), 0)
        val userBoldMsg = com.msi.openchat.feature.ai.OpenChatAiMessage(
            id = "u_md_1",
            isUser = true,
            text = "Please review **important** changes"
        )
        vhBold.bind(userBoldMsg, com.msi.openchat.core.theme.ThemeRuntime.current(context))
        val userMsgView = vhBold.itemView.findViewById<TextView>(R.id.text_openchat_ai_user_msg)
        assertEquals(View.VISIBLE, userMsgView.visibility)
        assertFalse(
            "Raw markdown asterisks must be stripped in user bubble preview",
            userMsgView.text.toString().contains("**")
        )
        assertTrue(userMsgView.text.toString().contains("important"))

        // User prompt containing a fenced code block
        val vhCode = adapter.onCreateViewHolder(LinearLayout(context), 0)
        val userCodeMsg = com.msi.openchat.feature.ai.OpenChatAiMessage(
            id = "u_md_2",
            isUser = true,
            text = "Fix this:\n\n```python\nx = 42\nprint(x)\n```"
        )
        vhCode.bind(userCodeMsg, com.msi.openchat.core.theme.ThemeRuntime.current(context))
        val userBubble = vhCode.itemView.findViewById<android.view.ViewGroup>(R.id.layout_openchat_ai_user_bubble)
        val codeCard = userBubble.findViewById<View>(R.id.layout_ai_code_block)
        assertNotNull("User prompt code block should render dedicated code card", codeCard)
        codeCard.findViewById<View>(R.id.btn_ai_code_copy).performClick()
        assertEquals("x = 42\nprint(x)", copiedCode)
    }
}
