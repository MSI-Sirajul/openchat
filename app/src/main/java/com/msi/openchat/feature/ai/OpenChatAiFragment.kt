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
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OpenChatAiFragment : Fragment() {

    private var _binding: FragmentOpenchatAiBinding? = null
    private val binding get() = _binding!!

    private val viewModel: OpenChatAiViewModel by viewModels()
    private lateinit var adapter: OpenChatAiMessageAdapter
    private lateinit var historyAdapter: AiChatHistoryAdapter

    private var isImeVisible = false
    private var isHistoryDrawerOpen = false
    private var wasNearBottomOnImePrepare = true
    private var latestAccentColor: Int? = null
    private var latestResolvedTheme: ResolvedTheme? = null
    private var isEmptyVisible: Boolean = true
    private var lastHasMessages: Boolean? = null
    private var lastSubmittedMessages: List<OpenChatAiMessage>? = null
    private var activeConfirmationDialog: AlertDialog? = null
    private var lastPromptedCallId: String? = null
    private var pendingTxtExportContent: String? = null
    private var pendingMultiTxtExportFiles: List<AiSessionExportFile>? = null
    private val windowLocBuffer = IntArray(2)
    private lateinit var overflowHelper: OpenChatAiOverflowHelper
    private lateinit var shareHelper: OpenChatAiShareHelper

    private val createTxtDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val content = pendingTxtExportContent
        pendingTxtExportContent = null
        val ctx = context ?: return@registerForActivityResult
        if (uri == null || content.isNullOrBlank()) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                        out.flush()
                        true
                    } ?: false
                } catch (_: Throwable) {
                    false
                }
            }
            val currentCtx = context ?: return@launch
            Toast.makeText(
                currentCtx,
                currentCtx.getString(
                    if (saved) R.string.openchat_ai_share_saved_txt else R.string.openchat_ai_share_save_failed
                ),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private val openExportFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val files = pendingMultiTxtExportFiles
        pendingMultiTxtExportFiles = null
        val ctx = context ?: return@registerForActivityResult
        if (treeUri == null || files.isNullOrEmpty()) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val exportedCount = withContext(Dispatchers.IO) {
                writeFilesToDocumentTree(ctx, treeUri, files)
            }
            val currentCtx = context ?: return@launch
            if (exportedCount > 0) {
                viewModel.clearSessionSelection()
                Toast.makeText(
                    currentCtx,
                    currentCtx.getString(R.string.openchat_ai_history_export_multi_toast, exportedCount),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    currentCtx,
                    currentCtx.getString(R.string.openchat_ai_history_export_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private val historyDrawerBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (viewModel.screenState.value.isHistorySelectionMode) {
                viewModel.clearSessionSelection()
            } else {
                closeHistoryDrawer()
            }
        }
    }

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
        overflowHelper = OpenChatAiOverflowHelper(
            fragment = this,
            viewModel = viewModel,
            themeProvider = { latestResolvedTheme ?: com.msi.openchat.core.theme.ThemeRuntime.current(requireContext()) }
        )
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, historyDrawerBackCallback)
        setupKeyboardTracking()
        setupToolbar()
        setupRecyclerView()
        setupHistorySidebar()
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
        com.msi.openchat.feature.ai.media.AiMediaAudioController.stopAll()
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
            root.getLocationInWindow(windowLocBuffer)
            val fragmentBottomInWindow = windowLocBuffer[1] + root.height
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
                    var hasImeAnim = false
                    for (i in 0 until runningAnimations.size) {
                        if (runningAnimations[i].typeMask and WindowInsetsCompat.Type.ime() != 0) {
                            hasImeAnim = true
                            break
                        }
                    }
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

        binding.layoutOpenchatAiRoot.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                updateComposerBottomInset()
            }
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
        binding.btnOpenchatAiOverflow.setOnClickListener { anchor ->
            overflowHelper.showOverflowMenu(anchor)
        }
    }

    private fun setupRecyclerView() {
        shareHelper = OpenChatAiShareHelper(
            contextProvider = { context },
            lifecycleScope = viewLifecycleOwner.lifecycleScope,
            onRequestSaveTxt = { suggestedFileName, content ->
                pendingTxtExportContent = content
                try {
                    createTxtDocumentLauncher.launch(suggestedFileName)
                } catch (_: Throwable) {
                    pendingTxtExportContent = null
                    context?.let { ctx ->
                        Toast.makeText(
                            ctx,
                            ctx.getString(R.string.openchat_ai_share_save_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
        adapter = OpenChatAiMessageAdapter(
            onCopyClick = { markdownText ->
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.openchat_ai_title), markdownText))
                Toast.makeText(requireContext(), getString(R.string.openchat_ai_response_copied), Toast.LENGTH_SHORT).show()
            },
            onRegenerateClick = { message ->
                viewModel.regenerateResponse(message.id)
            },
            onShareClick = { message ->
                if (::shareHelper.isInitialized) {
                    shareHelper.showShareSheet(message.text)
                }
            },
            onCopyCodeClick = { codeText ->
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.openchat_ai_code_label), codeText))
                Toast.makeText(requireContext(), getString(R.string.openchat_ai_code_copied), Toast.LENGTH_SHORT).show()
            },
            onSettingsActionClick = { sectionKey ->
                val ctx = context ?: return@OpenChatAiMessageAdapter
                val intent = Intent(ctx, OpenChatAISettingsActivity::class.java)
                    .putExtra(OpenChatAISettingsActivity.EXTRA_INITIAL_SECTION, sectionKey)
                AppMotion.startActivityAnimated(requireActivity(), intent)
            }
        )
        binding.recyclerOpenchatAiMessages.apply {
            layoutManager = LinearLayoutManager(requireContext()).apply {
                stackFromEnd = true
            }
            adapter = this@OpenChatAiFragment.adapter
            DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = false)
        }
    }

    private fun setupHistorySidebar() {
        historyAdapter = AiChatHistoryAdapter(
            onSessionClick = { session ->
                if (viewModel.screenState.value.isHistorySelectionMode) {
                    viewModel.toggleSessionSelection(session.id)
                } else {
                    viewModel.loadConversationSession(session.id)
                    closeHistoryDrawer()
                }
            },
            onDeleteClick = { session ->
                viewModel.deleteConversationSession(session.id)
            },
            onSessionLongClick = { session ->
                viewModel.enterSessionSelection(session.id)
            }
        )
        binding.recyclerAiHistorySessions.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = historyAdapter
            DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = false)
        }
        binding.layoutOpenchatAiHistoryDrawer.apply {
            swipeEnabled = true
            onSwipeProgress = { fraction ->
                _binding?.viewAiHistoryScrim?.alpha = fraction
            }
            onSwipeCloseRequested = {
                closeHistoryDrawer()
            }
            onSwipeSnapOpenRequested = {
                snapHistoryDrawerOpen()
            }
        }
        setupScrimSwipeToClose()

        binding.btnOpenchatAiHistoryDrawer.setOnClickListener {
            if (isHistoryDrawerOpen) {
                closeHistoryDrawer()
            } else {
                openHistoryDrawer()
            }
        }
        binding.btnAiHistoryClose.setOnClickListener {
            closeHistoryDrawer()
        }
        binding.btnAiHistoryNewChat.setOnClickListener {
            viewModel.clearSessionSelection()
            viewModel.startNewConversation()
            closeHistoryDrawer()
        }
        binding.btnAiHistorySelectionClose.setOnClickListener {
            viewModel.clearSessionSelection()
        }
        binding.btnAiHistorySelectionShare.setOnClickListener {
            val selectedIds = viewModel.screenState.value.selectedSessionIds
            if (selectedIds.isEmpty()) return@setOnClickListener
            viewLifecycleOwner.lifecycleScope.launch {
                val exports = viewModel.buildSessionExports(selectedIds)
                if (_binding == null || exports.isEmpty()) return@launch
                if (::shareHelper.isInitialized) {
                    shareHelper.showSessionsShareSheet(exports) { files ->
                        launchExportSessionFiles(files)
                    }
                }
            }
        }
        binding.btnAiHistorySelectionExport.setOnClickListener {
            val selectedIds = viewModel.screenState.value.selectedSessionIds
            if (selectedIds.isEmpty()) return@setOnClickListener
            viewLifecycleOwner.lifecycleScope.launch {
                val exports = viewModel.buildSessionExports(selectedIds)
                if (_binding == null || exports.isEmpty()) return@launch
                launchExportSessionFiles(exports)
            }
        }
        binding.btnAiHistorySelectionDelete.setOnClickListener {
            val count = viewModel.screenState.value.selectedSessionIds.size
            if (count <= 0) return@setOnClickListener
            val dlg = MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.openchat_ai_history_delete_multi_title, count))
                .setMessage(getString(R.string.openchat_ai_history_delete_multi_message))
                .setNegativeButton(R.string.common_cancel, null)
                .setPositiveButton(R.string.common_delete) { _, _ ->
                    val deletedCount = viewModel.deleteSelectedSessions()
                    context?.let { ctx ->
                        Toast.makeText(
                            ctx,
                            ctx.getString(R.string.openchat_ai_history_deleted_multi_toast, deletedCount),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .show()
            GlassEffectStyler.styleDialog(requireContext(), dlg)
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupScrimSwipeToClose() {
        val touchSlop = android.view.ViewConfiguration.get(requireContext()).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false
        binding.viewAiHistoryScrim.setOnTouchListener { v, ev ->
            val b = _binding ?: return@setOnTouchListener false
            if (!isHistoryDrawerOpen) return@setOnTouchListener false
            val drawer = b.layoutOpenchatAiHistoryDrawer
            val width = drawer.width.takeIf { it > 0 }?.toFloat()
                ?: (298f * resources.displayMetrics.density)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    dragging = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragging && dx < -touchSlop && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        dragging = true
                    }
                    if (dragging) {
                        val tx = dx.coerceIn(-width, 0f)
                        drawer.translationX = tx
                        b.viewAiHistoryScrim.alpha = (1f + tx / width).coerceIn(0f, 1f)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        if (drawer.translationX < -width * 0.25f) {
                            closeHistoryDrawer()
                        } else {
                            snapHistoryDrawerOpen()
                        }
                    } else if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) {
                        v.performClick()
                        closeHistoryDrawer()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun launchExportSessionFiles(exports: List<AiSessionExportFile>) {
        if (exports.isEmpty()) return
        val ctx = context ?: return
        if (exports.size == 1) {
            val single = exports.first()
            pendingTxtExportContent = single.content
            try {
                createTxtDocumentLauncher.launch(single.fileName)
            } catch (_: Throwable) {
                pendingTxtExportContent = null
                Toast.makeText(ctx, getString(R.string.openchat_ai_share_save_failed), Toast.LENGTH_SHORT).show()
            }
        } else {
            pendingMultiTxtExportFiles = exports
            try {
                openExportFolderLauncher.launch(null)
            } catch (_: Throwable) {
                pendingMultiTxtExportFiles = null
                // Fallback to combined .txt file if SAF folder picker is unavailable
                pendingTxtExportContent = exports.joinToString("\n\n====================\n\n") { it.content }
                try {
                    createTxtDocumentLauncher.launch("OpenChat_AI_Conversations_${exports.size}.txt")
                } catch (_: Throwable) {
                    pendingTxtExportContent = null
                    Toast.makeText(ctx, getString(R.string.openchat_ai_history_export_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun writeFilesToDocumentTree(
        ctx: Context,
        treeUri: android.net.Uri,
        files: List<AiSessionExportFile>
    ): Int {
        return try {
            val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            var count = 0
            files.forEach { fileItem ->
                val targetUri = android.provider.DocumentsContract.createDocument(
                    ctx.contentResolver,
                    parentDocUri,
                    "text/plain",
                    fileItem.fileName
                )
                if (targetUri != null) {
                    ctx.contentResolver.openOutputStream(targetUri)?.use { out ->
                        out.write(fileItem.content.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    count++
                }
            }
            count
        } catch (_: Throwable) {
            0
        }
    }

    private fun snapHistoryDrawerOpen() {
        val b = _binding ?: return
        if (!isHistoryDrawerOpen) return
        val ctx = context ?: return
        val drawer = b.layoutOpenchatAiHistoryDrawer
        val scrim = b.viewAiHistoryScrim
        scrim.animate().cancel()
        drawer.animate().cancel()
        if (AppMotion.isSystemReducedMotion(ctx)) {
            scrim.alpha = 1f
            drawer.translationX = 0f
            return
        }
        scrim.animate().alpha(1f).setDuration(150L).start()
        drawer.animate()
            .translationX(0f)
            .setDuration(180L)
            .setInterpolator(android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f))
            .start()
    }

    private fun openHistoryDrawer() {
        val b = _binding ?: return
        if (isHistoryDrawerOpen) return
        isHistoryDrawerOpen = true
        historyDrawerBackCallback.isEnabled = true
        viewModel.refreshChatSessions()

        val ctx = context ?: return
        val drawer = b.layoutOpenchatAiHistoryDrawer
        val scrim = b.viewAiHistoryScrim
        scrim.animate().cancel()
        drawer.animate().cancel()

        val width = if (drawer.width > 0) {
            drawer.width.toFloat()
        } else {
            298f * resources.displayMetrics.density
        }
        latestResolvedTheme?.let { resolved ->
            applySeamlessSidebarSurface(drawer, resolved)
        }
        scrim.visibility = View.VISIBLE
        drawer.visibility = View.VISIBLE

        if (AppMotion.isSystemReducedMotion(ctx)) {
            scrim.alpha = 1f
            drawer.translationX = 0f
            return
        }

        scrim.alpha = 0f
        drawer.translationX = -width
        scrim.animate()
            .alpha(1f)
            .setDuration(200L)
            .start()
        drawer.animate()
            .translationX(0f)
            .setDuration(240L)
            .setInterpolator(android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f))
            .start()
    }

    private fun closeHistoryDrawer() {
        val b = _binding ?: return
        if (!isHistoryDrawerOpen) return
        isHistoryDrawerOpen = false
        historyDrawerBackCallback.isEnabled = false
        viewModel.clearSessionSelection()

        val ctx = context ?: return
        val drawer = b.layoutOpenchatAiHistoryDrawer
        val scrim = b.viewAiHistoryScrim
        scrim.animate().cancel()
        drawer.animate().cancel()

        if (AppMotion.isSystemReducedMotion(ctx)) {
            scrim.visibility = View.GONE
            drawer.visibility = View.GONE
            drawer.translationX = 0f
            scrim.alpha = 1f
            return
        }

        val width = if (drawer.width > 0) {
            drawer.width.toFloat()
        } else {
            298f * resources.displayMetrics.density
        }
        scrim.animate()
            .alpha(0f)
            .setDuration(160L)
            .withEndAction {
                if (_binding != null && !isHistoryDrawerOpen) {
                    scrim.visibility = View.GONE
                    scrim.alpha = 1f
                }
            }
            .start()
        drawer.animate()
            .translationX(-width)
            .setDuration(200L)
            .setInterpolator(android.view.animation.PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f))
            .withEndAction {
                if (_binding != null && !isHistoryDrawerOpen) {
                    drawer.visibility = View.GONE
                    drawer.translationX = 0f
                }
            }
            .start()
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
                        if (lastHasMessages != hasMessages) {
                            lastHasMessages = hasMessages
                            binding.layoutOpenchatAiEmpty.visibility = if (hasMessages) View.GONE else View.VISIBLE
                            binding.recyclerOpenchatAiMessages.visibility = if (hasMessages) View.VISIBLE else View.GONE
                            syncEmptyStateLottie()
                        }

                        if (binding.textOpenchatAiTitle.text?.toString() != state.providerTitle) {
                            binding.textOpenchatAiTitle.text = state.providerTitle
                        }
                        if (binding.textOpenchatAiSubtitle.text?.toString() != state.modelShortName) {
                            binding.textOpenchatAiSubtitle.text = state.modelShortName
                        }
                        overflowHelper.onStateUpdated(state)

                        val activeDotVis = if (state.isAgentActive) View.VISIBLE else View.GONE
                        if (binding.viewOpenchatAiActiveDot.visibility != activeDotVis) {
                            binding.viewOpenchatAiActiveDot.visibility = activeDotVis
                        }

                        if (lastSubmittedMessages !== state.messages) {
                            lastSubmittedMessages = state.messages
                            adapter.submitList(state.messages) {
                                if (_binding != null && state.messages.isNotEmpty()) {
                                    scrollToLatestMessage()
                                }
                            }
                        }

                        historyAdapter.submitSessions(
                            sessions = state.chatSessions,
                            currentSessionId = state.activeSessionId,
                            selectedIds = state.selectedSessionIds
                        )
                        val isSelectionMode = state.isHistorySelectionMode
                        val normalHeaderVis = if (isSelectionMode) View.GONE else View.VISIBLE
                        val selHeaderVis = if (isSelectionMode) View.VISIBLE else View.GONE
                        if (binding.layoutAiHistoryHeaderNormal.visibility != normalHeaderVis) {
                            binding.layoutAiHistoryHeaderNormal.visibility = normalHeaderVis
                        }
                        if (binding.layoutAiHistoryHeaderSelection.visibility != selHeaderVis) {
                            binding.layoutAiHistoryHeaderSelection.visibility = selHeaderVis
                        }
                        if (isSelectionMode) {
                            val countText = getString(
                                R.string.openchat_ai_history_selection_count,
                                state.selectedSessionIds.size
                            )
                            if (binding.textAiHistorySelectionCount.text?.toString() != countText) {
                                binding.textAiHistorySelectionCount.text = countText
                            }
                        }
                        val footerVis = if (isSelectionMode) View.GONE else View.VISIBLE
                        if (binding.layoutAiHistoryFooter.visibility != footerVis) {
                            binding.layoutAiHistoryFooter.visibility = footerVis
                            binding.dividerAiHistoryList.visibility = footerVis
                        }

                        val historyEmptyVis = if (state.chatSessions.isEmpty()) View.VISIBLE else View.GONE
                        if (binding.textAiHistoryEmpty.visibility != historyEmptyVis) {
                            binding.textAiHistoryEmpty.visibility = historyEmptyVis
                        }

                        val errorState = state.inferenceState as? OpenChatAiUiState.Error
                        if (errorState != null) {
                            if (binding.cardOpenchatAiError.visibility != View.VISIBLE) {
                                binding.cardOpenchatAiError.visibility = View.VISIBLE
                            }
                            if (binding.textOpenchatAiError.text?.toString() != errorState.message) {
                                binding.textOpenchatAiError.text = errorState.message
                            }
                        } else if (binding.cardOpenchatAiError.visibility != View.GONE) {
                            binding.cardOpenchatAiError.visibility = View.GONE
                        }

                        val isBusy = state.inferenceState is OpenChatAiUiState.Loading ||
                            state.inferenceState is OpenChatAiUiState.Streaming
                        if (binding.btnOpenchatAiSend.isEnabled == isBusy) {
                            binding.btnOpenchatAiSend.isEnabled = !isBusy
                            binding.btnOpenchatAiSend.alpha = if (isBusy) 0.55f else 1.0f
                        }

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
        if (latestResolvedTheme == resolved) return
        val ctx = requireContext()
        val g = resolved.global
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)
        val primaryBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY)
        val density = resources.displayMetrics.density

        adapter.updateTheme(resolved)

        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom

        binding.layoutOpenchatAiRoot.setBackgroundColor(
            if (hasWallpaper) Color.TRANSPARENT else g.background
        )
        binding.recyclerOpenchatAiMessages.setBackgroundColor(Color.TRANSPARENT)
        binding.layoutOpenchatAiEmpty.setBackgroundColor(Color.TRANSPARENT)

        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
            barView = binding.toolbarOpenchatAi,
            hostWindow = activity?.window,
            resolved = resolved,
            baseColor = g.surface,
            isBottomBar = false
        )
        binding.toolbarOpenchatAi.setTitleTextColor(g.primaryText)
        binding.toolbarOpenchatAi.setNavigationIconTint(g.primaryText)
        binding.textOpenchatAiTitle.setTextColor(g.primaryText)
        binding.btnOpenchatAiOverflow.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.viewOpenchatAiTopDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 140))

        val activeGreen = ContextCompat.getColor(
            ctx,
            if (resolved.isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green
        )
        binding.viewOpenchatAiActiveDot.backgroundTintList = ColorStateList.valueOf(activeGreen)
        binding.textOpenchatAiSubtitle.setTextColor(g.secondaryText)

        // Borderless hero sparkle & greeting directly over surface/wallpaper
        binding.layoutOpenchatAiHero.background = null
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
        binding.layoutOpenchatAiLogo.backgroundTintList = ColorStateList.valueOf(tonalBtn.backgroundColor)
        binding.imgOpenchatAiLogo.imageTintList = ColorStateList.valueOf(toggleFg)

        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
            barView = binding.layoutOpenchatAiComposer,
            hostWindow = activity?.window,
            resolved = resolved,
            baseColor = g.surface,
            isBottomBar = true
        )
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

        val badgeTint = ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 44 else 24)
        listOf(
            binding.cardSuggestDraft,
            binding.cardSuggestTranslate,
            binding.cardSuggestSummarize,
            binding.cardSuggestBrainstorm
        ).forEach { gridCard ->
            com.msi.openchat.core.ui.AppBlurHelper.applyCardRegionBlur(
                cardView = gridCard,
                hostWindow = activity?.window,
                resolved = resolved,
                cornerRadiusDp = 16f
            )
            styleSuggestionCardChildren(gridCard, g.primary, badgeTint, g.primaryText, g.secondaryText)
        }
        GlassEffectStyler.styleSurface(
            view = binding.cardOpenchatAiError,
            resolved = resolved,
            customBg = ColorUtils.setAlphaComponent(g.error, 20),
            customBorder = g.error,
            cornerRadiusDp = 12f,
            strokeWidthDp = 1f,
            preserveExactBg = true
        )

        binding.textOpenchatAiError.setTextColor(g.error)
        binding.btnOpenchatAiRetry.setTextColor(g.primary)

        // Style floating 3-line history button & blurred glass left sidebar drawer
        val pillBg = GlassEffectStyler.computeGlassSurfaceColor(g.surface, resolved)
        val pillStroke = GlassEffectStyler.computeGlassBorderColor(g.divider, resolved)
        binding.bgOpenchatAiHistoryDrawerPill.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(pillBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), pillStroke)
        }
        binding.iconOpenchatAiHistoryDrawer.imageTintList = ColorStateList.valueOf(g.primaryText)

        applySeamlessSidebarSurface(binding.layoutOpenchatAiHistoryDrawer, resolved)
        binding.badgeAiHistoryHeaderIcon.backgroundTintList = ColorStateList.valueOf(badgeTint)
        binding.iconAiHistoryHeaderSparkle.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textAiHistoryTitle.setTextColor(g.primaryText)
        binding.btnAiHistoryClose.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.btnAiHistorySelectionClose.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.textAiHistorySelectionCount.setTextColor(g.primaryText)
        binding.btnAiHistorySelectionShare.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.btnAiHistorySelectionExport.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.btnAiHistorySelectionDelete.imageTintList = ColorStateList.valueOf(g.error)
        binding.dividerAiHistoryTop.dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        binding.dividerAiHistoryList.dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        binding.textAiHistoryEmpty.setTextColor(g.secondaryText)

        // Bottom capsule "New Chat" button
        val capsuleRadiusPx = 999f * density
        val capsuleStroke = ColorUtils.setAlphaComponent(primaryBtn.textColor, if (resolved.isDark) 36 else 24)
        binding.btnAiHistoryNewChat.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = capsuleRadiusPx
            setColor(primaryBtn.backgroundColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), capsuleStroke)
        }
        binding.btnAiHistoryNewChat.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                val r = (view.height / 2f).coerceAtLeast(capsuleRadiusPx)
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        binding.btnAiHistoryNewChat.clipToOutline = true
        binding.iconAiHistoryNewChat.imageTintList = ColorStateList.valueOf(primaryBtn.iconColor)
        binding.textAiHistoryNewChat.setTextColor(primaryBtn.textColor)
        historyAdapter.updateTheme(resolved)

        latestAccentColor = g.primary
        latestResolvedTheme = resolved
        syncEmptyStateLottie()
    }

    private fun applySeamlessSidebarSurface(drawerView: View, resolved: ResolvedTheme) {
        val g = resolved.global
        drawerView.background = android.graphics.drawable.ColorDrawable(g.surface)
        drawerView.outlineProvider = null
        drawerView.clipToOutline = false
        drawerView.elevation = 0f
    }

    private fun styleSuggestionCardChildren(
        row: ViewGroup,
        accentColor: Int,
        badgeBgColor: Int,
        primaryTextColor: Int,
        secondaryTextColor: Int
    ) {
        val textViews = mutableListOf<android.widget.TextView>()
        fun collect(vg: ViewGroup) {
            for (i in 0 until vg.childCount) {
                when (val child = vg.getChildAt(i)) {
                    is android.widget.FrameLayout -> {
                        child.backgroundTintList = ColorStateList.valueOf(badgeBgColor)
                        collect(child)
                    }
                    is android.widget.ImageView -> child.imageTintList = ColorStateList.valueOf(accentColor)
                    is android.widget.TextView -> textViews.add(child)
                    is ViewGroup -> collect(child)
                }
            }
        }
        collect(row)
        textViews.getOrNull(0)?.setTextColor(primaryTextColor)
        textViews.getOrNull(1)?.setTextColor(secondaryTextColor)
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieOpenchatAiEmpty,
            fallbackView = b.layoutOpenchatAiEmptyIconFallback,
            rawRes = R.raw.lottie_ai_sparkle,
            visible = isEmptyVisible,
            accentColor = latestAccentColor,
            playWhenVisible = isResumed
        )
    }

    override fun onDestroyView() {
        historyDrawerBackCallback.isEnabled = false
        isHistoryDrawerOpen = false
        com.msi.openchat.feature.ai.media.AiMediaAudioController.stopAll()
        com.msi.openchat.feature.ai.media.AiMediaPlayerDialog.dismissActive()
        overflowHelper.dismissAll()
        if (::shareHelper.isInitialized) {
            shareHelper.dismiss()
        }
        pendingTxtExportContent = null
        pendingMultiTxtExportFiles = null
        activeConfirmationDialog?.dismiss()
        activeConfirmationDialog = null
        lastHasMessages = null
        lastSubmittedMessages = null
        latestResolvedTheme = null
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
