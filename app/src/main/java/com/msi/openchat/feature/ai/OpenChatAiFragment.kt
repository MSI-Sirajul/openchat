package com.msi.openchat.feature.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentOpenchatAiBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.performance.DevicePerformanceTier
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.feature.ai.settings.OpenChatAISettingsActivity
import kotlinx.coroutines.launch

class OpenChatAiFragment : Fragment() {

    private var _binding: FragmentOpenchatAiBinding? = null
    private val binding get() = _binding!!

    private val viewModel: OpenChatAiViewModel by viewModels()
    private lateinit var adapter: OpenChatAiMessageAdapter

    private var isImeVisible = false
    private var wasNearBottomOnImePrepare = true
    private var latestAccentColor: Int? = null
    private var isEmptyVisible: Boolean = true
    private var activeConfirmationDialog: AlertDialog? = null
    private var lastPromptedCallId: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOpenchatAiBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? MainActivity)?.syncStatusBarColor()
        setupKeyboardTracking()
        setupToolbar()
        setupRecyclerView()
        setupSuggestions()
        setupComposer()
        observeState()

        val initialPrompt = arguments?.getString(ARG_INITIAL_PROMPT)?.trim()
        if (!initialPrompt.isNullOrBlank()) {
            arguments?.remove(ARG_INITIAL_PROMPT)
            binding.etOpenchatAiPrompt.setText(initialPrompt)
        }
    }

    override fun onResume() {
        super.onResume()
        (activity as? MainActivity)?.syncStatusBarColor()
        viewModel.refreshRuntimeLabel()
        if (isEmptyVisible) {
            syncEmptyStateLottie()
        }
    }

    override fun onPause() {
        super.onPause()
        AppMotion.pauseLottie(_binding?.lottieOpenchatAiEmpty)
    }

    private fun setupKeyboardTracking() {
        val density = resources.displayMetrics.density

        fun updateComposerBottomInset(animatedBottomOverride: Int? = null) {
            val currentBinding = _binding ?: return
            val root = currentBinding.layoutOpenchatAiRoot
            val rootInsets = ViewCompat.getRootWindowInsets(root)
            val imeInsets = rootInsets?.getInsets(WindowInsetsCompat.Type.ime())
            val navInsets = rootInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())

            val imeBottom = animatedBottomOverride ?: (imeInsets?.bottom ?: 0)
            val navBottom = navInsets?.bottom ?: 0
            val imeVisibleNow = imeBottom > navBottom ||
                (rootInsets?.isVisible(WindowInsetsCompat.Type.ime()) == true && imeBottom > 0)

            val decorHeight = activity?.window?.decorView?.height ?: 0
            val loc = IntArray(2)
            root.getLocationInWindow(loc)
            val fragmentBottomInWindow = loc[1] + root.height
            val alreadyInsetByParent = if (decorHeight > 0 && root.height > 0) {
                (decorHeight - fragmentBottomInWindow).coerceAtLeast(0)
            } else {
                0
            }

            val targetBottom = maxOf(imeBottom, navBottom)
            val unconsumedBottom = (targetBottom - alreadyInsetByParent).coerceAtLeast(0)
            if (binding.layoutOpenchatAiComposer.paddingBottom != unconsumedBottom) {
                binding.layoutOpenchatAiComposer.setPadding(0, 0, 0, unconsumedBottom)
            }

            if (imeVisibleNow != isImeVisible) {
                isImeVisible = imeVisibleNow
                updateEmptyStateDensity(imeVisibleNow, density)
                if (imeVisibleNow && adapter.itemCount > 0) {
                    binding.recyclerOpenchatAiMessages.post { scrollToLatestMessage() }
                }
            }
        }

        val tbBaseLeft = binding.toolbarOpenchatAi.paddingLeft
        val tbBaseTop = binding.toolbarOpenchatAi.paddingTop
        val tbBaseRight = binding.toolbarOpenchatAi.paddingRight
        val tbBaseBottom = binding.toolbarOpenchatAi.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutOpenchatAiRoot) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.toolbarOpenchatAi.setPadding(tbBaseLeft, tbBaseTop + topBars.top, tbBaseRight, tbBaseBottom)
            binding.layoutOpenchatAiRoot.post {
                if (_binding != null) updateComposerBottomInset()
            }
            insets
        }
        ViewCompat.requestApplyInsets(binding.layoutOpenchatAiRoot)

        ViewCompat.setWindowInsetsAnimationCallback(
            binding.layoutOpenchatAiRoot,
            object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        wasNearBottomOnImePrepare = isMessagesNearBottom()
                    }
                }

                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: MutableList<WindowInsetsAnimationCompat>
                ): WindowInsetsCompat {
                    val hasImeAnim = runningAnimations.any { it.typeMask and WindowInsetsCompat.Type.ime() != 0 }
                    if (hasImeAnim) {
                        val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                        updateComposerBottomInset(animatedBottomOverride = imeBottom)
                        if (wasNearBottomOnImePrepare && adapter.itemCount > 0) {
                            scrollToLatestMessage()
                        }
                    }
                    return insets
                }

                override fun onEnd(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        updateComposerBottomInset()
                        if (wasNearBottomOnImePrepare && adapter.itemCount > 0) {
                            binding.recyclerOpenchatAiMessages.post { scrollToLatestMessage() }
                        }
                    }
                }
            }
        )

        binding.layoutOpenchatAiRoot.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateComposerBottomInset()
        }

        binding.recyclerOpenchatAiMessages.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            if (bottom < oldBottom && adapter.itemCount > 0 && isMessagesNearBottom(threshold = 2)) {
                binding.recyclerOpenchatAiMessages.post { scrollToLatestMessage() }
            }
        }
    }

    private fun updateEmptyStateDensity(imeVisible: Boolean, density: Float) {
        val outerPadV = ((if (imeVisible) 10 else 20) * density).toInt()
        val outerPadH = (18 * density).toInt()
        binding.layoutOpenchatAiEmptyContent.setPadding(outerPadH, outerPadV, outerPadH, outerPadV)

        val heroPadV = ((if (imeVisible) 14 else 22) * density).toInt()
        val heroPadH = (20 * density).toInt()
        binding.layoutOpenchatAiHero.setPadding(heroPadH, heroPadV, heroPadH, heroPadV)
        binding.textOpenchatAiEmptyBody.visibility = if (imeVisible) View.GONE else View.VISIBLE
    }

    private fun isMessagesNearBottom(threshold: Int = 1): Boolean {
        val count = adapter.itemCount
        if (count <= 0) return true
        val lm = binding.recyclerOpenchatAiMessages.layoutManager as? LinearLayoutManager ?: return true
        val lastVisible = lm.findLastVisibleItemPosition()
        return lastVisible == RecyclerViewNoPosition || lastVisible >= count - 1 - threshold
    }

    private fun scrollToLatestMessage() {
        val count = adapter.itemCount
        if (count > 0) {
            binding.recyclerOpenchatAiMessages.scrollToPosition(count - 1)
        }
    }

    private fun setupToolbar() {
        binding.toolbarOpenchatAi.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }
        binding.btnOpenchatAiModelToggle.setOnClickListener {
            viewModel.toggleModel()
        }
        binding.btnOpenchatAiSettings.setOnClickListener {
            AppMotion.startActivityAnimated(
                requireActivity(),
                Intent(requireContext(), OpenChatAISettingsActivity::class.java)
            )
        }
        binding.btnOpenchatAiReset.setOnClickListener {
            viewModel.resetConversation()
        }
    }

    private fun setupRecyclerView() {
        adapter = OpenChatAiMessageAdapter { responseText ->
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.openchat_ai_title), responseText))
            Toast.makeText(requireContext(), getString(R.string.openchat_ai_response_copied), Toast.LENGTH_SHORT).show()
        }
        binding.recyclerOpenchatAiMessages.apply {
            layoutManager = LinearLayoutManager(requireContext()).apply {
                stackFromEnd = true
            }
            adapter = this@OpenChatAiFragment.adapter
            DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = false)
        }
    }

    private fun setupSuggestions() {
        val fillPrompt: (String) -> Unit = { prompt ->
            binding.etOpenchatAiPrompt.setText(prompt)
            binding.etOpenchatAiPrompt.setSelection(prompt.length)
            binding.etOpenchatAiPrompt.requestFocus()
            activity?.window?.let { win ->
                WindowInsetsControllerCompat(win, binding.etOpenchatAiPrompt).show(WindowInsetsCompat.Type.ime())
            }
        }
        binding.cardSuggestDraft.setOnClickListener {
            fillPrompt("Help me draft a polite and friendly message saying I'll be 10 minutes late.")
        }
        binding.cardSuggestTranslate.setOnClickListener {
            fillPrompt("Translate this to Spanish: Looking forward to catching up later today!")
        }
        binding.cardSuggestSummarize.setOnClickListener {
            fillPrompt("Summarize these meeting notes into 3 quick bullet points:\n")
        }
        binding.cardSuggestBrainstorm.setOnClickListener {
            fillPrompt("Give me 4 creative weekend hangout ideas to suggest in a group chat.")
        }
    }

    private fun setupComposer() {
        binding.btnOpenchatAiSend.setOnClickListener {
            submitPrompt()
        }
        binding.etOpenchatAiPrompt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitPrompt()
                true
            } else {
                false
            }
        }
        binding.btnOpenchatAiRetry.setOnClickListener {
            val failedPrompt = viewModel.screenState.value.lastFailedPrompt
            if (!failedPrompt.isNullOrBlank()) {
                viewModel.clearError()
                viewModel.sendPrompt(failedPrompt)
            } else {
                viewModel.clearError()
            }
        }
    }

    private fun submitPrompt() {
        val text = binding.etOpenchatAiPrompt.text?.toString().orEmpty()
        if (text.isBlank()) return
        binding.etOpenchatAiPrompt.setText("")
        viewModel.sendPrompt(text)
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        applyAiTheme(resolved)
                    }
                }
                launch {
                    viewModel.screenState.collect { state ->
                        val hasMessages = state.messages.isNotEmpty()
                        isEmptyVisible = !hasMessages
                        binding.layoutOpenchatAiEmpty.visibility = if (hasMessages) View.GONE else View.VISIBLE
                        binding.recyclerOpenchatAiMessages.visibility = if (hasMessages) View.VISIBLE else View.GONE
                        syncEmptyStateLottie()

                        val isReasoner = state.selectedModel == DeepSeekModelOption.REASONER
                        binding.btnOpenchatAiModelToggle.text = getString(
                            if (isReasoner) R.string.openchat_ai_model_r1 else R.string.openchat_ai_model_chat
                        )
                        val defaultSubtitle = getString(
                            if (isReasoner) R.string.openchat_ai_subtitle_r1 else R.string.openchat_ai_subtitle_chat
                        )
                        binding.textOpenchatAiSubtitle.text = state.activeRuntimeLabel?.takeIf { it.isNotBlank() }
                            ?: defaultSubtitle

                        binding.viewOpenchatAiActiveDot.visibility =
                            if (state.isAgentActive) View.VISIBLE else View.GONE

                        adapter.submitList(state.messages) {
                            if (state.messages.isNotEmpty()) {
                                scrollToLatestMessage()
                            }
                        }

                        val errorState = state.inferenceState as? OpenChatAiUiState.Error
                        if (errorState != null) {
                            binding.cardOpenchatAiError.visibility = View.VISIBLE
                            binding.textOpenchatAiError.text = errorState.message
                        } else {
                            binding.cardOpenchatAiError.visibility = View.GONE
                        }

                        val isBusy = state.inferenceState is OpenChatAiUiState.Loading ||
                            state.inferenceState is OpenChatAiUiState.Streaming
                        binding.btnOpenchatAiSend.isEnabled = !isBusy
                        binding.btnOpenchatAiSend.alpha = if (isBusy) 0.55f else 1.0f

                        val pendingCall = state.pendingConfirmationCall
                        if (pendingCall != null && lastPromptedCallId != pendingCall.callId) {
                            lastPromptedCallId = pendingCall.callId
                            activeConfirmationDialog?.dismiss()
                            val dlg = MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.openchat_ai_confirm_title)
                                .setMessage(
                                    state.pendingConfirmationPrompt
                                        ?: "Allow OpenChat AI to run ${pendingCall.toolName}?"
                                )
                                .setPositiveButton(R.string.openchat_ai_confirm_allow) { _, _ ->
                                    viewModel.confirmPendingToolAction()
                                }
                                .setNegativeButton(R.string.common_cancel) { _, _ ->
                                    viewModel.dismissPendingConfirmation()
                                }
                                .setOnCancelListener {
                                    viewModel.dismissPendingConfirmation()
                                }
                                .show()
                            GlassEffectStyler.styleDialog(requireContext(), dlg)
                            activeConfirmationDialog = dlg
                        } else if (pendingCall == null) {
                            lastPromptedCallId = null
                        }
                    }
                }
            }
        }
    }

    private fun applyAiTheme(resolved: ResolvedTheme) {
        val ctx = requireContext()
        val g = resolved.global
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)
        val primaryBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY)
        val density = resources.displayMetrics.density

        adapter.updateTheme(resolved)

        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom
        val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)
        val barBg = if (hasWallpaper) {
            ColorUtils.setAlphaComponent(g.surface, barAlpha)
        } else {
            GlassEffectStyler.computeGlassPanelColor(g.surface, resolved)
        }

        binding.layoutOpenchatAiRoot.setBackgroundColor(
            if (hasWallpaper) Color.TRANSPARENT else g.background
        )
        binding.recyclerOpenchatAiMessages.setBackgroundColor(Color.TRANSPARENT)
        binding.layoutOpenchatAiEmpty.setBackgroundColor(Color.TRANSPARENT)

        binding.toolbarOpenchatAi.setBackgroundColor(barBg)
        binding.toolbarOpenchatAi.setTitleTextColor(g.primaryText)
        binding.toolbarOpenchatAi.setNavigationIconTint(g.primaryText)
        binding.btnOpenchatAiSettings.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.btnOpenchatAiReset.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.viewOpenchatAiTopDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 140))

        val activeGreen = ContextCompat.getColor(
            ctx,
            if (resolved.isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green
        )
        binding.viewOpenchatAiActiveDot.backgroundTintList = ColorStateList.valueOf(activeGreen)
        binding.textOpenchatAiSubtitle.setTextColor(g.secondaryText)

        // Hero welcome card with gradient + glass rim adapting to custom wallpapers & dark/AMOLED themes
        val heroStart = ColorUtils.blendARGB(g.surface, g.primary, if (resolved.isDark) 0.18f else 0.12f)
        val heroEnd = g.surface
        val heroFillStart = GlassEffectStyler.computeGlassSurfaceColor(heroStart, resolved)
        val heroFillEnd = GlassEffectStyler.computeGlassSurfaceColor(heroEnd, resolved)
        val heroStroke = GlassEffectStyler.computeGlassBorderColor(cardTheme.borderColor, resolved)
        binding.layoutOpenchatAiHero.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(heroFillStart, heroFillEnd)
        ).apply {
            cornerRadius = 22f * density
            setStroke((1f * density).toInt().coerceAtLeast(1), heroStroke)
        }
        binding.layoutOpenchatAiEmptyIconFallback.backgroundTintList = ColorStateList.valueOf(g.primary)
        binding.imgOpenchatAiEmptyIcon.imageTintList = ColorStateList.valueOf(g.onPrimary)
        binding.textOpenchatAiEmptyHeading.setTextColor(g.primaryText)
        binding.textOpenchatAiEmptyBody.setTextColor(g.secondaryText)

        val tonalBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        val opaqueTonalBg = ColorUtils.setAlphaComponent(tonalBtn.backgroundColor, 255)
        val toggleFg = if (ColorUtils.calculateContrast(g.primary, opaqueTonalBg) >= 3.0) {
            g.primary
        } else {
            tonalBtn.textColor
        }
        binding.btnOpenchatAiModelToggle.backgroundTintList = ColorStateList.valueOf(tonalBtn.backgroundColor)
        binding.btnOpenchatAiModelToggle.setTextColor(toggleFg)
        binding.btnOpenchatAiModelToggle.iconTint = ColorStateList.valueOf(toggleFg)
        binding.btnOpenchatAiModelToggle.strokeColor = ColorStateList.valueOf(g.divider)

        binding.layoutOpenchatAiComposer.setBackgroundColor(barBg)
        binding.viewOpenchatAiComposerDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 140))
        GlassEffectStyler.styleContainer(
            view = binding.layoutOpenchatAiComposerShell,
            resolved = resolved,
            baseColor = g.surfaceVariant,
            cornerRadiusDp = 26f,
            borderColor = g.divider
        )
        binding.etOpenchatAiPrompt.setTextColor(g.primaryText)
        binding.etOpenchatAiPrompt.setHintTextColor(g.secondaryText)

        binding.btnOpenchatAiSend.backgroundTintList = ColorStateList.valueOf(primaryBtn.backgroundColor)
        binding.btnOpenchatAiSend.imageTintList = ColorStateList.valueOf(primaryBtn.iconColor)

        listOf(
            binding.cardSuggestDraft,
            binding.cardSuggestTranslate,
            binding.cardSuggestSummarize,
            binding.cardSuggestBrainstorm,
            binding.cardOpenchatAiError
        ).forEach { card ->
            GlassEffectStyler.styleCard(
                card = card,
                resolved = resolved,
                customBg = cardTheme.backgroundColor,
                customBorder = if (card === binding.cardOpenchatAiError) g.error else cardTheme.borderColor,
                cornerRadiusDp = cardTheme.cornerRadiusDp
            )
        }
        styleSuggestionCardChildren(binding.cardSuggestDraft, g.primary, g.primaryText, g.secondaryText)
        styleSuggestionCardChildren(binding.cardSuggestTranslate, g.primary, g.primaryText, g.secondaryText)
        styleSuggestionCardChildren(binding.cardSuggestSummarize, g.primary, g.primaryText, g.secondaryText)
        styleSuggestionCardChildren(binding.cardSuggestBrainstorm, g.primary, g.primaryText, g.secondaryText)

        binding.textOpenchatAiError.setTextColor(g.error)
        binding.btnOpenchatAiRetry.setTextColor(g.primary)
        latestAccentColor = g.primary
        syncEmptyStateLottie()
    }

    private fun styleSuggestionCardChildren(
        card: com.google.android.material.card.MaterialCardView,
        accentColor: Int,
        primaryTextColor: Int,
        secondaryTextColor: Int
    ) {
        val inner = card.getChildAt(0) as? ViewGroup ?: return
        (inner.getChildAt(0) as? android.widget.ImageView)?.imageTintList = ColorStateList.valueOf(accentColor)
        (inner.getChildAt(1) as? android.widget.TextView)?.setTextColor(primaryTextColor)
        (inner.getChildAt(2) as? android.widget.TextView)?.setTextColor(secondaryTextColor)
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieOpenchatAiEmpty,
            fallbackView = b.layoutOpenchatAiEmptyIconFallback,
            rawRes = R.raw.lottie_ai_sparkle,
            visible = isEmptyVisible,
            accentColor = latestAccentColor
        )
    }

    override fun onDestroyView() {
        activeConfirmationDialog?.dismiss()
        activeConfirmationDialog = null
        AppMotion.releaseLottie(_binding?.lottieOpenchatAiEmpty)
        ViewCompat.setWindowInsetsAnimationCallback(binding.layoutOpenchatAiRoot, null)
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val RecyclerViewNoPosition = -1
        private const val ARG_INITIAL_PROMPT = "initial_prompt"

        fun newInstance(initialPrompt: String? = null): OpenChatAiFragment {
            return OpenChatAiFragment().apply {
                arguments = Bundle().apply {
                    if (!initialPrompt.isNullOrBlank()) {
                        putString(ARG_INITIAL_PROMPT, initialPrompt)
                    }
                }
            }
        }
    }
}
