package com.msi.openchat.feature.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.MediaController
import android.widget.PopupWindow
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import coil.load
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentChatBinding
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.motion.OpenChatMotionEngine
import com.msi.openchat.core.performance.DevicePerformanceTier
import com.msi.openchat.core.presence.PresenceHelper
import com.msi.openchat.core.theme.BubbleThemeAdapter
import com.msi.openchat.core.theme.ChatThemeAdapter
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.voice.AudioRecorderHelper
import com.msi.openchat.feature.voice.VoiceHoldGestureController
import com.msi.openchat.feature.voice.VoiceRecordingManager
import com.msi.openchat.feature.voice.VoiceRecordingPanelController
import kotlinx.coroutines.launch

class ChatFragment : Fragment() {

    private var _binding: FragmentChatBinding? = null
    private val binding get() = _binding!!

    private lateinit var conversationId: String
    private lateinit var contactName: String
    private var contactId: String = ""
    private var autoSendHi: Boolean = false
    private var typingAnimator: AnimatorSet? = null
    private var lastTailMessageId: String? = null
    private var lastSubmittedMessages: List<Message>? = null
    private var lastRenderedHeaderKey: Triple<String, String?, Boolean>? = null
    private var lastPlaybackKey: Triple<String?, Float, Float>? = null
    private var lastSmartRepliesKey: Pair<Boolean, List<String>>? = null
    private var hasHandledConversationDeletion: Boolean = false
    private var pendingChatPrivacyAction: (() -> Unit)? = null
    private var latestAccentColor: Int? = null
    private var isChatEmptyVisible: Boolean = false
    private var activeOverflowPopup: PopupWindow? = null
    private var isSearchBarOpen: Boolean = false
    private var searchMatchMessageIds: List<String> = emptyList()
    private var currentSearchMatchIndex: Int = -1
    private var jumpUnreadCount: Int = 0
    private var lastAnimatedSentId: String? = null
    private var holdRecordStartX: Float = 0f
    private var holdRecordStartY: Float = 0f
    private var holdRecordStartTimeMs: Long = 0L
    private var holdRecordCancelled: Boolean = false
    private var holdRecordLocked: Boolean = false
    private var holdRecordActive: Boolean = false
    private var recordingPanelController: VoiceRecordingPanelController? = null
    private var holdGestureController: VoiceHoldGestureController? = null
    private var lastObservedRecState: AudioRecorderHelper.RecordingState = AudioRecorderHelper.RecordingState.IDLE

    private val createPinForChatLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val action = pendingChatPrivacyAction
        pendingChatPrivacyAction = null
        if (result.resultCode == android.app.Activity.RESULT_OK && action != null && isAdded) {
            action.invoke()
        }
    }

    private val chatViewModel: ChatViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ChatViewModel(conversationId, contactName, contactId) as T
            }
        }
    }

    private lateinit var chatMessageAdapter: ChatMessageAdapter
    private var interactionController: com.msi.openchat.feature.chat.interaction.MessageInteractionController? = null
    private var composerEmojiPicker: com.msi.openchat.feature.emoji.EmojiPickerSheet? = null
    private var isEmojiPanelOpen: Boolean = false
    private var wasNearBottomBeforeResize: Boolean = true
    private var lastNavBarBottomInset: Int = 0
    private var lastImeBottomInset: Int = 0
    private var inputBasePaddingLeft: Int = 0
    private var inputBasePaddingTop: Int = 0
    private var inputBasePaddingRight: Int = 0
    private var inputBasePaddingBottom: Int = 0
    private var pendingScrollRunnable: Runnable? = null
    private var hasSyncedInitialTranslations: Boolean = false
    private val interactionBackCallback = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val state = chatViewModel.uiState.value
            when {
                isSearchBarOpen -> closeInChatSearch()
                isEmojiPanelOpen -> hideInlineEmojiPanel()
                state.isSelectionMode -> chatViewModel.clearSelection()
                state.editingMessage != null || state.replyTarget != null -> {
                    val wasEditing = state.editingMessage != null
                    chatViewModel.cancelComposerMode()
                    if (wasEditing) binding.etMessageInput.setText("")
                }
            }
        }
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            com.msi.openchat.core.media.PersistableUriManager.takePersistablePermission(requireContext(), it)
            chatViewModel.sendImageUri(requireContext(), it)
        }
    }

    private val videoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            com.msi.openchat.core.media.PersistableUriManager.takePersistablePermission(requireContext(), it)
            chatViewModel.sendVideoUri(requireContext(), it)
        }
    }

    private val audioPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            com.msi.openchat.core.media.PersistableUriManager.takePersistablePermission(requireContext(), it)
            chatViewModel.sendAudioUri(requireContext(), it)
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            com.msi.openchat.core.media.PersistableUriManager.takePersistablePermission(requireContext(), it)
            chatViewModel.sendFileUri(requireContext(), it)
        }
    }

    private val micRecordingLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            chatViewModel.startVoiceRecording(AudioRecorderHelper.RecordingState.RECORDING_LOCKED)
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            com.msi.openchat.core.common.PermissionSettingsHelper.showPermissionSettingsDialog(
                activity = requireActivity(),
                message = getString(R.string.perm_mic_rationale)
            )
        } else {
            Toast.makeText(requireContext(), getString(R.string.chat_mic_required_record), Toast.LENGTH_SHORT).show()
        }
    }

    private val micCallLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            com.msi.openchat.feature.calls.AudioCallActivity.startOutgoing(
                context = requireContext(),
                contactId = contactId,
                contactName = contactName.ifBlank { getString(R.string.common_contact) }
            )
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            com.msi.openchat.core.common.PermissionSettingsHelper.showPermissionSettingsDialog(
                activity = requireActivity(),
                message = getString(R.string.perm_mic_rationale)
            )
        } else {
            Toast.makeText(requireContext(), getString(R.string.chat_mic_required_call), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            conversationId = it.getString(ARG_CONVERSATION_ID, "")
            contactName = it.getString(ARG_CONTACT_NAME, getString(R.string.common_contact))
            contactId = it.getString(ARG_CONTACT_ID, "")
            autoSendHi = it.getBoolean(ARG_AUTO_SEND_HI, false)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        (activity as? MainActivity)?.syncStatusBarColor()
        setupInsets()
        setupToolbar()
        setupInteractionController()
        setupRecyclerView()
        setupSelectionAndBanners()
        setupInputBar()
        setupRecordingBar()
        setupPreviewOverlay()
        observeViewModel()
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, interactionBackCallback)

        if (autoSendHi) {
            autoSendHi = false
            chatViewModel.sendDirectMessage(getString(R.string.common_hi))
        }
    }

    private fun handleCallEventTap(
        message: com.msi.openchat.data.model.Message,
        bubbleView: View,
        isOutgoing: Boolean
    ) {
        val ctx = context ?: return
        val call = message.callSession
        val uid = ServiceLocator.sessionManager.getUserId()
        if (call != null && com.msi.openchat.feature.calls.CallEventFormatter.isActive(
                call = call,
                currentUserId = uid,
                nowMs = System.currentTimeMillis(),
                isCurrentlyLive = com.msi.openchat.feature.calls.CallEventFormatter.isSessionLive(call)
            )
        ) {
            val peerName = contactName.ifBlank { getString(R.string.common_contact) }
            val isVideo = com.msi.openchat.feature.calls.CallEventFormatter.isVideo(call)
            val intent = if (isVideo) {
                when {
                    com.msi.openchat.feature.videocall.VideoCallManager.isCallActive() ->
                        com.msi.openchat.feature.videocall.VideoCallActivity.createResumeIntent(ctx)
                    !isOutgoing ->
                        com.msi.openchat.feature.videocall.VideoCallActivity.createIncomingIntent(
                            context = ctx,
                            callId = call.id,
                            callerId = call.callerId,
                            callerName = peerName
                        )
                    else -> {
                        com.msi.openchat.feature.videocall.VideoCallActivity.startOutgoing(ctx, contactId, peerName)
                        return
                    }
                }
            } else {
                when {
                    com.msi.openchat.service.call.CallSessionCoordinator.isActive() ->
                        com.msi.openchat.feature.calls.AudioCallActivity.createResumeIntent(
                            context = ctx,
                            callId = call.id,
                            contactId = contactId,
                            contactName = peerName,
                            isIncoming = !isOutgoing
                        )
                    !isOutgoing ->
                        com.msi.openchat.feature.calls.AudioCallActivity.createIncomingIntent(
                            context = ctx,
                            callId = call.id,
                            callerId = call.callerId,
                            callerName = peerName
                        )
                    else ->
                        com.msi.openchat.feature.calls.AudioCallActivity.createActiveIntent(
                            context = ctx,
                            callId = call.id,
                            contactId = contactId,
                            contactName = peerName,
                            isIncoming = false
                        )
                }
            }
            startActivity(intent)
            return
        }

        // Inactive call entry: open contextual quick actions menu (Call Back, Video Call, Details, Copy, Delete)
        interactionController?.showActionOverlay(
            anchorParent = binding.root,
            bubbleView = bubbleView,
            message = message,
            isOutgoing = isOutgoing,
            isStarred = false,
            displayMode = com.msi.openchat.feature.chat.interaction.MessageActionOverlayPopup.DisplayMode.MENU_ONLY
        )
    }

    private fun setupInteractionController() {
        interactionController = com.msi.openchat.feature.chat.interaction.MessageInteractionController(
            context = requireContext(),
            scope = viewLifecycleOwner.lifecycleScope,
            currentUserIdProvider = { ServiceLocator.sessionManager.getUserId() },
            senderNameResolver = { uid -> chatViewModel.resolveSenderName(uid) },
            onToggleReaction = { msg, emoji -> chatViewModel.toggleReaction(msg, emoji) },
            onReply = { msg ->
                chatViewModel.setReplyTarget(msg)
                binding.etMessageInput.requestFocus()
            },
            onEdit = { msg ->
                chatViewModel.startEditing(msg)
                binding.etMessageInput.setText(msg.content.orEmpty())
                binding.etMessageInput.setSelection(binding.etMessageInput.text?.length ?: 0)
                binding.etMessageInput.requestFocus()
            },
            onTogglePin = { msg -> chatViewModel.togglePinMessage(msg) },
            onToggleStar = { msg -> chatViewModel.toggleStarMessage(msg) },
            onDeleteForMe = { msgs -> chatViewModel.deleteMessagesForMe(msgs) },
            onDeleteForEveryone = { msgs -> chatViewModel.deleteMessagesForEveryone(msgs) },
            onForwardTo = { msgs, targetConvId, targetRecipientId, _ ->
                chatViewModel.forwardMessages(msgs, targetConvId, targetRecipientId)
            },
            onEnterSelectionMode = { msg -> chatViewModel.enterSelectionMode(msg) },
            onTranslated = { msgId, lang, translated ->
                chatViewModel.saveMessageTranslation(msgId, lang, translated)
                chatMessageAdapter.setMessageTranslation(msgId, lang, translated)
            },
            onCallBack = { _ ->
                binding.btnChatCall.performClick()
            },
            onVideoCall = { _ ->
                binding.btnChatVideoCall.performClick()
            }
        )
    }

    private fun setupSelectionAndBanners() {
        binding.btnSelectionClose.setOnClickListener { chatViewModel.clearSelection() }
        binding.btnSelectionReply.setOnClickListener {
            val selected = chatViewModel.getSelectedMessages()
            if (selected.size == 1) {
                chatViewModel.clearSelection()
                chatViewModel.setReplyTarget(selected.first())
                binding.etMessageInput.requestFocus()
            }
        }
        binding.btnSelectionStar.setOnClickListener { chatViewModel.starSelectedMessages() }
        binding.btnSelectionCopy.setOnClickListener {
            interactionController?.copyMultipleMessages(chatViewModel.getSelectedMessages())
            chatViewModel.clearSelection()
        }
        binding.btnSelectionForward.setOnClickListener {
            val selected = chatViewModel.getSelectedMessages()
            if (selected.isNotEmpty()) {
                interactionController?.showForwardPicker(selected)
            }
        }
        binding.btnSelectionDelete.setOnClickListener {
            val selected = chatViewModel.getSelectedMessages()
            if (selected.isNotEmpty()) {
                interactionController?.showDeleteDialog(selected)
            }
        }
        binding.btnCancelReplyEdit.setOnClickListener {
            val wasEditing = chatViewModel.uiState.value.editingMessage != null
            chatViewModel.cancelComposerMode()
            if (wasEditing) binding.etMessageInput.setText("")
        }
        binding.layoutPinnedBanner.setOnClickListener {
            val pinned = chatViewModel.uiState.value.pinnedMessage ?: return@setOnClickListener
            jumpToAndHighlightMessage(pinned.id)
        }
        binding.btnUnpinBanner.setOnClickListener {
            val pinned = chatViewModel.uiState.value.pinnedMessage ?: return@setOnClickListener
            chatViewModel.togglePinMessage(pinned)
        }
        binding.btnJumpToBottom.setOnClickListener {
            jumpUnreadCount = 0
            updateJumpToBottomUi(visible = false)
            chatViewModel.clearUnreadDivider()
            scrollToLatestMessage()
        }
        binding.etChatSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                updateInChatSearchMatches(s?.toString().orEmpty(), jumpToLatest = true)
            }
        })
        binding.btnChatSearchPrev.setOnClickListener { navigateInChatSearch(delta = -1) }
        binding.btnChatSearchNext.setOnClickListener { navigateInChatSearch(delta = 1) }
        binding.btnChatSearchClose.setOnClickListener { closeInChatSearch() }
    }

    private fun openInChatSearch() {
        val b = _binding ?: return
        isSearchBarOpen = true
        OpenChatMotionEngine.fadeZoomIn(
            view = b.layoutChatSearchBar,
            durationMs = OpenChatMotionEngine.DURATION_FAST + 20L,
            startScale = 0.94f
        )
        b.etChatSearch.requestFocus()
        val imm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.showSoftInput(b.etChatSearch, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        updateInChatSearchMatches(b.etChatSearch.text?.toString().orEmpty(), jumpToLatest = false)
        interactionBackCallback.isEnabled = true
    }

    private fun closeInChatSearch() {
        val b = _binding ?: return
        isSearchBarOpen = false
        searchMatchMessageIds = emptyList()
        currentSearchMatchIndex = -1
        b.etChatSearch.setText("")
        b.textChatSearchCount.visibility = View.GONE
        OpenChatMotionEngine.fadeZoomOut(
            view = b.layoutChatSearchBar,
            durationMs = 130L,
            endScale = 0.94f,
            hideAfter = true
        )
        val imm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(b.etChatSearch.windowToken, 0)
        val state = chatViewModel.uiState.value
        interactionBackCallback.isEnabled = isEmojiPanelOpen || state.isSelectionMode || state.replyTarget != null || state.editingMessage != null
    }

    private fun updateInChatSearchMatches(rawQuery: String, jumpToLatest: Boolean) {
        val b = _binding ?: return
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            searchMatchMessageIds = emptyList()
            currentSearchMatchIndex = -1
            b.textChatSearchCount.visibility = View.GONE
            b.btnChatSearchPrev.isEnabled = false
            b.btnChatSearchNext.isEnabled = false
            b.btnChatSearchPrev.alpha = 0.4f
            b.btnChatSearchNext.alpha = 0.4f
            return
        }
        val matches = chatViewModel.uiState.value.messages
            .filter { !it.isDeletedForEveryone && it.content?.contains(q, ignoreCase = true) == true }
            .map { it.id }
        searchMatchMessageIds = matches
        b.textChatSearchCount.visibility = View.VISIBLE
        if (matches.isEmpty()) {
            currentSearchMatchIndex = -1
            b.textChatSearchCount.text = getString(R.string.chat_search_no_results)
            b.btnChatSearchPrev.isEnabled = false
            b.btnChatSearchNext.isEnabled = false
            b.btnChatSearchPrev.alpha = 0.4f
            b.btnChatSearchNext.alpha = 0.4f
        } else {
            currentSearchMatchIndex = if (jumpToLatest || currentSearchMatchIndex !in matches.indices) {
                matches.lastIndex
            } else {
                currentSearchMatchIndex
            }
            b.textChatSearchCount.text = getString(R.string.chat_search_match_count, currentSearchMatchIndex + 1, matches.size)
            val canNav = matches.size > 1
            b.btnChatSearchPrev.isEnabled = canNav
            b.btnChatSearchNext.isEnabled = canNav
            b.btnChatSearchPrev.alpha = if (canNav) 1f else 0.4f
            b.btnChatSearchNext.alpha = if (canNav) 1f else 0.4f
            if (jumpToLatest) {
                jumpToAndHighlightMessage(matches[currentSearchMatchIndex])
            }
        }
    }

    private fun navigateInChatSearch(delta: Int) {
        val b = _binding ?: return
        val matches = searchMatchMessageIds
        if (matches.isEmpty()) return
        currentSearchMatchIndex = ((currentSearchMatchIndex + delta) % matches.size + matches.size) % matches.size
        b.textChatSearchCount.text = getString(R.string.chat_search_match_count, currentSearchMatchIndex + 1, matches.size)
        jumpToAndHighlightMessage(matches[currentSearchMatchIndex])
    }

    private fun updateJumpToBottomUi(visible: Boolean) {
        val b = _binding ?: return
        val container = b.layoutJumpToBottom
        if (visible) {
            if (container.visibility != View.VISIBLE) {
                OpenChatMotionEngine.fadeZoomIn(
                    view = container,
                    durationMs = OpenChatMotionEngine.DURATION_FAST,
                    startScale = 0.82f,
                    overshoot = true
                )
            }
            if (jumpUnreadCount > 0) {
                b.badgeJumpUnreadCount.visibility = View.VISIBLE
                b.badgeJumpUnreadCount.text = if (jumpUnreadCount > 99) "99+" else jumpUnreadCount.toString()
            } else {
                b.badgeJumpUnreadCount.visibility = View.GONE
            }
        } else {
            jumpUnreadCount = 0
            b.badgeJumpUnreadCount.visibility = View.GONE
            if (container.visibility == View.VISIBLE) {
                OpenChatMotionEngine.fadeZoomOut(
                    view = container,
                    durationMs = 120L,
                    endScale = 0.82f,
                    hideAfter = true
                )
            }
        }
    }

    private fun jumpToAndHighlightMessage(messageId: String) {
        val pos = chatMessageAdapter.findPositionById(messageId)
        if (pos == -1) {
            Toast.makeText(requireContext(), R.string.msg_action_original_not_loaded, Toast.LENGTH_SHORT).show()
            return
        }
        binding.recyclerMessages.smoothScrollToPosition(pos)
        binding.recyclerMessages.postDelayed({
            if (_binding != null) {
                chatMessageAdapter.triggerHighlight(messageId)
            }
        }, 220L)
    }

    private fun setupInsets() {
        val tbLeft = binding.toolbarChat.paddingLeft
        val tbTop = binding.toolbarChat.paddingTop
        val tbRight = binding.toolbarChat.paddingRight
        val tbBottom = binding.toolbarChat.paddingBottom

        val selLeft = binding.layoutSelectionToolbar.paddingLeft
        val selTop = binding.layoutSelectionToolbar.paddingTop
        val selRight = binding.layoutSelectionToolbar.paddingRight
        val selBottom = binding.layoutSelectionToolbar.paddingBottom

        inputBasePaddingLeft = binding.layoutInputBar.paddingLeft
        inputBasePaddingTop = binding.layoutInputBar.paddingTop
        inputBasePaddingRight = binding.layoutInputBar.paddingRight
        inputBasePaddingBottom = binding.layoutInputBar.paddingBottom

        val recLeft = binding.layoutRecordingBar.paddingLeft
        val recTop = binding.layoutRecordingBar.paddingTop
        val recRight = binding.layoutRecordingBar.paddingRight
        val recBottom = binding.layoutRecordingBar.paddingBottom

        val delLeft = binding.layoutDeletedUserNotice.paddingLeft
        val delTop = binding.layoutDeletedUserNotice.paddingTop
        val delRight = binding.layoutDeletedUserNotice.paddingRight
        val delBottom = binding.layoutDeletedUserNotice.paddingBottom

        val previewHeader = binding.layoutPreviewHeader
        val prevTop = previewHeader.paddingTop
        val prevLeft = previewHeader.paddingLeft
        val prevRight = previewHeader.paddingRight
        val prevBottom = previewHeader.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.coordinatorChat) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            lastNavBarBottomInset = navBars.bottom
            lastImeBottomInset = ime.bottom
            val bottomInset = maxOf(navBars.bottom, ime.bottom)

            binding.toolbarChat.setPadding(tbLeft, tbTop + topBars.top, tbRight, tbBottom)
            binding.layoutSelectionToolbar.setPadding(selLeft, selTop + topBars.top, selRight, selBottom)
            applyBottomInsetsForComposer()
            binding.layoutRecordingBar.setPadding(recLeft, recTop, recRight, recBottom + bottomInset)
            binding.layoutDeletedUserNotice.setPadding(delLeft, delTop, delRight, delBottom + bottomInset)
            previewHeader.setPadding(prevLeft, prevTop + topBars.top, prevRight, prevBottom)

            if (ime.bottom > 0 && isEmojiPanelOpen) {
                hideInlineEmojiPanel()
            }
            if (chatMessageAdapter.itemCount > 0 && (wasNearBottomBeforeResize || ime.bottom > 0 && isMessagesNearBottom(threshold = 5))) {
                scrollToLatestMessage(smooth = false)
            }
            insets
        }

        // Track every frame of the soft keyboard open/close animation so messages glide smoothly above the composer.
        ViewCompat.setWindowInsetsAnimationCallback(
            binding.coordinatorChat,
            object : androidx.core.view.WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                private var shouldPinDuringAnim = false

                override fun onPrepare(animation: androidx.core.view.WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        shouldPinDuringAnim = wasNearBottomBeforeResize || isMessagesNearBottom(threshold = 5)
                    }
                }

                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: MutableList<androidx.core.view.WindowInsetsAnimationCompat>
                ): WindowInsetsCompat {
                    val hasImeAnim = runningAnimations.any { (it.typeMask and WindowInsetsCompat.Type.ime()) != 0 }
                    if (hasImeAnim) {
                        val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
                        lastNavBarBottomInset = navBars.bottom
                        lastImeBottomInset = ime.bottom
                        applyBottomInsetsForComposer()
                        if (shouldPinDuringAnim && chatMessageAdapter.itemCount > 0) {
                            pinMessagesBottomImmediate()
                        }
                    }
                    return insets
                }

                override fun onEnd(animation: androidx.core.view.WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        val currentIme = ViewCompat.getRootWindowInsets(binding.coordinatorChat)
                            ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: lastImeBottomInset
                        lastImeBottomInset = currentIme
                        applyBottomInsetsForComposer()
                        if (shouldPinDuringAnim && chatMessageAdapter.itemCount > 0) {
                            scrollToLatestMessage(smooth = false)
                        }
                        shouldPinDuringAnim = false
                    }
                }
            }
        )
        ViewCompat.requestApplyInsets(binding.coordinatorChat)
    }

    private fun applyBottomInsetsForComposer() {
        val b = _binding ?: return
        val bottomInset = maxOf(lastNavBarBottomInset, lastImeBottomInset)
        if (isEmojiPanelOpen) {
            b.layoutInputBar.setPadding(
                inputBasePaddingLeft,
                inputBasePaddingTop,
                inputBasePaddingRight,
                inputBasePaddingBottom
            )
            b.containerInlineEmojiPanel.setPadding(0, 0, 0, lastNavBarBottomInset)
        } else {
            b.layoutInputBar.setPadding(
                inputBasePaddingLeft,
                inputBasePaddingTop,
                inputBasePaddingRight,
                inputBasePaddingBottom + bottomInset
            )
            b.containerInlineEmojiPanel.setPadding(0, 0, 0, 0)
        }
        holdGestureController?.updateBottomInset(bottomInset)
    }

    private fun pinMessagesBottomImmediate() {
        val b = _binding ?: return
        val count = chatMessageAdapter.itemCount
        if (count <= 0) return
        val lm = b.recyclerMessages.layoutManager as? LinearLayoutManager
        if (lm != null) {
            lm.scrollToPositionWithOffset(count - 1, -100000)
        } else {
            b.recyclerMessages.scrollToPosition(count - 1)
        }
    }

    private fun scrollToLatestMessage(smooth: Boolean = false) {
        val b = _binding ?: return
        pendingScrollRunnable?.let { b.recyclerMessages.removeCallbacks(it) }
        val scrollAction = Runnable {
            val safe = _binding ?: return@Runnable
            val count = chatMessageAdapter.itemCount
            if (count <= 0) return@Runnable
            val lastIndex = count - 1
            val lm = safe.recyclerMessages.layoutManager as? LinearLayoutManager
            if (smooth && lm != null) {
                val lastVisible = lm.findLastVisibleItemPosition()
                if (lastVisible != androidx.recyclerview.widget.RecyclerView.NO_POSITION && lastIndex - lastVisible <= 6) {
                    safe.recyclerMessages.smoothScrollToPosition(lastIndex)
                    // Confirm final offset once item height & composer inset settle so tall bubbles stay above composer.
                    safe.recyclerMessages.postDelayed({
                        val s = _binding ?: return@postDelayed
                        if (chatMessageAdapter.itemCount > 0 && s.recyclerMessages.canScrollVertically(1)) {
                            pinMessagesBottomImmediate()
                        }
                    }, 180L)
                    return@Runnable
                }
            }
            pinMessagesBottomImmediate()
        }
        pendingScrollRunnable = scrollAction
        b.recyclerMessages.post(scrollAction)
    }

    override fun onResume() {
        super.onResume()
        (activity as? MainActivity)?.syncStatusBarColor()
        chatViewModel.setChatForeground(true)
        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
            activity,
            getActivePrivacySurface()
        )
        if (isChatEmptyVisible) {
            syncEmptyStateLottie()
        }
    }

    fun getActivePrivacySurface(): com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface {
        if (_binding?.layoutFullscreenPreview?.visibility == View.VISIBLE) {
            return com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER
        }
        val ctx = context
        if (ctx != null && ::conversationId.isInitialized &&
            com.msi.openchat.core.privacy.ChatPrivacyManager.isProtected(ctx, conversationId)
        ) {
            return com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.PROTECTED_CHAT
        }
        return com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.STANDARD
    }

    private fun runAfterEnsuringLocalPin(action: () -> Unit) {
        val ctx = requireContext()
        if (com.msi.openchat.core.privacy.PrivacyPinManager.hasPinConfigured(ctx)) {
            action()
            return
        }
        Toast.makeText(ctx, getString(R.string.privacy_need_pin_for_chat_lock), Toast.LENGTH_SHORT).show()
        pendingChatPrivacyAction = action
        createPinForChatLauncher.launch(
            com.msi.openchat.feature.privacy.PrivacyAuthActivity.createCreatePinIntent(ctx)
        )
    }

    private fun setupToolbar() {
        binding.toolbarChat.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        binding.layoutContactHeader.setOnClickListener {
            if (contactId.isNotBlank()) {
                (activity as? MainActivity)?.navigateToProfile(contactId)
            }
        }

        // Initialize contact name and avatar immediately so header is never blank
        val initialName = contactName.ifBlank { getString(R.string.common_contact) }
        binding.textChatContactName.text = initialName
        binding.textChatContactStatus.text = getString(R.string.chat_status_offline)
        com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
            imageView = binding.imgChatAvatar,
            letterTextView = binding.textChatAvatar,
            avatarUrl = null,
            displayName = initialName
        )

        binding.btnChatVideoCall.setOnClickListener {
            if (chatViewModel.uiState.value.isContactDeleted) {
                Toast.makeText(requireContext(), getString(R.string.call_deleted_user_unavailable), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (contactId.isBlank()) {
                Toast.makeText(requireContext(), getString(R.string.chat_contact_info_unavailable), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (com.msi.openchat.service.call.CallSessionCoordinator.isActive()) {
                Toast.makeText(requireContext(), getString(R.string.call_video_blocked_by_voice), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (com.msi.openchat.feature.videocall.VideoCallManager.isCallActive()) {
                Toast.makeText(requireContext(), getString(R.string.call_video_already_active_alt), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            com.msi.openchat.feature.videocall.VideoCallActivity.startOutgoing(
                context = requireContext(),
                peerId = contactId,
                peerName = contactName.ifBlank { getString(R.string.common_contact) }
            )
        }

        binding.btnChatCall.setOnClickListener {
            if (chatViewModel.uiState.value.isContactDeleted) {
                Toast.makeText(requireContext(), getString(R.string.call_deleted_user_unavailable), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (contactId.isBlank()) {
                Toast.makeText(requireContext(), getString(R.string.chat_contact_info_unavailable), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (com.msi.openchat.feature.videocall.VideoCallManager.isCallActive()) {
                Toast.makeText(requireContext(), getString(R.string.call_voice_blocked_by_video_alt), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (com.msi.openchat.service.call.CallSessionCoordinator.isActive()) {
                Toast.makeText(requireContext(), getString(R.string.call_voice_already_active_alt), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val hasMicPermission = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (hasMicPermission) {
                com.msi.openchat.feature.calls.AudioCallActivity.startOutgoing(
                    context = requireContext(),
                    contactId = contactId,
                    contactName = contactName.ifBlank { getString(R.string.common_contact) }
                )
            } else {
                micCallLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        binding.btnChatMore.setOnClickListener { v ->
            activeOverflowPopup?.dismiss()
            val ctx = requireContext()
            val isConvMuted = com.msi.openchat.core.notification.ConversationMuteManager.isMuted(
                ctx,
                conversationId
            )
            val isConvLocked = com.msi.openchat.core.privacy.ChatPrivacyManager.isLocked(
                ctx,
                conversationId
            )
            val isConvHidden = com.msi.openchat.core.privacy.ChatPrivacyManager.isHidden(
                ctx,
                conversationId
            )

            val items = mutableListOf<com.msi.openchat.core.ui.OverflowMenuPopup.Item>()
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = 1,
                title = getString(R.string.chat_menu_view_profile),
                iconRes = R.drawable.ic_person_24
            ) {
                (activity as? MainActivity)?.navigateToProfile(contactId)
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = 2,
                title = getString(R.string.chat_menu_search),
                iconRes = R.drawable.ic_search_24,
                dividerAbove = true
            ) {
                openInChatSearch()
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = 3,
                title = getString(R.string.chat_menu_media_docs),
                iconRes = R.drawable.ic_image_24
            ) {
                val c = context ?: return@Item
                val title = contactName.ifBlank { getString(R.string.gallery_title_default) }
                startActivity(
                    com.msi.openchat.feature.chat.media.SharedMediaGalleryActivity.createIntent(
                        context = c,
                        conversationId = conversationId,
                        contactName = title
                    )
                )
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = 4,
                title = if (isConvMuted) {
                    getString(R.string.chat_menu_unmute_notifications)
                } else {
                    getString(R.string.chat_menu_mute_notifications)
                },
                iconRes = if (isConvMuted) R.drawable.ic_notifications_24 else R.drawable.ic_notifications_off_24
            ) {
                if (isConvMuted) {
                    com.msi.openchat.core.notification.ConversationMuteManager.unmuteConversation(
                        requireContext(),
                        conversationId
                    )
                    Toast.makeText(requireContext(), getString(R.string.chat_toast_unmuted), Toast.LENGTH_SHORT).show()
                } else {
                    val title = contactName.ifBlank { getString(R.string.common_contact) }
                    com.msi.openchat.feature.notifications.MuteDurationDialogHelper.show(
                        requireContext(),
                        title,
                        ServiceLocator.themeRuntime.resolvedTheme.value
                    ) { duration ->
                        com.msi.openchat.core.notification.ConversationMuteManager.muteConversation(
                            requireContext(),
                            conversationId,
                            duration
                        )
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.chat_toast_muted),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_TOGGLE_LOCK_CHAT,
                title = if (isConvLocked) {
                    getString(R.string.privacy_menu_unlock_chat)
                } else {
                    getString(R.string.privacy_menu_lock_chat)
                },
                iconRes = R.drawable.ic_lock_24,
                dividerAbove = true
            ) {
                val cCtx = requireContext()
                if (isConvLocked) {
                    com.msi.openchat.core.privacy.ChatPrivacyManager.setLocked(cCtx, conversationId, false)
                    com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
                        activity,
                        getActivePrivacySurface()
                    )
                    Toast.makeText(cCtx, getString(R.string.privacy_chat_unlocked_toast), Toast.LENGTH_SHORT).show()
                } else {
                    runAfterEnsuringLocalPin {
                        val c = context ?: return@runAfterEnsuringLocalPin
                        com.msi.openchat.core.privacy.ChatPrivacyManager.setLocked(c, conversationId, true)
                        com.msi.openchat.core.privacy.ChatPrivacyManager.markUnlocked(conversationId)
                        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
                            activity,
                            getActivePrivacySurface()
                        )
                        Toast.makeText(c, getString(R.string.privacy_chat_locked_toast), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_TOGGLE_HIDE_CHAT,
                title = if (isConvHidden) {
                    getString(R.string.privacy_menu_unhide_chat)
                } else {
                    getString(R.string.privacy_menu_hide_chat)
                },
                iconRes = R.drawable.ic_visibility_off_24
            ) {
                val cCtx = requireContext()
                if (isConvHidden) {
                    com.msi.openchat.core.privacy.ChatPrivacyManager.setHidden(cCtx, conversationId, false)
                    com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
                        activity,
                        getActivePrivacySurface()
                    )
                    Toast.makeText(cCtx, getString(R.string.privacy_chat_unhidden_toast), Toast.LENGTH_SHORT).show()
                } else {
                    runAfterEnsuringLocalPin {
                        val c = context ?: return@runAfterEnsuringLocalPin
                        com.msi.openchat.core.privacy.ChatPrivacyManager.setHidden(c, conversationId, true)
                        Toast.makeText(c, getString(R.string.privacy_chat_hidden_toast), Toast.LENGTH_SHORT).show()
                        parentFragmentManager.popBackStack()
                    }
                }
            }
            val currentTimerSec = chatViewModel.uiState.value.disappearingTimerSeconds
            val shortTimer = com.msi.openchat.core.privacy.DisappearingMessagesManager.formatShortLabel(currentTimerSec)
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_DISAPPEARING_MESSAGES,
                title = if (shortTimer.isNotBlank()) {
                    getString(R.string.disappearing_menu_with_timer, shortTimer)
                } else {
                    getString(R.string.disappearing_menu_title)
                },
                iconRes = R.drawable.ic_timer_24
            ) {
                showDisappearingMessagesDialog(currentTimerSec)
            }
            if (ServiceLocator.sessionManager.isOpenChatAiEnabled() && !chatViewModel.uiState.value.isContactDeleted) {
                items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = MENU_AI_SMART_REPLIES,
                    title = getString(R.string.chat_menu_ai_smart_replies),
                    iconRes = R.drawable.ic_sparkles_24,
                    dividerAbove = true
                ) { chatViewModel.generateSmartReplies() }
                items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = MENU_AI_POLISH_DRAFT,
                    title = getString(R.string.chat_menu_ai_polish_draft),
                    iconRes = R.drawable.ic_edit_24
                ) {
                    val draft = binding.etMessageInput.text?.toString().orEmpty()
                    if (draft.isBlank()) {
                        Toast.makeText(requireContext(), getString(R.string.chat_ai_draft_empty), Toast.LENGTH_SHORT).show()
                    } else {
                        chatViewModel.polishDraft(draft)
                    }
                }
                items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = MENU_AI_SUMMARIZE,
                    title = getString(R.string.chat_menu_ai_summarize),
                    iconRes = R.drawable.ic_subtitles_24
                ) {
                    Toast.makeText(requireContext(), getString(R.string.chat_ai_loading_summary), Toast.LENGTH_SHORT).show()
                    chatViewModel.summarizeConversation()
                }
                items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = MENU_AI_ASSISTANT,
                    title = getString(R.string.chat_menu_ai_assistant),
                    iconRes = R.drawable.ic_chat_24
                ) {
                    (activity as? MainActivity)?.navigateToOpenChatAi()
                }
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = 5,
                title = getString(R.string.chat_menu_clear_chat),
                iconRes = R.drawable.ic_cleaning_24,
                isDestructive = true,
                dividerAbove = true
            ) {
                val dlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                    .setTitle(getString(R.string.chat_clear_confirm_title))
                    .setMessage(getString(R.string.chat_clear_confirm_message))
                    .setNegativeButton(getString(R.string.common_cancel), null)
                    .setPositiveButton(getString(R.string.chat_clear_confirm_action)) { _, _ ->
                        chatViewModel.clearConversation()
                    }
                    .show()
                com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
            }
            items += com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                id = MENU_DELETE_CONVERSATION,
                title = getString(R.string.chat_menu_delete_conversation),
                iconRes = R.drawable.ic_delete_24,
                isDestructive = true
            ) {
                val dlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                    .setTitle(getString(R.string.home_delete_conv_confirm_title))
                    .setMessage(getString(R.string.home_delete_conv_confirm_message))
                    .setNegativeButton(getString(R.string.common_cancel), null)
                    .setPositiveButton(getString(R.string.common_delete)) { _, _ ->
                        chatViewModel.deleteConversation()
                    }
                    .show()
                com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
            }

            activeOverflowPopup = com.msi.openchat.core.ui.OverflowMenuPopup.show(
                anchor = v,
                items = items,
                hostWindow = activity?.window
            ) {
                activeOverflowPopup = null
            }
        }
    }

    private fun setupRecyclerView() {
        val currentUserId = ServiceLocator.sessionManager.getUserId()
        val isDark = ServiceLocator.themeManager.isDarkMode(requireContext())
        val initialRadius = ServiceLocator.sessionManager.getBubbleCornerRadiusDp()
        val initialScale = ServiceLocator.sessionManager.getBubbleSizeScale()
        val initialTransparency = ServiceLocator.sessionManager.getBubbleTransparencyPercent()

        chatMessageAdapter = ChatMessageAdapter(
            currentUserId = currentUserId,
            isDark = isDark,
            initialBubbleCornerRadiusDp = initialRadius,
            initialBubbleSizeScale = initialScale,
            initialBubbleTransparencyPercent = initialTransparency,
            onPlayVoice = { message -> chatViewModel.playVoiceMessage(message) },
            onResolveUrl = { ref, callback -> chatViewModel.resolveMediaUrl(ref, callback) },
            onMediaClick = { message, resolvedUrl ->
                showMediaPreview(message, resolvedUrl)
            },
            onAttachmentClick = { message ->
                openAttachmentWithCache(message)
            },
            onMessageLongPress = { message, bubbleView, isOutgoing ->
                val isStarred = chatViewModel.uiState.value.starredMessageIds.contains(message.id)
                interactionController?.showActionOverlay(
                    anchorParent = binding.root,
                    bubbleView = bubbleView,
                    message = message,
                    isOutgoing = isOutgoing,
                    isStarred = isStarred
                )
            },
            onMessageDoubleTap = { message ->
                chatViewModel.toggleReaction(
                    message,
                    com.msi.openchat.feature.chat.interaction.ReactionCatalog.defaultDoubleTapEmoji
                )
            },
            onReactionChipClick = { message, emoji ->
                chatViewModel.toggleReaction(message, emoji)
            },
            onReactionChipLongClick = { message ->
                interactionController?.showReactionsInfoDialog(message)
            },
            onReactionPillInspect = { anchorView, message, emoji ->
                interactionController?.showReactionsPopupBelow(anchorView, message, emoji)
            },
            onReplyQuoteClick = { replyToId ->
                jumpToAndHighlightMessage(replyToId)
            },
            onLinkPreviewClick = { url ->
                interactionController?.openSafeUrl(url)
            },
            onHideTranslationClick = { msgId ->
                chatViewModel.removeMessageTranslation(msgId)
                chatMessageAdapter.clearMessageTranslation(msgId)
            },
            onSelectionToggle = { message ->
                chatViewModel.toggleMessageSelection(message)
            },
            onRequestLinkPreview = { url, callback ->
                val appCtx = context?.applicationContext
                val enabled = appCtx?.let {
                    com.msi.openchat.core.web.WebEngineManager.getInstance(it).settingsManager.isLinkPreviewsEnabled
                } ?: true
                if (!enabled) {
                    callback(null)
                } else {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val data = com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine.fetchPreview(url, appCtx)
                        callback(data)
                    }
                }
            },
            onQuickEmojiClick = { message, bubbleView, isOutgoing ->
                val isStarred = chatViewModel.uiState.value.starredMessageIds.contains(message.id)
                interactionController?.showActionOverlay(
                    anchorParent = binding.root,
                    bubbleView = bubbleView,
                    message = message,
                    isOutgoing = isOutgoing,
                    isStarred = isStarred,
                    displayMode = com.msi.openchat.feature.chat.interaction.MessageActionOverlayPopup.DisplayMode.EMOJI_ONLY
                )
            },
            onQuickMoreClick = { message, bubbleView, isOutgoing ->
                val isStarred = chatViewModel.uiState.value.starredMessageIds.contains(message.id)
                interactionController?.showActionOverlay(
                    anchorParent = binding.root,
                    bubbleView = bubbleView,
                    message = message,
                    isOutgoing = isOutgoing,
                    isStarred = isStarred,
                    displayMode = com.msi.openchat.feature.chat.interaction.MessageActionOverlayPopup.DisplayMode.MENU_ONLY
                )
            },
            onRetryMessage = { message ->
                chatViewModel.retryFailedMessage(message)
            },
            onSeekVoice = { message, fraction ->
                chatViewModel.seekVoice(message, fraction)
            },
            onToggleVoiceSpeed = {
                chatViewModel.cycleVoiceSpeed()
            },
            onCallEventClick = { message, bubbleView, isOutgoing ->
                handleCallEventTap(message, bubbleView, isOutgoing)
            }
        )

        binding.recyclerMessages.apply {
            layoutManager = LinearLayoutManager(requireContext()).apply {
                stackFromEnd = true
                reverseLayout = false
            }
            adapter = chatMessageAdapter
            DevicePerformanceTier.optimizeRecyclerView(this, hasFixedSize = false)
            val swipeCallback = com.msi.openchat.feature.chat.interaction.MessageSwipeToReplyController(
                context = requireContext(),
                accentColorProvider = { latestAccentColor ?: ServiceLocator.themeRuntime.resolvedTheme.value.global.primary },
                messageAtPosition = { pos -> chatMessageAdapter.getMessageAt(pos) },
                isSelectionModeActive = { chatViewModel.uiState.value.isSelectionMode },
                onSwipeReply = { msg ->
                    chatViewModel.setReplyTarget(msg)
                    binding.etMessageInput.requestFocus()
                }
            )
            androidx.recyclerview.widget.ItemTouchHelper(swipeCallback).attachToRecyclerView(this)
            addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: androidx.recyclerview.widget.RecyclerView, newState: Int) {
                    if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING) {
                        chatMessageAdapter.hideQuickActions()
                    }
                }

                override fun onScrolled(recyclerView: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                    val nearBottom = isMessagesNearBottom(threshold = 2)
                    wasNearBottomBeforeResize = nearBottom || isMessagesNearBottom(threshold = 4)
                    if (nearBottom) {
                        updateJumpToBottomUi(visible = false)
                    } else if (chatMessageAdapter.itemCount > 0) {
                        updateJumpToBottomUi(visible = true)
                    }
                }
            })
            addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
                if (bottom < oldBottom && chatMessageAdapter.itemCount > 0 &&
                    (wasNearBottomBeforeResize || isEmojiPanelOpen || isMessagesNearBottom(threshold = 4))
                ) {
                    scrollToLatestMessage()
                }
            }
        }
        val composerLayoutWatcher = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val newH = bottom - top
            val oldH = oldBottom - oldTop
            if (newH > oldH && chatMessageAdapter.itemCount > 0 &&
                (wasNearBottomBeforeResize || isEmojiPanelOpen || isMessagesNearBottom(threshold = 4))
            ) {
                scrollToLatestMessage()
            }
        }
        binding.layoutInputBar.addOnLayoutChangeListener(composerLayoutWatcher)
        binding.layoutRecordingBar.addOnLayoutChangeListener(composerLayoutWatcher)
        binding.layoutReplyEditBar.addOnLayoutChangeListener(composerLayoutWatcher)
        binding.containerInlineEmojiPanel.addOnLayoutChangeListener(composerLayoutWatcher)
        val initialResolved = ServiceLocator.themeRuntime.resolvedTheme.value
        chatMessageAdapter.updateResolvedTheme(initialResolved)
        ChatThemeAdapter.apply(binding, initialResolved)
        recordingPanelController?.applyTheme(initialResolved)
        holdGestureController?.applyTheme(initialResolved)
        latestAccentColor = initialResolved.global.primary
    }

    private fun isMessagesNearBottom(threshold: Int = 2): Boolean {
        val count = chatMessageAdapter.itemCount
        if (count <= 0) return true
        val lm = binding.recyclerMessages.layoutManager as? LinearLayoutManager ?: return true
        val lastVisible = lm.findLastVisibleItemPosition()
        return lastVisible == androidx.recyclerview.widget.RecyclerView.NO_POSITION || lastVisible >= count - 1 - threshold
    }

    private fun applyTypingIndicatorBubbleStyle(
        cornerRadiusDp: Float,
        sizeScale: Float,
        transparencyPercent: Float = ServiceLocator.sessionManager.getBubbleTransparencyPercent()
    ) {
        val current = ServiceLocator.themeRuntime.resolvedTheme.value
        val overridden = current.copy(
            bubbles = current.bubbles.copy(
                cornerRadiusDp = cornerRadiusDp,
                sizeScale = sizeScale,
                transparencyPercent = transparencyPercent
            )
        )
        BubbleThemeAdapter.applyTypingIndicator(binding, overridden)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupInputBar() {
        binding.btnChatSendOrMic.setTag(R.id.tag_motion_icon_res, R.drawable.ic_mic_24)
        binding.btnChatEmoji.setTag(R.id.tag_motion_icon_res, R.drawable.ic_emoji_tab_smileys)

        binding.etMessageInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val text = s?.toString().orEmpty()
                chatViewModel.onInputTextChanged(text)
                if (text.isNotBlank()) {
                    OpenChatMotionEngine.animateIconSwap(binding.btnChatSendOrMic, R.drawable.ic_send_24)
                    binding.btnChatSendOrMic.contentDescription = getString(R.string.chat_send_message_cd)
                } else {
                    OpenChatMotionEngine.animateIconSwap(binding.btnChatSendOrMic, R.drawable.ic_mic_24)
                    binding.btnChatSendOrMic.contentDescription = getString(R.string.chat_record_voice_cd)
                }
                binding.btnChatSendOrMic.setColorFilter(
                    ServiceLocator.themeRuntime.resolvedTheme.value.chat.composerSendIcon
                )
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.etMessageInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                if (isEmojiPanelOpen) {
                    hideInlineEmojiPanel()
                }
                if (chatMessageAdapter.itemCount > 0 && isMessagesNearBottom(threshold = 3)) {
                    scrollToLatestMessage()
                }
            }
        }
        binding.etMessageInput.setOnClickListener {
            if (isEmojiPanelOpen) {
                hideInlineEmojiPanel()
            }
        }

        binding.btnChatSendOrMic.setColorFilter(
            ServiceLocator.themeRuntime.resolvedTheme.value.chat.composerSendIcon
        )

        binding.btnChatSendOrMic.setOnClickListener { v ->
            val text = binding.etMessageInput.text?.toString().orEmpty()
            if (text.isNotBlank()) {
                chatViewModel.sendTextMessage()
                binding.etMessageInput.setText("")
                scrollToLatestMessage()
            } else if (holdGestureController == null) {
                val hasMicPermission = ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasMicPermission) {
                    micRecordingLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    hideInlineEmojiPanel()
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    chatViewModel.startVoiceRecording(AudioRecorderHelper.RecordingState.RECORDING_LOCKED)
                }
            }
        }
        binding.btnChatSendOrMic.setOnTouchListener { v, event ->
            holdGestureController?.onMicButtonTouch(v, event) ?: false
        }

        binding.btnChatEmoji.setOnClickListener {
            if (isEmojiPanelOpen) {
                hideInlineEmojiPanel()
                binding.etMessageInput.requestFocus()
                val imm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(binding.etMessageInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } else {
                showInlineEmojiPanel()
            }
        }

        binding.btnChatAttach.setOnClickListener { v ->
            activeOverflowPopup?.dismiss()
            val items = listOf(
                com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = 1,
                    title = getString(R.string.chat_attach_photo),
                    iconRes = R.drawable.ic_image_24
                ) { photoPickerLauncher.launch(arrayOf("image/*")) },
                com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = 2,
                    title = getString(R.string.chat_attach_video),
                    iconRes = R.drawable.baseline_videocam_24
                ) { videoPickerLauncher.launch(arrayOf("video/*")) },
                com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = 3,
                    title = getString(R.string.chat_attach_audio),
                    iconRes = R.drawable.ic_music_note_24
                ) { audioPickerLauncher.launch(arrayOf("audio/*")) },
                com.msi.openchat.core.ui.OverflowMenuPopup.Item(
                    id = 4,
                    title = getString(R.string.chat_attach_document),
                    iconRes = R.drawable.ic_file_24
                ) { filePickerLauncher.launch(arrayOf("*/*")) }
            )
            activeOverflowPopup = com.msi.openchat.core.ui.OverflowMenuPopup.show(
                anchor = v,
                items = items,
                hostWindow = activity?.window
            ) {
                activeOverflowPopup = null
            }
        }

        binding.btnDismissSmartReplies.setOnClickListener {
            chatViewModel.dismissSmartReplies()
        }

        val suggestionButtons = listOf(
            binding.btnChatSuggestion1,
            binding.btnChatSuggestion2,
            binding.btnChatSuggestion3,
            binding.btnChatSuggestion4
        )
        suggestionButtons.forEach { suggestionButton ->
            suggestionButton.setOnClickListener {
                val text = suggestionButton.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    chatViewModel.sendDirectMessage(text)
                }
            }
        }
    }

    private fun setupRecordingBar() {
        val controller = VoiceRecordingPanelController(
            binding,
            object : VoiceRecordingPanelController.Actions {
                override fun onPlayPausePreviewClick() {
                    chatViewModel.toggleVoicePreviewPlayback()
                }

                override fun onCycleSpeedClick() {
                    chatViewModel.cycleVoicePreviewSpeed()
                }

                override fun onDeleteClick() {
                    chatViewModel.cancelVoiceRecording()
                }

                override fun onPauseResumeClick() {
                    if (chatViewModel.uiState.value.voiceRecorderState == VoiceRecordingManager.State.PAUSED) {
                        chatViewModel.resumeVoiceRecording()
                    } else {
                        chatViewModel.pauseVoiceRecording()
                    }
                }

                override fun onSendClick() {
                    chatViewModel.finishAndSendVoiceRecording()
                }

                override fun onWaveformSeekChanged(fraction: Float) {
                    chatViewModel.seekVoicePreview(fraction)
                }

                override fun onWaveformSeekFinished(fraction: Float) {
                    chatViewModel.seekVoicePreview(fraction)
                }
            }
        )
        controller.applyTheme(ServiceLocator.themeRuntime.resolvedTheme.value)
        recordingPanelController = controller

        val holdController = VoiceHoldGestureController(
            binding,
            object : VoiceHoldGestureController.Actions {
                override fun hasTextInComposer(): Boolean = !binding.etMessageInput.text.isNullOrBlank()

                override fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED

                override fun requestMicPermission() {
                    micRecordingLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }

                override fun onBeforeStartRecording() {
                    hideInlineEmojiPanel()
                }

                override fun onStartHoldRecording(): Boolean =
                    chatViewModel.startVoiceRecording(AudioRecorderHelper.RecordingState.RECORDING_HOLD)

                override fun onLockToBottomPanel() {
                    chatViewModel.lockVoiceRecording()
                }

                override fun onCancelRecording() {
                    chatViewModel.cancelVoiceRecording()
                }

                override fun onReleaseToSend() {
                    chatViewModel.finishAndSendVoiceRecording()
                }
            }
        )
        holdController.applyTheme(ServiceLocator.themeRuntime.resolvedTheme.value)
        holdController.updateBottomInset(maxOf(lastNavBarBottomInset, lastImeBottomInset))
        holdGestureController = holdController
    }

    private var activePreviewJob: kotlinx.coroutines.Job? = null
    private var activePreviewDownloadFile: java.io.File? = null
    private var activePreviewSourceUri: Uri? = null
    private var activePreviewMessage: Message? = null

    private fun setupPreviewOverlay() {
        binding.btnClosePreview.setOnClickListener {
            closePreviewOverlay()
        }
        binding.layoutFullscreenPreview.setOnClickListener {
            closePreviewOverlay()
        }
        binding.btnDownloadPreview.setOnClickListener {
            handleDownloadAction()
        }
    }

    private fun closePreviewOverlay() {
        activePreviewJob?.cancel()
        activePreviewJob = null
        try {
            binding.videoPreviewPlayer.setMediaController(null)
            binding.videoPreviewPlayer.stopPlayback()
        } catch (_: Exception) {}
        com.msi.openchat.core.motion.AppMotion.animateOverlayOut(binding.layoutFullscreenPreview) {
            _binding?.let { b ->
                b.imgPreviewPhoto.visibility = View.GONE
                b.videoPreviewPlayer.visibility = View.GONE
                b.progressPreviewLoading.visibility = View.GONE
                b.textPreviewError.visibility = View.GONE
            }
        }
        activePreviewDownloadFile = null
        activePreviewSourceUri = null
        activePreviewMessage = null
        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
            activity,
            getActivePrivacySurface()
        )
    }

    private fun handleDownloadAction() {
        val msg = activePreviewMessage ?: return
        val context = requireContext()

        val sourceFile = activePreviewDownloadFile
        if (sourceFile != null && sourceFile.exists()) {
            viewLifecycleOwner.lifecycleScope.launch {
                val result = com.msi.openchat.core.media.MediaDownloadManager.saveToExternalStorage(
                    context = context,
                    sourceFile = sourceFile,
                    displayName = msg.content,
                    type = msg.type
                )
                if (result.isSuccess) {
                    val subfolder = com.msi.openchat.core.media.MediaDownloadManager.getCacheSubfolder(msg.type).replaceFirstChar { it.uppercase() }
                    Toast.makeText(context, getString(R.string.chat_saved_to_folder, subfolder), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, getString(R.string.chat_save_failed, result.exceptionOrNull()?.message.orEmpty()), Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val sourceUri = activePreviewSourceUri
        if (sourceUri != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                val tempFile = com.msi.openchat.core.media.MediaCompressionManager.copyUriToTempFile(
                    context = context,
                    uriString = sourceUri.toString(),
                    mimeType = when (msg.type) {
                        "video" -> "video/mp4"
                        "audio", "voice" -> "audio/mp4"
                        "file" -> "application/octet-stream"
                        else -> "image/jpeg"
                    }
                )
                if (tempFile != null && tempFile.exists()) {
                    val result = com.msi.openchat.core.media.MediaDownloadManager.saveToExternalStorage(
                        context = context,
                        sourceFile = tempFile,
                        displayName = msg.content,
                        type = msg.type
                    )
                    tempFile.delete()
                    if (result.isSuccess) {
                        val subfolder = com.msi.openchat.core.media.MediaDownloadManager.getCacheSubfolder(msg.type).replaceFirstChar { it.uppercase() }
                        Toast.makeText(context, getString(R.string.chat_saved_to_folder, subfolder), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, getString(R.string.chat_save_failed, result.exceptionOrNull()?.message.orEmpty()), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, getString(R.string.chat_cannot_export_file), Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        Toast.makeText(context, getString(R.string.chat_media_still_loading), Toast.LENGTH_SHORT).show()
    }

    private fun showMediaPreview(message: Message, resolvedUrl: String?) {
        activePreviewJob?.cancel()
        activePreviewMessage = message
        activePreviewDownloadFile = null
        activePreviewSourceUri = null

        com.msi.openchat.core.motion.AppMotion.animateOverlayIn(binding.layoutFullscreenPreview)
        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
            activity,
            com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER
        )
        val isVideo = message.type == "video"
        val titleText = message.content?.takeIf { it.isNotBlank() && !it.startsWith("📷") && !it.startsWith("📹") }
            ?: if (isVideo) getString(R.string.chat_video_preview) else getString(R.string.chat_photo_preview)
        binding.textPreviewTitle.text = titleText

        // Reset views
        binding.imgPreviewPhoto.visibility = View.GONE
        binding.videoPreviewPlayer.visibility = View.GONE
        binding.textPreviewError.visibility = View.GONE
        binding.progressPreviewLoading.visibility = View.VISIBLE

        val context = requireContext()

        // 1. Check sender local content:// URI (zero copy)
        val localPath = message.localFilePath
        if (!localPath.isNullOrBlank() && localPath.startsWith("content://")) {
            val uri = Uri.parse(localPath)
            if (com.msi.openchat.core.media.PersistableUriManager.isUriAccessible(context, uri)) {
                activePreviewSourceUri = uri
                renderPreviewFromUri(uri, isVideo)
                return
            }
        }

        // 2. Check receiver cache lookup
        val cached = com.msi.openchat.core.media.MediaDownloadManager.getCachedFile(
            context = context,
            messageId = message.id,
            remoteUrl = message.mediaUrl ?: resolvedUrl,
            type = message.type,
            originalName = message.content
        )
        if (cached != null && cached.exists() && cached.length() > 0) {
            activePreviewDownloadFile = cached
            renderPreviewFromFile(cached, isVideo)
            return
        }

        // 3. Fallback: Download to cache first, then render from cache
        val effectiveUrl = message.mediaUrl?.takeIf { it.isNotBlank() } ?: resolvedUrl
        if (effectiveUrl.isNullOrBlank()) {
            binding.progressPreviewLoading.visibility = View.GONE
            binding.textPreviewError.visibility = View.VISIBLE
            binding.textPreviewError.text = getString(R.string.chat_media_unavailable)
            return
        }

        activePreviewJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = com.msi.openchat.core.media.MediaDownloadManager.downloadToCache(
                context = context,
                messageId = message.id,
                remoteUrl = effectiveUrl,
                type = message.type,
                originalName = message.content
            )
            val file = result.getOrNull()
            if (file != null && file.exists()) {
                activePreviewDownloadFile = file
                renderPreviewFromFile(file, isVideo)
            } else {
                binding.progressPreviewLoading.visibility = View.GONE
                binding.textPreviewError.visibility = View.VISIBLE
                binding.textPreviewError.text = getString(
                    R.string.chat_media_load_failed,
                    result.exceptionOrNull()?.message ?: getString(R.string.common_unknown_error)
                )
            }
        }
    }

    private fun renderPreviewFromUri(uri: Uri, isVideo: Boolean) {
        binding.progressPreviewLoading.visibility = View.GONE
        if (isVideo) {
            binding.videoPreviewPlayer.visibility = View.VISIBLE
            val mediaController = MediaController(requireContext())
            mediaController.setAnchorView(binding.videoPreviewPlayer)
            binding.videoPreviewPlayer.setMediaController(mediaController)
            binding.videoPreviewPlayer.setOnErrorListener { _, _, _ ->
                _binding?.let { b ->
                    b.videoPreviewPlayer.visibility = View.GONE
                    b.textPreviewError.visibility = View.VISIBLE
                    b.textPreviewError.text = getString(R.string.chat_media_unavailable)
                }
                true
            }
            binding.videoPreviewPlayer.setVideoURI(uri)
            binding.videoPreviewPlayer.setOnPreparedListener { mp ->
                mp.isLooping = true
                binding.videoPreviewPlayer.start()
            }
        } else {
            binding.imgPreviewPhoto.visibility = View.VISIBLE
            binding.imgPreviewPhoto.load(uri) {
                crossfade(true)
            }
        }
    }

    private fun renderPreviewFromFile(file: java.io.File, isVideo: Boolean) {
        binding.progressPreviewLoading.visibility = View.GONE
        if (isVideo) {
            binding.videoPreviewPlayer.visibility = View.VISIBLE
            val mediaController = MediaController(requireContext())
            mediaController.setAnchorView(binding.videoPreviewPlayer)
            binding.videoPreviewPlayer.setMediaController(mediaController)
            binding.videoPreviewPlayer.setOnErrorListener { _, _, _ ->
                _binding?.let { b ->
                    b.videoPreviewPlayer.visibility = View.GONE
                    b.textPreviewError.visibility = View.VISIBLE
                    b.textPreviewError.text = getString(R.string.chat_media_unavailable)
                }
                true
            }
            binding.videoPreviewPlayer.setVideoURI(Uri.fromFile(file))
            binding.videoPreviewPlayer.setOnPreparedListener { mp ->
                mp.isLooping = true
                binding.videoPreviewPlayer.start()
            }
        } else {
            binding.imgPreviewPhoto.visibility = View.VISIBLE
            binding.imgPreviewPhoto.load(file) {
                crossfade(true)
            }
        }
    }

    private fun openAttachmentWithCache(message: Message) {
        val context = requireContext()
        val localPath = message.localFilePath
        if (!localPath.isNullOrBlank() && localPath.startsWith("content://")) {
            val uri = Uri.parse(localPath)
            if (com.msi.openchat.core.media.PersistableUriManager.isUriAccessible(context, uri)) {
                com.msi.openchat.core.media.PersistableUriManager.openDocument(
                    context = context,
                    uri = uri,
                    mimeType = null,
                    displayName = message.content.orEmpty()
                )
                return
            }
        }

        val cached = com.msi.openchat.core.media.MediaDownloadManager.getCachedFile(
            context = context,
            messageId = message.id,
            remoteUrl = message.mediaUrl,
            type = "file",
            originalName = message.content
        )
        if (cached != null && cached.exists() && cached.length() > 0) {
            openLocalFile(context, cached, message.content.orEmpty())
            return
        }

        val remoteUrl = message.mediaUrl
        if (remoteUrl.isNullOrBlank()) {
            Toast.makeText(context, getString(R.string.chat_attachment_unavailable), Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(context, getString(R.string.chat_downloading_attachment), Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = com.msi.openchat.core.media.MediaDownloadManager.downloadToCache(
                context = context,
                messageId = message.id,
                remoteUrl = remoteUrl,
                type = "file",
                originalName = message.content
            )
            val file = result.getOrNull()
            if (file != null && file.exists()) {
                openLocalFile(context, file, message.content.orEmpty())
            } else {
                Toast.makeText(
                    context,
                    getString(R.string.chat_attachment_download_failed, result.exceptionOrNull()?.message.orEmpty()),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun openLocalFile(context: Context, file: java.io.File, displayName: String) {
        val authority = "${context.packageName}.fileprovider"
        val uri = try {
            androidx.core.content.FileProvider.getUriForFile(context, authority, file)
        } catch (_: Exception) {
            Uri.fromFile(file)
        }
        com.msi.openchat.core.media.PersistableUriManager.openDocument(
            context = context,
            uri = uri,
            mimeType = null,
            displayName = displayName
        )
    }

    private fun observeViewModel() {
        val vm = chatViewModel
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.sessionManager.openChatAiEnabled.collect { enabled ->
                        val deleted = vm.uiState.value.isContactDeleted
                        if (!enabled || deleted) {
                            vm.dismissSmartReplies()
                        }
                    }
                }
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        ChatThemeAdapter.apply(binding, resolved)
                        recordingPanelController?.applyTheme(resolved)
                        holdGestureController?.applyTheme(resolved)
                        chatMessageAdapter.updateResolvedTheme(resolved)
                        composerEmojiPicker?.applyTheme(resolved)
                        val state = vm.uiState.value
                        val isOnline = !state.isContactDeleted && PresenceHelper.isUserOnline(state.contactProfile)
                        binding.textChatContactStatus.setTextColor(
                            when {
                                !state.isContactDeleted && state.isContactTyping -> resolved.global.primary
                                isOnline -> resolved.global.online
                                else -> resolved.chat.toolbarSubtitle
                            }
                        )
                        (activity as? MainActivity)?.syncStatusBarColor()
                        latestAccentColor = resolved.global.primary
                        syncEmptyStateLottie()
                    }
                }
                launch {
                    vm.uiState.collect { state ->
                        renderState(state)
                    }
                }
            }
        }
    }

    private fun renderState(state: ChatUiState) {
        val isContactDeleted = state.isContactDeleted

        // Toolbar header info (only reload avatar/title when values actually change)
        val avatarUrl = com.msi.openchat.core.ui.AvatarHelper.resolveAvatarUrl(state.contactProfile)
        val headerKey = Triple(state.contactName, avatarUrl, isContactDeleted)
        if (headerKey != lastRenderedHeaderKey) {
            lastRenderedHeaderKey = headerKey
            binding.textChatContactName.text = state.contactName
            com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                imageView = binding.imgChatAvatar,
                letterTextView = binding.textChatAvatar,
                avatarUrl = avatarUrl,
                displayName = state.contactName
            )
            binding.btnChatVideoCall.visibility = if (isContactDeleted) View.GONE else View.VISIBLE
            binding.btnChatCall.visibility = if (isContactDeleted) View.GONE else View.VISIBLE
        }

        val isOnline = !isContactDeleted && PresenceHelper.isUserOnline(state.contactProfile)
        binding.dotChatOnline.visibility = if (isOnline) View.VISIBLE else View.GONE

        val baseStatusText = if (!isContactDeleted && state.isContactTyping) {
            getString(R.string.chat_status_typing)
        } else {
            PresenceHelper.formatPresenceStatus(state.contactProfile)
        }
        val activeTimerShort = com.msi.openchat.core.privacy.DisappearingMessagesManager.formatShortLabel(
            state.disappearingTimerSeconds
        )
        val statusText = if (activeTimerShort.isNotBlank() && !isContactDeleted && !state.isContactTyping) {
            "$baseStatusText • $activeTimerShort"
        } else {
            baseStatusText
        }
        if (binding.textChatContactStatus.text?.toString() != statusText) {
            binding.textChatContactStatus.text = statusText
        }
        val resolvedTheme = ServiceLocator.themeRuntime.resolvedTheme.value
        if (!isContactDeleted && state.isContactTyping) {
            binding.textChatContactStatus.setTextColor(resolvedTheme.global.primary)
        } else if (isOnline) {
            binding.textChatContactStatus.setTextColor(resolvedTheme.global.online)
        } else {
            binding.textChatContactStatus.setTextColor(resolvedTheme.chat.toolbarSubtitle)
        }

        // Sync Selection Mode Toolbar, Starred Badges, Pinned Banner & Reply/Edit Composer Bar
        chatMessageAdapter.updateSelectionState(state.isSelectionMode, state.selectedMessageIds)
        chatMessageAdapter.updateStarredIds(state.starredMessageIds)
        if (!hasSyncedInitialTranslations && state.messages.isNotEmpty()) {
            hasSyncedInitialTranslations = true
            val cached = chatViewModel.getCachedTranslationsForLoadedMessages()
            if (cached.isNotEmpty()) chatMessageAdapter.updateTranslations(cached)
        }
        interactionBackCallback.isEnabled = isSearchBarOpen || isEmojiPanelOpen || state.isSelectionMode || state.replyTarget != null || state.editingMessage != null
        chatMessageAdapter.updateUnreadDivider(state.firstUnreadMessageId, state.unreadDividerCount)

        if (state.isSelectionMode) {
            binding.toolbarChat.visibility = View.GONE
            binding.layoutSelectionToolbar.visibility = View.VISIBLE
            binding.textSelectionCount.text = getString(R.string.msg_action_selected_count, state.selectedMessageIds.size)
            binding.btnSelectionReply.visibility = if (state.selectedMessageIds.size == 1) View.VISIBLE else View.GONE
        } else {
            binding.layoutSelectionToolbar.visibility = View.GONE
            binding.toolbarChat.visibility = View.VISIBLE
        }

        val pinnedMsg = state.pinnedMessage
        if (pinnedMsg != null && !state.isSelectionMode) {
            binding.layoutPinnedBanner.visibility = View.VISIBLE
            binding.textPinnedSnippet.text = pinnedMsg.content?.takeIf { it.isNotBlank() } ?: when (pinnedMsg.type) {
                "image", "photo" -> "Photo"
                "video" -> "Video"
                "audio", "voice" -> "Voice message"
                else -> getString(R.string.msg_action_pinned_label)
            }
        } else {
            binding.layoutPinnedBanner.visibility = View.GONE
        }

        val editing = state.editingMessage
        val replying = state.replyTarget
        when {
            editing != null -> {
                binding.layoutReplyEditBar.visibility = View.VISIBLE
                binding.iconReplyEditBar.setImageResource(R.drawable.ic_edit_24)
                binding.textReplyEditTitle.text = getString(R.string.msg_action_edit_title)
                binding.textReplyEditSnippet.text = editing.content.orEmpty()
            }
            replying != null -> {
                binding.layoutReplyEditBar.visibility = View.VISIBLE
                binding.iconReplyEditBar.setImageResource(R.drawable.ic_reply_24)
                val who = if (replying.senderId == ServiceLocator.sessionManager.getUserId()) {
                    getString(R.string.msg_action_you)
                } else {
                    state.contactName
                }
                binding.textReplyEditTitle.text = getString(R.string.msg_action_replying_to, who)
                binding.textReplyEditSnippet.text = replying.content?.takeIf { it.isNotBlank() } ?: when (replying.type) {
                    "image", "photo" -> "Photo"
                    "video" -> "Video"
                    "audio", "voice" -> "Voice message"
                    else -> ""
                }
            }
            else -> binding.layoutReplyEditBar.visibility = View.GONE
        }

        // Messages list (avoid keystroke submitList churn that cancels DiffUtil commit scroll callbacks)
        val previousMessages = lastSubmittedMessages
        if (previousMessages !== state.messages && previousMessages != state.messages) {
            val newTailId = state.messages.lastOrNull()?.id
            val tailSenderId = state.messages.lastOrNull()?.senderId
            val currentUid = ServiceLocator.sessionManager.getUserId()
            val nearBottom = isMessagesNearBottom(threshold = 4)
            val isNewTail = state.messages.isNotEmpty() && newTailId != null && newTailId != lastTailMessageId
            val isFirstLoad = previousMessages == null
            val shouldScrollToBottom = isNewTail && (
                isFirstLoad ||
                    tailSenderId == currentUid ||
                    nearBottom ||
                    (lastImeBottomInset > 0 && wasNearBottomBeforeResize)
                )
            if (isNewTail && !nearBottom && tailSenderId != currentUid && previousMessages != null) {
                val addedIncoming = (state.messages.size - previousMessages.size).coerceAtLeast(1)
                jumpUnreadCount += addedIncoming
                updateJumpToBottomUi(visible = true)
            }
            lastTailMessageId = newTailId
            lastSubmittedMessages = state.messages
            val sentId = state.lastSentMessageId
            if (sentId != null && sentId != lastAnimatedSentId) {
                lastAnimatedSentId = sentId
                chatMessageAdapter.markNewlySentMessage(sentId)
            }
            chatMessageAdapter.submitList(state.messages) {
                if (shouldScrollToBottom && chatMessageAdapter.itemCount > 0) {
                    scrollToLatestMessage(smooth = !isFirstLoad)
                }
                if (isSearchBarOpen) {
                    updateInChatSearchMatches(binding.etChatSearch.text?.toString().orEmpty(), jumpToLatest = false)
                }
            }
        }

        val showEmptyState = !isContactDeleted && state.messages.isEmpty() && !state.isClearing
        isChatEmptyVisible = showEmptyState
        if (showEmptyState) {
            val resolvedName = state.contactName.ifBlank { getString(R.string.common_friend) }
            val titleText = getString(R.string.chat_empty_title, resolvedName)
            if (binding.textChatEmptyTitle.text?.toString() != titleText) {
                binding.textChatEmptyTitle.text = titleText
            }
            if (binding.layoutChatEmptyState.visibility != View.VISIBLE) {
                binding.layoutChatEmptyState.visibility = View.VISIBLE
            }
        } else {
            if (binding.layoutChatEmptyState.visibility != View.GONE) {
                binding.layoutChatEmptyState.visibility = View.GONE
            }
        }
        syncEmptyStateLottie()

        // Playback progress & speed update in adapter
        val playbackKey = Triple(state.currentlyPlayingMessageId, state.playbackProgress, state.playbackSpeed)
        if (playbackKey != lastPlaybackKey) {
            lastPlaybackKey = playbackKey
            chatMessageAdapter.updatePlaybackState(
                state.currentlyPlayingMessageId,
                state.playbackProgress,
                state.playbackSpeed
            )
        }

        // Real-time animated typing indicator
        if (!isContactDeleted && state.isContactTyping) {
            binding.textTypingLabel.text = getString(R.string.chat_user_typing, state.contactName)
            if (binding.layoutTypingIndicator.visibility != View.VISIBLE) {
                binding.layoutTypingIndicator.visibility = View.VISIBLE
                binding.layoutTypingIndicator.alpha = 0f
                binding.layoutTypingIndicator.animate().alpha(1f).setDuration(220).start()
                startTypingAnimation()
                binding.recyclerMessages.post {
                    val b = _binding ?: return@post
                    if (chatMessageAdapter.itemCount > 0) {
                        b.recyclerMessages.smoothScrollToPosition(chatMessageAdapter.itemCount - 1)
                    }
                }
            }
        } else {
            if (binding.layoutTypingIndicator.visibility == View.VISIBLE) {
                binding.layoutTypingIndicator.animate().alpha(0f).setDuration(200).withEndAction {
                    _binding?.layoutTypingIndicator?.visibility = View.GONE
                    stopTypingAnimation()
                }.start()
            } else {
                binding.layoutTypingIndicator.visibility = View.GONE
                stopTypingAnimation()
            }
        }

        // Media uploading progress
        binding.layoutUploadProgress.visibility = if (state.isUploadingMedia) View.VISIBLE else View.GONE

        // Composer / Recording / Deleted account bar
        if (isContactDeleted) {
            hideInlineEmojiPanel()
            holdGestureController?.resetImmediate()
            recordingPanelController?.resetImmediate()
            binding.layoutInputBar.visibility = View.GONE
            binding.layoutRecordingBar.visibility = View.GONE
            binding.layoutAiSmartReplies.visibility = View.GONE
            binding.layoutDeletedUserNotice.visibility = View.VISIBLE
        } else {
            binding.layoutDeletedUserNotice.visibility = View.GONE

            val vRecState = state.voiceRecorderState
            val recState = state.recordingState
            val isRecActive = vRecState != VoiceRecordingManager.State.IDLE
            if (isRecActive && recState == AudioRecorderHelper.RecordingState.RECORDING_HOLD) {
                recordingPanelController?.resetImmediate()
                if (binding.layoutInputBar.visibility != View.VISIBLE) {
                    binding.layoutInputBar.visibility = View.VISIBLE
                }
                holdGestureController?.updateDuration(state.recordingElapsedMs)
                holdGestureController?.updateAmplitude(state.recordingAmplitude)
                lastObservedRecState = recState
            } else if (isRecActive) {
                holdGestureController?.hideHoldOverlay(false)
                val waveArray = FloatArray(state.recordingWaveform.size) { i -> state.recordingWaveform[i] }
                recordingPanelController?.renderState(
                    vRecState,
                    state.recordingElapsedMs,
                    state.recordingPreviewPositionMs,
                    waveArray,
                    state.isRecordingPreviewPlaying,
                    state.recordingPreviewProgress,
                    state.recordingPreviewSpeed
                )
                lastObservedRecState = recState
            } else {
                if (lastObservedRecState != AudioRecorderHelper.RecordingState.IDLE || binding.layoutRecordingBar.visibility != View.GONE) {
                    holdGestureController?.hideHoldOverlay(true)
                    recordingPanelController?.hidePanel()
                    lastObservedRecState = AudioRecorderHelper.RecordingState.IDLE
                }
                if (binding.layoutInputBar.visibility != View.VISIBLE && binding.layoutRecordingBar.visibility != View.VISIBLE) {
                    binding.layoutInputBar.visibility = View.VISIBLE
                }
            }

            // AI Smart Replies strip
            val smartKey = state.isGeneratingSmartReplies to state.smartReplies
            if (smartKey != lastSmartRepliesKey) {
                lastSmartRepliesKey = smartKey
                if (state.isGeneratingSmartReplies || state.smartReplies.isNotEmpty()) {
                    binding.layoutAiSmartReplies.visibility = View.VISIBLE
                    if (state.isGeneratingSmartReplies) {
                        binding.progressAiSmartReplies.visibility = View.VISIBLE
                        binding.textAiSmartRepliesStatus.visibility = View.VISIBLE
                        binding.scrollAiSmartReplies.visibility = View.GONE
                    } else {
                        binding.progressAiSmartReplies.visibility = View.GONE
                        binding.textAiSmartRepliesStatus.visibility = View.GONE
                        binding.scrollAiSmartReplies.visibility = View.VISIBLE
                        binding.chipGroupSmartReplies.removeAllViews()
                        for (reply in state.smartReplies) {
                            val chip = com.google.android.material.chip.Chip(requireContext()).apply {
                                text = reply
                                isClickable = true
                                setOnClickListener {
                                    binding.etMessageInput.setText(reply)
                                    binding.etMessageInput.setSelection(reply.length)
                                    chatViewModel.dismissSmartReplies()
                                }
                            }
                            binding.chipGroupSmartReplies.addView(chip)
                        }
                    }
                } else {
                    binding.layoutAiSmartReplies.visibility = View.GONE
                }
            }
        }

        // Polished draft result
        state.polishedDraftResult?.let { rewritten ->
            binding.etMessageInput.setText(rewritten)
            binding.etMessageInput.setSelection(rewritten.length)
            chatViewModel.clearPolishedDraft()
        }

        // Conversation summary dialog
        state.chatSummary?.let { summary ->
            chatViewModel.clearChatSummary()
            val summaryDlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.chat_ai_summary_title))
                .setMessage(summary)
                .setPositiveButton(getString(R.string.chat_ai_close), null)
                .setNeutralButton(getString(R.string.chat_ai_copy)) { _, _ ->
                    val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Summary", summary))
                    Toast.makeText(requireContext(), getString(R.string.chat_ai_copied), Toast.LENGTH_SHORT).show()
                }
                .show()
            com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), summaryDlg)
        }

        // Success message
        state.successMessage?.let { msg ->
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            chatViewModel.clearSuccessMessage()
        }

        // Error message
        state.errorMessage?.let { error ->
            Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show()
            chatViewModel.clearErrorMessage()
        }

        if (state.isConversationDeleted && !hasHandledConversationDeletion) {
            hasHandledConversationDeletion = true
            (activity as? MainActivity)?.navigateBackToChatList() ?: parentFragmentManager.popBackStack()
        }
    }

    private fun showInlineEmojiPanel() {
        val b = _binding ?: return
        val ctx = context ?: return
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(b.etMessageInput.windowToken, 0)

        if (composerEmojiPicker == null) {
            val picker = com.msi.openchat.feature.emoji.EmojiPickerSheet(
                context = ctx,
                scope = viewLifecycleOwner.lifecycleScope,
                repository = ServiceLocator.emojiRepository,
                mode = com.msi.openchat.feature.emoji.EmojiPickerSheet.Mode.COMPOSER,
                onEmojiSelected = { emoji ->
                    val input = _binding?.etMessageInput ?: return@EmojiPickerSheet
                    val editable = input.text ?: return@EmojiPickerSheet
                    val start = input.selectionStart.coerceAtLeast(0).coerceAtMost(editable.length)
                    val end = input.selectionEnd.coerceAtLeast(0).coerceAtMost(editable.length)
                    editable.replace(minOf(start, end), maxOf(start, end), emoji)
                },
                onBackspace = {
                    val input = _binding?.etMessageInput ?: return@EmojiPickerSheet
                    input.dispatchKeyEvent(
                        android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL)
                    )
                    input.dispatchKeyEvent(
                        android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL)
                    )
                },
                onSwitchToKeyboard = {
                    val safeBinding = _binding ?: return@EmojiPickerSheet
                    hideInlineEmojiPanel()
                    safeBinding.etMessageInput.requestFocus()
                    val kImm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    kImm?.showSoftInput(safeBinding.etMessageInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                },
                onCloseRequested = {
                    hideInlineEmojiPanel()
                }
            )
            composerEmojiPicker = picker
        }

        isEmojiPanelOpen = true
        wasNearBottomBeforeResize = isMessagesNearBottom(threshold = 4)
        interactionBackCallback.isEnabled = true
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        OpenChatMotionEngine.animateIconSwap(b.btnChatEmoji, R.drawable.ic_keyboard_24)
        b.btnChatEmoji.contentDescription = getString(R.string.chat_emoji_keyboard_cd)
        b.btnChatEmoji.imageTintList = android.content.res.ColorStateList.valueOf(resolved.global.primary)
        composerEmojiPicker?.attachInline(b.containerInlineEmojiPanel)
        OpenChatMotionEngine.slideUpIn(
            view = b.containerInlineEmojiPanel,
            durationMs = OpenChatMotionEngine.DURATION_PANEL,
            distanceDp = 260f
        )
        applyBottomInsetsForComposer()
        scrollToLatestMessage()
        b.containerInlineEmojiPanel.post {
            if (_binding != null && isEmojiPanelOpen && wasNearBottomBeforeResize) {
                scrollToLatestMessage()
            }
        }
    }

    private fun hideInlineEmojiPanel() {
        val b = _binding ?: return
        if (!isEmojiPanelOpen && b.containerInlineEmojiPanel.visibility == View.GONE) return
        isEmojiPanelOpen = false
        val state = chatViewModel.uiState.value
        interactionBackCallback.isEnabled = isSearchBarOpen || state.isSelectionMode || state.replyTarget != null || state.editingMessage != null
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        OpenChatMotionEngine.animateIconSwap(b.btnChatEmoji, R.drawable.ic_emoji_tab_smileys)
        b.btnChatEmoji.contentDescription = getString(R.string.chat_emoji_picker_cd)
        b.btnChatEmoji.imageTintList = android.content.res.ColorStateList.valueOf(resolved.chat.composerAttachIcon)
        composerEmojiPicker?.dismiss()
        OpenChatMotionEngine.slideDownOut(
            view = b.containerInlineEmojiPanel,
            durationMs = 190L,
            distanceDp = 240f
        ) {
            applyBottomInsetsForComposer()
        }
    }

    private fun startTypingAnimation() {
        if (typingAnimator != null) return
        val b = _binding ?: return
        if (AppMotion.isSystemReducedMotion(b.root.context)) return
        val d1 = b.dotTyping1
        val d2 = b.dotTyping2
        val d3 = b.dotTyping3
        val bouncePx = -2.5f * b.root.resources.displayMetrics.density

        fun dotAnimator(target: View, delayMs: Long): AnimatorSet {
            val move = ObjectAnimator.ofFloat(target, "translationY", 0f, bouncePx, 0f).apply {
                duration = 620L
                repeatCount = ValueAnimator.INFINITE
                startDelay = delayMs
                interpolator = AccelerateDecelerateInterpolator()
            }
            val fade = ObjectAnimator.ofFloat(target, "alpha", 0.45f, 1f, 0.45f).apply {
                duration = 620L
                repeatCount = ValueAnimator.INFINITE
                startDelay = delayMs
                interpolator = AccelerateDecelerateInterpolator()
            }
            return AnimatorSet().apply { playTogether(move, fade) }
        }

        typingAnimator = AnimatorSet().apply {
            playTogether(
                dotAnimator(d1, 0L),
                dotAnimator(d2, 140L),
                dotAnimator(d3, 280L)
            )
            start()
        }
    }

    private fun stopTypingAnimation() {
        typingAnimator?.cancel()
        typingAnimator = null
        listOf(_binding?.dotTyping1, _binding?.dotTyping2, _binding?.dotTyping3).forEach { dot ->
            dot?.translationY = 0f
            dot?.alpha = 1f
        }
    }

    private fun syncEmptyStateLottie() {
        val b = _binding ?: return
        AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieChatEmpty,
            fallbackView = b.layoutChatEmptyIconBg,
            rawRes = R.raw.lottie_empty_chats,
            visible = isChatEmptyVisible,
            accentColor = latestAccentColor,
            playWhenVisible = isResumed
        )
    }

    override fun onPause() {
        super.onPause()
        if (::chatMessageAdapter.isInitialized) {
            chatMessageAdapter.hideQuickActions()
        }
        activeOverflowPopup?.dismiss()
        activeOverflowPopup = null
        chatViewModel.setChatForeground(false)
        AppMotion.pauseLottie(_binding?.lottieChatEmpty)
        holdGestureController?.hideHoldOverlay(false)
        if (::conversationId.isInitialized) {
            chatViewModel.pauseVoicePreviewPlayback()
            if (chatViewModel.uiState.value.voiceRecorderState == VoiceRecordingManager.State.RECORDING) {
                chatViewModel.pauseVoiceRecording()
            }
        }
        try {
            if (_binding?.videoPreviewPlayer?.isPlaying == true) {
                _binding?.videoPreviewPlayer?.pause()
            }
        } catch (_: Exception) {}
    }

    override fun onDestroyView() {
        pendingScrollRunnable?.let { _binding?.recyclerMessages?.removeCallbacks(it) }
        pendingScrollRunnable = null
        if (::chatMessageAdapter.isInitialized) {
            chatMessageAdapter.hideQuickActions()
        }
        isEmojiPanelOpen = false
        composerEmojiPicker?.dismiss()
        composerEmojiPicker = null
        interactionController?.release()
        interactionController = null
        hasSyncedInitialTranslations = false
        activeOverflowPopup?.dismiss()
        activeOverflowPopup = null
        stopTypingAnimation()
        AppMotion.releaseLottie(_binding?.lottieChatEmpty)
        isSearchBarOpen = false
        searchMatchMessageIds = emptyList()
        currentSearchMatchIndex = -1
        jumpUnreadCount = 0
        lastAnimatedSentId = null
        holdGestureController?.resetImmediate()
        holdGestureController = null
        recordingPanelController?.resetImmediate()
        recordingPanelController = null
        if (::conversationId.isInitialized && chatViewModel.hasActiveVoiceRecordingSession()) {
            chatViewModel.cancelVoiceRecording()
        }
        lastObservedRecState = AudioRecorderHelper.RecordingState.IDLE
        holdRecordActive = false
        holdRecordLocked = false
        holdRecordCancelled = false
        lastTailMessageId = null
        lastSubmittedMessages = null
        lastRenderedHeaderKey = null
        lastPlaybackKey = null
        lastSmartRepliesKey = null
        try {
            _binding?.videoPreviewPlayer?.setMediaController(null)
            _binding?.videoPreviewPlayer?.stopPlayback()
        } catch (_: Exception) {}
        if (::conversationId.isInitialized) {
            context?.let { ctx ->
                com.msi.openchat.core.privacy.ChatPrivacyManager.onChatClosed(ctx, conversationId)
            }
        }
        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
            activity,
            com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.STANDARD
        )
        super.onDestroyView()
        _binding = null
    }

    private fun showDisappearingMessagesDialog(currentTimerSec: Long) {
        val ctx = context ?: return
        val options = com.msi.openchat.core.privacy.DisappearingMessagesManager.SUPPORTED_TIMERS
        val labels = options.map {
            com.msi.openchat.core.privacy.DisappearingMessagesManager.formatDurationLabel(ctx, it)
        }.toTypedArray()
        val checkedIndex = options.indexOf(
            com.msi.openchat.core.privacy.DisappearingMessagesManager.normalizeTimerSeconds(currentTimerSec)
        ).coerceAtLeast(0)

        com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.disappearing_dialog_title)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val selected = options.getOrElse(which) { 0L }
                if (selected != currentTimerSec) {
                    chatViewModel.setDisappearingTimer(selected)
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    companion object {
        private const val ARG_CONVERSATION_ID = "conversation_id"
        private const val ARG_CONTACT_NAME = "contact_name"
        private const val ARG_CONTACT_ID = "contact_id"
        private const val ARG_AUTO_SEND_HI = "auto_send_hi"
        private const val MENU_DELETE_CONVERSATION = 9
        private const val MENU_TOGGLE_LOCK_CHAT = 10
        private const val MENU_TOGGLE_HIDE_CHAT = 11
        private const val MENU_AI_SMART_REPLIES = 12
        private const val MENU_AI_POLISH_DRAFT = 13
        private const val MENU_AI_SUMMARIZE = 14
        private const val MENU_AI_ASSISTANT = 15
        private const val MENU_DISAPPEARING_MESSAGES = 16

        fun newInstance(
            conversationId: String,
            contactName: String,
            contactId: String,
            autoSendHi: Boolean = false
        ): ChatFragment {
            return ChatFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_CONVERSATION_ID, conversationId)
                    putString(ARG_CONTACT_NAME, contactName)
                    putString(ARG_CONTACT_ID, contactId)
                    putBoolean(ARG_AUTO_SEND_HI, autoSendHi)
                }
            }
        }
    }
}
