package com.msi.openchat.feature.ai

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.BottomSheetOpenchatAiShareBinding
import com.example.databinding.ItemOpenchatAiShareFriendBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ThemeRuntime
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class OpenChatAiShareHelper(
    private val contextProvider: () -> Context?,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val onRequestSaveTxt: (suggestedFileName: String, content: String) -> Unit
) {

    private var activeSheet: BottomSheetDialog? = null

    fun showShareSheet(responseText: String) {
        val ctx = contextProvider() ?: return
        if (responseText.isBlank()) return
        dismiss()

        val binding = BottomSheetOpenchatAiShareBinding.inflate(LayoutInflater.from(ctx))
        val dialog = BottomSheetDialog(ctx)
        dialog.setContentView(binding.root)

        val resolved = ThemeRuntime.current(ctx)
        val g = resolved.global
        val density = ctx.resources.displayMetrics.density
        val topRadiusPx = 24f * density

        binding.layoutAiShareSheetRoot.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(topRadiusPx, topRadiusPx, topRadiusPx, topRadiusPx, 0f, 0f, 0f, 0f)
            setColor(g.surface)
        }
        binding.viewAiShareHandle.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(ColorUtils.setAlphaComponent(g.divider, 200))
        }
        binding.textAiShareTitle.setTextColor(g.primaryText)
        binding.textAiSharePreview.text = responseText.replace('\n', ' ').trim()
        binding.textAiSharePreview.setTextColor(g.secondaryText)
        binding.textAiSharePreview.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(ColorUtils.setAlphaComponent(g.surfaceVariant, 165))
            setStroke((1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.divider, 120))
        }
        binding.textAiShareFriendsLabel.setTextColor(g.secondaryText)
        binding.textAiShareNoFriends.setTextColor(g.secondaryText)
        binding.dividerAiShareActions.dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        binding.dividerAiShareBetween.dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        binding.iconAiShareSaveTxt.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textAiShareSaveTxtTitle.setTextColor(g.primaryText)
        binding.textAiShareSaveTxtDesc.setTextColor(g.secondaryText)
        binding.iconAiShareMore.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textAiShareMoreTitle.setTextColor(g.primaryText)
        binding.textAiShareMoreDesc.setTextColor(g.secondaryText)

        val friendAdapter = ShareFriendAdapter(primaryTextColor = g.primaryText) { friend ->
            shareResponseToFriend(friend, responseText, dialog)
        }
        binding.recyclerAiShareFriends.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = friendAdapter
        }

        binding.progressAiShareFriends.visibility = View.VISIBLE
        binding.textAiShareNoFriends.visibility = View.GONE
        lifecycleScope.launch {
            val friends = loadShareableFriends()
            if (!dialog.isShowing) return@launch
            binding.progressAiShareFriends.visibility = View.GONE
            if (friends.isEmpty()) {
                binding.recyclerAiShareFriends.visibility = View.GONE
                binding.textAiShareNoFriends.visibility = View.VISIBLE
            } else {
                binding.recyclerAiShareFriends.visibility = View.VISIBLE
                binding.textAiShareNoFriends.visibility = View.GONE
                friendAdapter.submitFriends(friends)
            }
        }

        val suggestedFileName = buildSuggestedTxtFileName()
        binding.btnAiShareSaveTxt.setOnClickListener {
            dialog.dismiss()
            onRequestSaveTxt(suggestedFileName, responseText)
        }
        binding.btnAiShareMoreExternal.setOnClickListener {
            dialog.dismiss()
            shareExternallyAsTxt(responseText, suggestedFileName)
        }

        dialog.setOnDismissListener {
            if (activeSheet === dialog) {
                activeSheet = null
            }
        }
        activeSheet = dialog
        dialog.show()
    }

    fun showSessionsShareSheet(
        exports: List<AiSessionExportFile>,
        onRequestSaveMulti: (List<AiSessionExportFile>) -> Unit
    ) {
        if (exports.isEmpty()) return
        if (exports.size == 1) {
            showShareSheet(exports.first().content)
            return
        }
        val ctx = contextProvider() ?: return
        dismiss()

        val combinedText = exports.joinToString("\n\n====================\n\n") { it.content }
        val previewSummary = exports.joinToString(" • ") { it.title }

        val binding = BottomSheetOpenchatAiShareBinding.inflate(LayoutInflater.from(ctx))
        val dialog = BottomSheetDialog(ctx)
        dialog.setContentView(binding.root)

        val resolved = ThemeRuntime.current(ctx)
        val g = resolved.global
        val density = ctx.resources.displayMetrics.density
        val topRadiusPx = 24f * density

        binding.layoutAiShareSheetRoot.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(topRadiusPx, topRadiusPx, topRadiusPx, topRadiusPx, 0f, 0f, 0f, 0f)
            setColor(g.surface)
        }
        binding.viewAiShareHandle.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(ColorUtils.setAlphaComponent(g.divider, 200))
        }
        binding.textAiShareTitle.text = ctx.getString(R.string.openchat_ai_history_selection_count, exports.size)
        binding.textAiShareTitle.setTextColor(g.primaryText)
        binding.textAiSharePreview.text = previewSummary
        binding.textAiSharePreview.setTextColor(g.secondaryText)
        binding.textAiSharePreview.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(ColorUtils.setAlphaComponent(g.surfaceVariant, 165))
            setStroke((1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.divider, 120))
        }
        binding.textAiShareFriendsLabel.setTextColor(g.secondaryText)
        binding.textAiShareNoFriends.setTextColor(g.secondaryText)
        binding.dividerAiShareActions.dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        binding.dividerAiShareBetween.dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        binding.iconAiShareSaveTxt.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textAiShareSaveTxtTitle.setTextColor(g.primaryText)
        binding.textAiShareSaveTxtDesc.setTextColor(g.secondaryText)
        binding.iconAiShareMore.imageTintList = ColorStateList.valueOf(g.primary)
        binding.textAiShareMoreTitle.setTextColor(g.primaryText)
        binding.textAiShareMoreDesc.setTextColor(g.secondaryText)

        val friendAdapter = ShareFriendAdapter(primaryTextColor = g.primaryText) { friend ->
            shareResponseToFriend(friend, combinedText, dialog)
        }
        binding.recyclerAiShareFriends.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = friendAdapter
        }

        binding.progressAiShareFriends.visibility = View.VISIBLE
        binding.textAiShareNoFriends.visibility = View.GONE
        lifecycleScope.launch {
            val friends = loadShareableFriends()
            if (!dialog.isShowing) return@launch
            binding.progressAiShareFriends.visibility = View.GONE
            if (friends.isEmpty()) {
                binding.recyclerAiShareFriends.visibility = View.GONE
                binding.textAiShareNoFriends.visibility = View.VISIBLE
            } else {
                binding.recyclerAiShareFriends.visibility = View.VISIBLE
                binding.textAiShareNoFriends.visibility = View.GONE
                friendAdapter.submitFriends(friends)
            }
        }

        binding.btnAiShareSaveTxt.setOnClickListener {
            dialog.dismiss()
            onRequestSaveMulti(exports)
        }
        binding.btnAiShareMoreExternal.setOnClickListener {
            dialog.dismiss()
            shareSessionFilesExternally(exports)
        }

        dialog.setOnDismissListener {
            if (activeSheet === dialog) {
                activeSheet = null
            }
        }
        activeSheet = dialog
        dialog.show()
    }

    fun dismiss() {
        activeSheet?.dismiss()
        activeSheet = null
    }

    private suspend fun loadShareableFriends(): List<Profile> = withContext(Dispatchers.IO) {
        val unique = LinkedHashMap<String, Profile>()
        try {
            val friendsRes = ServiceLocator.friendsRepository.getFriends()
            if (friendsRes is Resource.Success) {
                friendsRes.data.mapNotNull { it.friendProfile }.forEach { profile ->
                    if (!profile.isDeleted && profile.id.isNotBlank()) {
                        unique[profile.id] = profile
                    }
                }
            }
        } catch (_: Throwable) {}

        if (unique.isEmpty()) {
            try {
                val convsRes = ServiceLocator.chatRepository.getConversations()
                if (convsRes is Resource.Success) {
                    convsRes.data.mapNotNull { it.otherUser }.forEach { profile ->
                        if (!profile.isDeleted && profile.id.isNotBlank()) {
                            unique.putIfAbsent(profile.id, profile)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        unique.values.toList()
    }

    private fun shareResponseToFriend(friend: Profile, text: String, dialog: BottomSheetDialog) {
        val ctx = contextProvider() ?: return
        val friendName = friend.getResolvedName()
        dialog.dismiss()
        lifecycleScope.launch {
            val sent = withContext(Dispatchers.IO) {
                try {
                    val convRes = ServiceLocator.chatRepository.getOrCreateConversation(friend.id)
                    if (convRes is Resource.Success) {
                        val sendRes = ServiceLocator.chatRepository.sendTextMessage(
                            conversationId = convRes.data.id,
                            content = text,
                            recipientId = friend.id
                        )
                        sendRes is Resource.Success
                    } else {
                        false
                    }
                } catch (_: Throwable) {
                    false
                }
            }
            val currentCtx = contextProvider() ?: ctx
            val msgRes = if (sent) {
                R.string.openchat_ai_share_sent_to
            } else {
                R.string.openchat_ai_share_send_failed
            }
            Toast.makeText(currentCtx, currentCtx.getString(msgRes, friendName), Toast.LENGTH_SHORT).show()
        }
    }

    fun shareExternallyAsTxt(responseText: String, fileName: String = buildSuggestedTxtFileName()) {
        val ctx = contextProvider() ?: return
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    val shareDir = File(ctx.cacheDir, "openchat_ai_share").apply { mkdirs() }
                    val outFile = File(shareDir, fileName)
                    outFile.writeText(responseText, Charsets.UTF_8)
                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
                } catch (_: Throwable) {
                    null
                }
            }
            val activeCtx = contextProvider() ?: return@launch
            if (uri == null) {
                Toast.makeText(activeCtx, activeCtx.getString(R.string.openchat_ai_share_save_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, activeCtx.getString(R.string.openchat_ai_title))
                clipData = ClipData.newRawUri(fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                sendIntent,
                activeCtx.getString(R.string.openchat_ai_share_chooser_title)
            )
            activeCtx.startActivity(chooser)
        }
    }

    fun shareSessionFilesExternally(exports: List<AiSessionExportFile>) {
        if (exports.isEmpty()) return
        if (exports.size == 1) {
            val single = exports.first()
            shareExternallyAsTxt(single.content, single.fileName)
            return
        }
        val ctx = contextProvider() ?: return
        lifecycleScope.launch {
            val uris = withContext(Dispatchers.IO) {
                try {
                    val shareDir = File(ctx.cacheDir, "openchat_ai_share").apply { mkdirs() }
                    val list = ArrayList<android.net.Uri>(exports.size)
                    exports.forEach { fileItem ->
                        val outFile = File(shareDir, fileItem.fileName)
                        outFile.writeText(fileItem.content, Charsets.UTF_8)
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
                        list.add(uri)
                    }
                    list
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            val activeCtx = contextProvider() ?: return@launch
            if (uris.isEmpty()) {
                Toast.makeText(activeCtx, activeCtx.getString(R.string.openchat_ai_history_export_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            val clip = ClipData.newRawUri(exports.first().fileName, uris.first()).apply {
                for (i in 1 until uris.size) {
                    addItem(ClipData.Item(uris[i]))
                }
            }
            val sendMultipleIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "text/plain"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                putExtra(Intent.EXTRA_SUBJECT, activeCtx.getString(R.string.openchat_ai_title))
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                sendMultipleIntent,
                activeCtx.getString(R.string.openchat_ai_history_share_chooser_multi, exports.size)
            )
            activeCtx.startActivity(chooser)
        }
    }

    private fun buildSuggestedTxtFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "OpenChat_AI_$stamp.txt"
    }

    private class ShareFriendAdapter(
        private val primaryTextColor: Int,
        private val onFriendClick: (Profile) -> Unit
    ) : RecyclerView.Adapter<ShareFriendAdapter.FriendVH>() {

        private val items = ArrayList<Profile>()

        fun submitFriends(list: List<Profile>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FriendVH {
            val b = ItemOpenchatAiShareFriendBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FriendVH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: FriendVH, position: Int) {
            holder.bind(items[position])
        }

        inner class FriendVH(
            private val b: ItemOpenchatAiShareFriendBinding
        ) : RecyclerView.ViewHolder(b.root) {
            fun bind(profile: Profile) {
                val name = profile.getResolvedName()
                b.textAiShareFriendName.text = name
                b.textAiShareFriendName.setTextColor(primaryTextColor)
                AvatarHelper.loadAvatar(
                    imageView = b.imgAiShareFriendAvatar,
                    avatarUrl = AvatarHelper.resolveAvatarUrl(profile),
                    displayName = name
                )
                b.itemAiShareFriendRoot.setOnClickListener {
                    onFriendClick(profile)
                }
            }
        }
    }
}
