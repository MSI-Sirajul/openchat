package com.msi.openchat.feature.chat.interaction

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.OpenChatMotionEngine
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.emoji.EmojiPickerSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Reusable dialog/action controller for the OpenChat Advanced Message Interaction Engine:
 * - Smart Copy (Text / Link / Media separately)
 * - Custom Emoji Reaction Picker
 * - Reactions Info ("Who reacted")
 * - Forward Conversation/Friend Picker
 * - Delete Confirmation (Delete for Me / Delete for Everyone)
 * - Translation Language Picker + OpenChat AI execution
 * - Text-to-Speech (TTS) playback
 */
class MessageInteractionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val currentUserIdProvider: () -> String?,
    private val senderNameResolver: (String) -> String,
    private val onToggleReaction: (Message, String) -> Unit,
    private val onReply: (Message) -> Unit,
    private val onEdit: (Message) -> Unit,
    private val onTogglePin: (Message) -> Unit,
    private val onToggleStar: (Message) -> Unit,
    private val onDeleteForMe: (List<Message>) -> Unit,
    private val onDeleteForEveryone: (List<Message>) -> Unit,
    private val onForwardTo: (messages: List<Message>, targetConvId: String, targetRecipientId: String?, displayName: String) -> Unit,
    private val onEnterSelectionMode: (Message) -> Unit,
    private val onTranslated: (messageId: String, language: String, translatedText: String) -> Unit,
    private val onSpeakingStateChanged: (messageId: String?) -> Unit = {},
    private val onCallBack: (Message) -> Unit = {},
    private val onVideoCall: (Message) -> Unit = {},
    private val onShowCallDetails: (Message) -> Unit = {}
) {
    private val ttsController = MessageTtsController(context, onSpeakingStateChanged)
    private var activeOverlay: MessageActionOverlayPopup? = null
    private var activeEmojiPicker: EmojiPickerSheet? = null
    private var activeReactionsPopup: PopupWindow? = null

    fun showActionOverlay(
        anchorParent: View,
        bubbleView: View,
        message: Message,
        isOutgoing: Boolean,
        isStarred: Boolean,
        startExpanded: Boolean = false,
        displayMode: MessageActionOverlayPopup.DisplayMode = MessageActionOverlayPopup.DisplayMode.BOTH
    ) {
        activeOverlay?.dismiss()
        val overlay = MessageActionOverlayPopup(
            context = context,
            anchorParent = anchorParent,
            bubbleView = bubbleView,
            message = message,
            isOutgoing = isOutgoing,
            currentUserId = currentUserIdProvider(),
            isStarred = isStarred,
            isCurrentlySpeaking = ttsController.currentlySpeakingMessageId == message.id,
            displayMode = displayMode,
            onReactionSelected = { emoji -> onToggleReaction(message, emoji) },
            onMoreReactions = { showCustomEmojiPicker(message) },
            onActionSelected = { action -> handleAction(message, action) }
        )
        activeOverlay = overlay
        overlay.show(startExpanded = startExpanded)
    }

    fun dismissOverlay() {
        activeOverlay?.dismiss()
        activeOverlay = null
    }

    private fun handleAction(message: Message, action: MessageAction) {
        when (action) {
            MessageAction.REPLY -> onReply(message)
            MessageAction.FORWARD -> showForwardPicker(listOf(message))
            MessageAction.COPY -> copyPlainMessage(message)
            MessageAction.SMART_COPY -> showSmartCopyDialog(message)
            MessageAction.TRANSLATE -> showTranslateLanguagePicker(message)
            MessageAction.PIN, MessageAction.UNPIN -> onTogglePin(message)
            MessageAction.STAR, MessageAction.UNSTAR -> onToggleStar(message)
            MessageAction.EDIT -> onEdit(message)
            MessageAction.SELECT -> onEnterSelectionMode(message)
            MessageAction.SPEAK -> {
                val text = message.content?.takeIf { it.isNotBlank() } ?: return
                ttsController.speak(message.id, text)
            }
            MessageAction.REACTIONS_INFO -> showReactionsInfoDialog(message)
            MessageAction.DELETE -> showDeleteDialog(listOf(message))
            MessageAction.DELETE_FOR_ME -> showDeleteDialog(listOf(message), allowEveryone = false)
            MessageAction.DELETE_FOR_EVERYONE -> onDeleteForEveryone(listOf(message))
            MessageAction.MORE -> Unit
            MessageAction.CALL_BACK -> onCallBack(message)
            MessageAction.VIDEO_CALL -> onVideoCall(message)
            MessageAction.CALL_DETAILS -> {
                val call = message.callSession
                if (call != null) {
                    val details = com.msi.openchat.feature.calls.CallEventFormatter.buildDetailsText(
                        context = context,
                        call = call,
                        currentUserId = currentUserIdProvider(),
                        timestampIso = message.createdAt
                    )
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.chat_call_details_title)
                        .setMessage(details)
                        .setPositiveButton(R.string.msg_action_call_back) { _, _ -> onCallBack(message) }
                        .setNeutralButton(R.string.msg_action_video_call) { _, _ -> onVideoCall(message) }
                        .setNegativeButton(android.R.string.ok, null)
                        .show()
                }
                onShowCallDetails(message)
            }
        }
    }

    // ---- Copy & Smart Copy ----

    fun copyToClipboard(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, R.string.msg_action_copied, Toast.LENGTH_SHORT).show()
    }

    fun copyPlainMessage(message: Message) {
        if (message.type == com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT) {
            val call = message.callSession
            if (call != null) {
                val summary = com.msi.openchat.feature.calls.CallEventFormatter.buildCopySummary(
                    context = context,
                    call = call,
                    currentUserId = currentUserIdProvider(),
                    timestampIso = message.createdAt
                )
                copyToClipboard("OpenChat Call", summary)
                return
            }
        }
        val text = message.content?.takeIf { it.isNotBlank() }
            ?: message.mediaUrl?.takeIf { it.isNotBlank() }
            ?: return
        copyToClipboard("OpenChat", text)
    }

    fun copyMultipleMessages(messages: List<Message>) {
        val combined = messages
            .filter { !it.isDeletedForEveryone }
            .mapNotNull { it.content?.trim()?.takeIf { c -> c.isNotEmpty() } }
            .joinToString("\n")
        if (combined.isNotEmpty()) {
            copyToClipboard("OpenChat", combined)
        }
    }

    private fun showSmartCopyDialog(message: Message) {
        val options = mutableListOf<Pair<String, String>>()
        val body = message.content?.trim().orEmpty()
        if (body.isNotEmpty()) {
            options.add(context.getString(R.string.msg_action_copy_text) to body)
        }
        val urls = MessageLinkPreviewEngine.extractUrls(body)
        if (urls.isNotEmpty()) {
            options.add(context.getString(R.string.msg_action_copy_link) to urls.first())
        }
        val media = message.mediaUrl?.trim().orEmpty()
        if (media.isNotEmpty() && message.type != "text") {
            options.add(context.getString(R.string.msg_action_copy_media) to media)
        }
        if (options.isEmpty()) return
        if (options.size == 1) {
            copyToClipboard("OpenChat", options.first().second)
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.msg_action_copy)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                copyToClipboard("OpenChat", options[which].second)
            }
            .show()
    }

    // ---- Custom Emoji Reaction Picker (Native XML RecyclerView, Unicode Emoji 18.0) ----

    fun showCustomEmojiPicker(message: Message) {
        activeEmojiPicker?.dismiss()
        val currentUid = currentUserIdProvider()
        val activeEmoji = ReactionManager.activeEmojiForUser(message, currentUid)
        val repository = ServiceLocator.emojiRepository
        val picker = EmojiPickerSheet(
            context = context,
            scope = scope,
            repository = repository,
            mode = EmojiPickerSheet.Mode.REACTION,
            selectedReactionEmoji = activeEmoji,
            onEmojiSelected = { emoji ->
                onToggleReaction(message, emoji)
            }
        )
        activeEmojiPicker = picker
        picker.show()
    }

    // ---- Reactions Info ("Who Reacted") ----

    fun showReactionsInfoDialog(message: Message) {
        val currentUid = currentUserIdProvider()
        val normalized = ReactionManager.normalizeSingleReactionPerUser(message.reactions)
        val items = mutableListOf<String>()
        normalized.forEach { (emoji, users) ->
            users.filter { it.value }.keys.forEach { uid ->
                val displayName = if (uid == currentUid) {
                    context.getString(R.string.msg_action_you)
                } else {
                    senderNameResolver(uid)
                }
                items.add("$emoji   $displayName")
            }
        }
        if (items.isEmpty()) return
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.msg_action_reactions_title)
            .setItems(items.toTypedArray(), null)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * Compact anchored popup shown right below (or above if near screen bottom) the unified
     * reaction pill when tapping an emoji that only other user(s) reacted with.
     */
    fun showReactionsPopupBelow(
        anchorView: View,
        message: Message,
        emojiFilter: String? = null
    ) {
        activeReactionsPopup?.dismiss()
        val currentUid = currentUserIdProvider()
        val normalized = ReactionManager.normalizeSingleReactionPerUser(message.reactions)
        val entries = mutableListOf<Pair<String, String>>()
        normalized.forEach { (emoji, users) ->
            if (emojiFilter != null && emoji != emojiFilter) return@forEach
            users.filter { it.value }.keys.forEach { uid ->
                val displayName = if (uid == currentUid) {
                    context.getString(R.string.msg_action_you)
                } else {
                    senderNameResolver(uid)
                }
                entries.add(emoji to displayName)
            }
        }
        if (entries.isEmpty()) return

        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val resolvedTheme = runCatching { ServiceLocator.themeRuntime.resolvedTheme.value }.getOrNull()
        val surfaceColor = resolvedTheme?.global?.surface ?: ContextCompat.getColor(context, R.color.color_surface)
        val textColor = resolvedTheme?.global?.primaryText ?: ContextCompat.getColor(context, R.color.color_primary_text)
        val dividerColor = resolvedTheme?.global?.divider ?: ContextCompat.getColor(context, R.color.color_divider)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            elevation = dp(10).toFloat()
            if (resolvedTheme != null) {
                GlassEffectStyler.stylePopupMenuContainer(this, resolvedTheme, hostWindow = null, cornerRadiusDp = 16f)
            } else {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(16).toFloat()
                    setColor(surfaceColor)
                    setStroke(dp(1).coerceAtLeast(1), dividerColor)
                }
            }
        }

        entries.take(8).forEachIndexed { idx, (emoji, name) ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(32)
                setPadding(dp(2), dp(3), dp(4), dp(3))
            }
            val emojiTv = TextView(context).apply {
                text = emoji
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(0, 0, dp(8), 0)
            }
            val nameTv = TextView(context).apply {
                text = name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(textColor)
                maxLines = 1
            }
            row.addView(emojiTv)
            row.addView(nameTv)
            container.addView(row)
            if (idx < entries.take(8).lastIndex) {
                val sep = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1
                    ).apply { setMargins(0, dp(2), 0, dp(2)) }
                    setBackgroundColor(dividerColor)
                    alpha = 0.45f
                }
                container.addView(sep)
            }
        }

        container.measure(
            View.MeasureSpec.makeMeasureSpec(dp(240), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dp(260), View.MeasureSpec.AT_MOST)
        )
        val popupW = container.measuredWidth.coerceAtLeast(dp(110))
        val popupH = container.measuredHeight.coerceAtLeast(dp(44))

        val loc = IntArray(2)
        anchorView.getLocationOnScreen(loc)
        val screenH = context.resources.displayMetrics.heightPixels
        val gap = dp(6)
        val yOffset = if (loc[1] + anchorView.height + gap + popupH > screenH - dp(80)) {
            -(anchorView.height + popupH + gap)
        } else {
            gap
        }

        val popup = PopupWindow(container, popupW, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(10).toFloat()
            animationStyle = 0
            setOnDismissListener { activeReactionsPopup = null }
        }
        activeReactionsPopup = popup
        popup.showAsDropDown(anchorView, 0, yOffset, Gravity.START)
        OpenChatMotionEngine.fadeZoomIn(container, durationMs = OpenChatMotionEngine.DURATION_FAST, startScale = 0.88f)
    }

    // ---- Delete Confirmation ----

    fun showDeleteDialog(messages: List<Message>, allowEveryone: Boolean? = null) {
        if (messages.isEmpty()) return
        val uid = currentUserIdProvider()
        val canDeleteAll = allowEveryone ?: messages.all {
            MessageInteractionPolicy.canDeleteForEveryone(it, uid)
        }
        val title = if (messages.size == 1) {
            context.getString(R.string.msg_action_delete_title)
        } else {
            context.getString(R.string.msg_action_delete_multi_title, messages.size)
        }

        if (canDeleteAll) {
            MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setMessage(R.string.msg_action_delete_desc)
                .setPositiveButton(R.string.msg_action_delete_for_everyone) { _, _ ->
                    onDeleteForEveryone(messages)
                }
                .setNeutralButton(R.string.msg_action_delete_for_me) { _, _ ->
                    onDeleteForMe(messages)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setMessage(R.string.msg_action_delete_me_desc)
                .setPositiveButton(R.string.msg_action_delete_for_me) { _, _ ->
                    onDeleteForMe(messages)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    // ---- Translation ----

    private fun showTranslateLanguagePicker(message: Message) {
        val text = message.content?.trim().orEmpty()
        if (text.isEmpty()) return
        val languages = MessageTranslationHelper.supportedLanguages
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.msg_action_translate_title)
            .setItems(languages.map { it.label }.toTypedArray()) { _, which ->
                val lang = languages[which]
                Toast.makeText(context, R.string.msg_action_translating, Toast.LENGTH_SHORT).show()
                scope.launch {
                    when (val result = MessageTranslationHelper.translate(text, lang.name)) {
                        is MessageTranslationHelper.Result.Success -> {
                            onTranslated(message.id, result.targetLanguage, result.translatedText)
                        }
                        is MessageTranslationHelper.Result.Unavailable -> {
                            MaterialAlertDialogBuilder(context)
                                .setTitle(R.string.msg_action_translate)
                                .setMessage(result.reason)
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                        }
                    }
                }
            }
            .show()
    }

    // ---- Forward Picker ----

    data class ForwardTarget(
        val conversationId: String,
        val recipientId: String?,
        val title: String,
        val subtitle: String
    )

    fun showForwardPicker(messages: List<Message>) {
        val forwardable = messages.filter { MessageInteractionPolicy.canForward(it) }
        if (forwardable.isEmpty()) return

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_forward_picker, null)
        val searchInput = view.findViewById<EditText>(R.id.editForwardSearch)
        val recycler = view.findViewById<RecyclerView>(R.id.recyclerForwardTargets)
        val emptyView = view.findViewById<TextView>(R.id.textForwardEmpty)

        val allTargets = mutableListOf<ForwardTarget>()
        val filteredTargets = mutableListOf<ForwardTarget>()

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val density = parent.resources.displayMetrics.density
                val row = LinearLayout(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    orientation = LinearLayout.VERTICAL
                    minimumHeight = (54 * density).toInt()
                    setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
                    val outValue = TypedValue()
                    parent.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                    setBackgroundResource(outValue.resourceId)
                }
                val title = TextView(parent.context).apply {
                    id = android.R.id.text1
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(ContextCompat.getColor(parent.context, R.color.color_primary_text))
                }
                val sub = TextView(parent.context).apply {
                    id = android.R.id.text2
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(ContextCompat.getColor(parent.context, R.color.color_secondary_text))
                }
                row.addView(title)
                row.addView(sub)
                return object : RecyclerView.ViewHolder(row) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val target = filteredTargets[position]
                holder.itemView.findViewById<TextView>(android.R.id.text1).text = target.title
                val subView = holder.itemView.findViewById<TextView>(android.R.id.text2)
                subView.text = target.subtitle
                subView.visibility = if (target.subtitle.isBlank()) View.GONE else View.VISIBLE
                holder.itemView.setOnClickListener {
                    dialog.dismiss()
                    onForwardTo(forwardable, target.conversationId, target.recipientId, target.title)
                }
            }

            override fun getItemCount(): Int = filteredTargets.size
        }

        recycler.layoutManager = LinearLayoutManager(context)
        recycler.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase()
            filteredTargets.clear()
            filteredTargets.addAll(
                if (q.isEmpty()) allTargets
                else allTargets.filter {
                    it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
                }
            )
            emptyView.visibility = if (filteredTargets.isEmpty()) View.VISIBLE else View.GONE
            adapter.notifyDataSetChanged()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        dialog.show()

        scope.launch {
            val uid = currentUserIdProvider().orEmpty()
            val addedConvIds = mutableSetOf<String>()
            try {
                val convsRes = ServiceLocator.chatRepository.getConversations()
                if (convsRes is com.msi.openchat.core.common.Resource.Success) {
                    convsRes.data.forEach { conv ->
                        val other = conv.otherUser
                        val otherId = other?.id ?: if (conv.participant1Id == uid) conv.participant2Id else conv.participant1Id
                        val title = other?.getResolvedName() ?: "Chat"
                        if (addedConvIds.add(conv.id)) {
                            allTargets.add(
                                ForwardTarget(
                                    conversationId = conv.id,
                                    recipientId = otherId,
                                    title = title,
                                    subtitle = other?.username?.let { "@$it" }.orEmpty()
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {}

            try {
                val friendsRes = ServiceLocator.friendRepository.getFriends()
                if (friendsRes is com.msi.openchat.core.common.Resource.Success) {
                    friendsRes.data.forEach { friendship ->
                        val profile = friendship.friendProfile ?: return@forEach
                        val otherId = profile.id
                        if (otherId.isBlank() || otherId == uid) return@forEach
                        val convId = buildDirectConversationId(uid, otherId)
                        if (addedConvIds.add(convId)) {
                            allTargets.add(
                                ForwardTarget(
                                    conversationId = convId,
                                    recipientId = otherId,
                                    title = profile.getResolvedName(),
                                    subtitle = profile.username?.let { "@$it" }.orEmpty()
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {}

            applyFilter(searchInput.text?.toString().orEmpty())
        }
    }

    fun openSafeUrl(rawUrl: String) {
        if (!MessageLinkPreviewEngine.isSafePublicHttpUrl(rawUrl)) return
        com.msi.openchat.core.web.WebEngineManager.getInstance(context).openUrl(context, rawUrl, null)
    }

    fun release() {
        dismissOverlay()
        activeReactionsPopup?.dismiss()
        activeReactionsPopup = null
        activeEmojiPicker?.dismiss()
        activeEmojiPicker = null
        ttsController.release()
    }

    companion object {
        fun buildDirectConversationId(uid1: String, uid2: String): String {
            return if (uid1 <= uid2) "direct_${uid1}_${uid2}" else "direct_${uid2}_${uid1}"
        }
    }
}
