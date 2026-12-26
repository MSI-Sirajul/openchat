package com.msi.openchat.data.repository

import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.example.R
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.model.Profile
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * UserRepository
 * Manages user profile retrieval, caching, updates, directory search, and presence
 * using Firebase Realtime Database.
 */
class UserRepository(
    private val sessionManager: SessionManager
) {
    private val tag = "OpenChat_UserRepo"
    private val profileCache = ConcurrentHashMap<String, Profile>()

    fun clearCache() {
        profileCache.clear()
        Log.i(tag, "Cleared in-memory profile cache")
    }

    fun cacheProfile(profile: Profile) {
        profileCache[profile.id] = profile
    }

    fun preloadCachedProfiles(profiles: Map<String, Profile>) {
        profiles.forEach { (id, profile) ->
            if (id.isNotBlank()) {
                profileCache.putIfAbsent(id, profile)
            }
        }
    }

    fun getCachedProfile(userId: String): Profile? {
        return profileCache[userId]
    }

    private val usersRef get() = FirebaseManager.usersRef
    private val usernamesRef get() = FirebaseManager.usernamesRef
    private val phoneNumbersRef get() = FirebaseManager.phoneNumbersRef
    private val loginLookupRef get() = FirebaseManager.getLoginLookupRef()
    private val syncedLookupUids = ConcurrentHashMap.newKeySet<String>()

    suspend fun getCurrentUserProfile(): Resource<Profile> = withContext(Dispatchers.IO) {
        val uid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.common_user_not_logged_in))
        }
        getUserProfile(uid)
    }

    private sealed interface RemoteProfileFetchResult {
        data class Found(val profile: Profile) : RemoteProfileFetchResult
        data object Missing : RemoteProfileFetchResult
        data object Error : RemoteProfileFetchResult
    }

    fun deletedUserPlaceholder(userId: String): Profile {
        val deletedName = ServiceLocator.getString(R.string.home_openchat_user)
        return Profile(
            id = userId,
            username = null,
            displayName = deletedName,
            name = deletedName,
            email = null,
            phoneNumber = null,
            avatarUrl = null,
            avatar = null,
            bio = null,
            statusMessage = ServiceLocator.getString(R.string.common_unavailable),
            onlineStatus = "offline",
            lastSeen = null,
            showLastSeen = false,
            showReadReceipts = false,
            isDeleted = true
        )
    }

    private fun isSnapshotDeleted(snapshot: DataSnapshot): Boolean {
        if (!snapshot.exists() || !snapshot.hasChildren()) return true
        return snapshot.child("is_deleted").getValue(Boolean::class.java) == true
    }

    private fun getStoredProfileFallback(userId: String): Profile? {
        profileCache[userId]?.let { return it }
        val ctx = ServiceLocator.contextOrNull() ?: return null
        val ownerUid = sessionManager.getUserId()?.takeIf { it.isNotBlank() }
            ?: FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: return null
        return try {
            val snap = com.msi.openchat.data.local.OpenChatDatabase.getInstance(ctx, ownerUid)
                .userEnvironmentStore()
                .getCachedSnapshot()
            when {
                userId == ownerUid -> snap?.currentUserProfile?.takeIf { it.id == userId }
                else -> snap?.peerProfiles?.get(userId)
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getUserProfile(userId: String, forceRefresh: Boolean = false): Resource<Profile> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            profileCache[userId]?.let { return@withContext Resource.Success(it) }
        }

        try {
            val currentUid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
            when (val result = fetchProfileResultFromFirebase(userId)) {
                is RemoteProfileFetchResult.Found -> {
                    profileCache[userId] = result.profile
                    if (userId == currentUid && syncedLookupUids.add(userId)) {
                        syncLoginLookupForProfile(result.profile)
                    }
                    Resource.Success(result.profile)
                }
                RemoteProfileFetchResult.Missing -> {
                    if (userId == currentUid) {
                        val bootstrapped = ensureCurrentUserProfile(userId)
                        profileCache[userId] = bootstrapped
                        Resource.Success(bootstrapped)
                    } else {
                        val deleted = deletedUserPlaceholder(userId)
                        profileCache[userId] = deleted
                        Resource.Success(deleted)
                    }
                }
                RemoteProfileFetchResult.Error -> {
                    getStoredProfileFallback(userId)?.let { fallback ->
                        profileCache[userId] = fallback
                        return@withContext Resource.Success(fallback)
                    }
                    Resource.Error(ServiceLocator.getString(R.string.profile_fetch_failed))
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Error fetching user profile $userId: ${e.message}")
            getStoredProfileFallback(userId)?.let { return@withContext Resource.Success(it) }
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.profile_fetch_failed), e)
        }
    }

    private suspend fun fetchProfileResultFromFirebase(userId: String): RemoteProfileFetchResult =
        suspendCancellableCoroutine { continuation ->
            val ref = usersRef.child(userId)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!continuation.isActive) return
                    if (isSnapshotDeleted(snapshot)) {
                        continuation.resume(RemoteProfileFetchResult.Missing)
                    } else {
                        continuation.resume(RemoteProfileFetchResult.Found(parseProfileSnapshot(snapshot, userId)))
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(tag, "Profile fetch cancelled for $userId: ${error.code} ${error.message}")
                    if (continuation.isActive) {
                        continuation.resume(RemoteProfileFetchResult.Error)
                    }
                }
            }
            continuation.invokeOnCancellation {
                runCatching { ref.removeEventListener(listener) }
            }
            ref.addListenerForSingleValueEvent(listener)
        }

    private suspend fun ensureCurrentUserProfile(userId: String): Profile = withContext(Dispatchers.IO) {
        val email = sessionManager.getUserEmail() ?: FirebaseManager.auth.currentUser?.email
        val fbUser = FirebaseManager.auth.currentUser
        val fbName = fbUser?.displayName
        val username = sessionManager.secureStorage.getCachedUsername()
            ?: email?.substringBefore("@")
            ?: "user_${userId.take(6)}"
        val displayName = fbName?.takeIf { it.isNotBlank() }
            ?: sessionManager.secureStorage.getCachedDisplayName()
            ?: username

        val newProfile = Profile(
            id = userId,
            username = username,
            displayName = displayName,
            name = displayName,
            email = email,
            phoneNumber = fbUser?.phoneNumber,
            statusMessage = "Available",
            onlineStatus = "online",
            showLastSeen = true,
            showReadReceipts = true
        )

        saveProfileToFirebase(newProfile)
        newProfile
    }

    suspend fun fetchExistingProfileOrNull(userId: String): Profile? = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext null
        when (val res = fetchProfileResultFromFirebase(userId)) {
            is RemoteProfileFetchResult.Found -> {
                profileCache[userId] = res.profile
                res.profile
            }
            else -> null
        }
    }

    private fun isValidRtdbKey(key: String): Boolean {
        return key.isNotBlank() && key.none { ch ->
            ch == '.' || ch == '#' || ch == '$' || ch == '[' || ch == ']' || ch == '/'
        }
    }

    private fun normalizeUsernameForLookup(username: String?): String? {
        val raw = username?.trim()?.removePrefix("@")?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val escaped = raw
            .replace(".", "_dot_")
            .replace("#", "_h_")
            .replace("$", "_d_")
            .replace("[", "_lb_")
            .replace("]", "_rb_")
            .replace("/", "_sl_")
        return escaped.takeIf { isValidRtdbKey(it) }
    }

    private fun normalizePhoneKey(phone: String?): String? {
        val raw = phone?.trim()?.replace(Regex("[^0-9+]"), "")?.replace("+", "p_") ?: return null
        return raw.takeIf { isValidRtdbKey(it) }
    }

    private fun collectPhoneLookupKeys(phone: String?): Set<String> {
        val trimmed = phone?.trim().orEmpty()
        if (trimmed.isBlank()) return emptySet()
        val keys = LinkedHashSet<String>()
        normalizePhoneKey(trimmed)?.let { keys.add("phone_$it") }
        val digits = trimmed.replace(Regex("[^0-9]"), "")
        if (digits.length >= 6 && isValidRtdbKey(digits)) {
            keys.add("phone_$digits")
            keys.add("phone_p_$digits")
            if (digits.length >= 10) {
                keys.add("phone_tail_${digits.takeLast(10)}")
            }
        }
        return keys
    }

    private fun syncLoginLookupForProfile(profile: Profile) {
        val email = profile.email?.trim()?.takeIf { it.isNotBlank() } ?: return
        val uid = profile.id.takeIf { it.isNotBlank() } ?: return
        val lookupPayload = mapOf("uid" to uid, "email" to email)

        profile.username?.trim()?.removePrefix("@")?.lowercase()?.takeIf { isValidRtdbKey(it) }?.let { safeUsername ->
            try {
                usernamesRef.child(safeUsername).setValue(uid)
            } catch (_: Exception) {}
        }
        normalizeUsernameForLookup(profile.username)?.let { lookupUsername ->
            try {
                loginLookupRef.child("uname_$lookupUsername").setValue(lookupPayload)
            } catch (_: Exception) {}
        }
        normalizePhoneKey(profile.phoneNumber)?.let { cleanPhone ->
            try {
                phoneNumbersRef.child(cleanPhone).setValue(uid)
            } catch (_: Exception) {}
        }
        collectPhoneLookupKeys(profile.phoneNumber).forEach { lookupPhoneKey ->
            try {
                loginLookupRef.child(lookupPhoneKey).setValue(lookupPayload)
            } catch (_: Exception) {}
        }
    }

    suspend fun saveProfileToFirebase(profile: Profile): Boolean = withContext(Dispatchers.IO) {
        val previousProfile = profileCache[profile.id]
        suspendCancellableCoroutine { continuation ->
            val data = HashMap<String, Any?>()
            data["id"] = profile.id
            data["username"] = profile.username
            data["display_name"] = profile.displayName
            data["name"] = profile.name ?: profile.displayName
            data["email"] = profile.email
            data["phone_number"] = profile.phoneNumber
            data["avatar_url"] = profile.avatarUrl ?: profile.avatar
            data["bio"] = profile.bio
            data["status_message"] = profile.statusMessage ?: "Available"
            data["online_status"] = profile.onlineStatus
            data["show_last_seen"] = profile.showLastSeen
            data["show_read_receipts"] = profile.showReadReceipts

            usersRef.child(profile.id).updateChildren(data).addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val newUsername = profile.username?.trim()?.removePrefix("@")?.lowercase()?.takeIf { isValidRtdbKey(it) }
                    val oldUsername = previousProfile?.username?.trim()?.removePrefix("@")?.lowercase()?.takeIf { isValidRtdbKey(it) }
                    if (oldUsername != null && oldUsername != newUsername) {
                        try {
                            usernamesRef.child(oldUsername).removeValue()
                        } catch (_: Exception) {}
                    }
                    val newLookupUsername = normalizeUsernameForLookup(profile.username)
                    val oldLookupUsername = normalizeUsernameForLookup(previousProfile?.username)
                    if (oldLookupUsername != null && oldLookupUsername != newLookupUsername) {
                        try {
                            loginLookupRef.child("uname_$oldLookupUsername").removeValue()
                        } catch (_: Exception) {}
                    }

                    val newPhone = normalizePhoneKey(profile.phoneNumber)
                    val oldPhone = normalizePhoneKey(previousProfile?.phoneNumber)
                    if (oldPhone != null && oldPhone != newPhone) {
                        try {
                            phoneNumbersRef.child(oldPhone).removeValue()
                        } catch (_: Exception) {}
                    }
                    val newPhoneLookupKeys = collectPhoneLookupKeys(profile.phoneNumber)
                    val oldPhoneLookupKeys = collectPhoneLookupKeys(previousProfile?.phoneNumber)
                    oldPhoneLookupKeys.filterNot { it in newPhoneLookupKeys }.forEach { staleKey ->
                        try {
                            loginLookupRef.child(staleKey).removeValue()
                        } catch (_: Exception) {}
                    }

                    val email = profile.email?.trim()?.takeIf { it.isNotBlank() }
                    if (newUsername != null) {
                        try {
                            usernamesRef.child(newUsername).setValue(profile.id)
                        } catch (_: Exception) {}
                    }
                    if (newLookupUsername != null && email != null) {
                        try {
                            loginLookupRef.child("uname_$newLookupUsername").setValue(
                                mapOf("uid" to profile.id, "email" to email)
                            )
                        } catch (_: Exception) {}
                    }
                    if (newPhone != null) {
                        try {
                            phoneNumbersRef.child(newPhone).setValue(profile.id)
                        } catch (_: Exception) {}
                    }
                    if (email != null) {
                        newPhoneLookupKeys.forEach { lookupKey ->
                            try {
                                loginLookupRef.child(lookupKey).setValue(
                                    mapOf("uid" to profile.id, "email" to email)
                                )
                            } catch (_: Exception) {}
                        }
                    }
                    profileCache[profile.id] = profile
                    continuation.resume(true)
                } else {
                    continuation.resume(false)
                }
            }
        }
    }

    suspend fun getUserProfiles(userIds: List<String>): Map<String, Profile> = withContext(Dispatchers.IO) {
        val distinctIds = userIds.distinct().filter { it.isNotBlank() }
        if (distinctIds.isEmpty()) return@withContext emptyMap()
        val currentUid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
        coroutineScope {
            val fetched = distinctIds.map { id ->
                async {
                    when (val res = fetchProfileResultFromFirebase(id)) {
                        is RemoteProfileFetchResult.Found -> {
                            profileCache[id] = res.profile
                            id to res.profile
                        }
                        RemoteProfileFetchResult.Missing -> {
                            if (id == currentUid) {
                                profileCache[id]?.let { id to it }
                            } else {
                                val deleted = deletedUserPlaceholder(id)
                                profileCache[id] = deleted
                                id to deleted
                            }
                        }
                        RemoteProfileFetchResult.Error -> {
                            profileCache[id]?.let { id to it }
                        }
                    }
                }
            }.awaitAll()
            fetched.filterNotNull().toMap()
        }
    }

    suspend fun searchUsers(query: String): Resource<List<Profile>> = withContext(Dispatchers.IO) {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid.orEmpty()
        val q = query.trim().lowercase()

        val remoteResult = kotlinx.coroutines.withTimeoutOrNull(4500L) {
            suspendCancellableCoroutine<Resource<List<Profile>>> { continuation ->
                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val list = mutableListOf<Profile>()
                        for (child in snapshot.children) {
                            val uid = child.key ?: continue
                            if (uid == currentUserId) continue // Exclude self
                            if (isSnapshotDeleted(child)) continue // Exclude deleted accounts

                            val profile = parseProfileSnapshot(child, uid)
                            if (q.isBlank()) {
                                list.add(profile)
                            } else {
                                val matchesName = profile.displayName.lowercase().contains(q)
                                val matchesUsername = profile.username?.lowercase()?.contains(q) == true
                                val matchesEmail = profile.email?.lowercase()?.contains(q) == true
                                val matchesPhone = profile.phoneNumber?.contains(q) == true

                                if (matchesName || matchesUsername || matchesEmail || matchesPhone) {
                                    list.add(profile)
                                }
                            }
                        }
                        if (continuation.isActive) continuation.resume(Resource.Success(list))
                    }

                    override fun onCancelled(error: DatabaseError) {
                        if (continuation.isActive) continuation.resume(Resource.Error(error.message))
                    }
                }
                usersRef.addListenerForSingleValueEvent(listener)
                continuation.invokeOnCancellation {
                    usersRef.removeEventListener(listener)
                }
            }
        }
        if (remoteResult != null) {
            return@withContext remoteResult
        }

        val fallbackProfiles = LinkedHashMap<String, Profile>()
        profileCache.values.forEach { fallbackProfiles[it.id] = it }
        val ctx = ServiceLocator.contextOrNull()
        if (ctx != null && currentUserId.isNotBlank()) {
            try {
                com.msi.openchat.data.local.OpenChatDatabase.getInstance(ctx, currentUserId)
                    .userEnvironmentStore()
                    .getCachedSnapshot()
                    ?.peerProfiles
                    ?.values
                    ?.forEach { fallbackProfiles.putIfAbsent(it.id, it) }
            } catch (_: Exception) {}
        }
        val filtered = fallbackProfiles.values.filter { profile ->
            profile.id != currentUserId && !profile.isDeleted && (
                q.isBlank() ||
                    profile.displayName.lowercase().contains(q) ||
                    profile.username?.lowercase()?.contains(q) == true ||
                    profile.email?.lowercase()?.contains(q) == true ||
                    profile.phoneNumber?.contains(q) == true
                )
        }
        Resource.Success(filtered)
    }

    suspend fun updateProfile(
        displayName: String,
        username: String,
        bio: String,
        statusMessage: String = "Available",
        phoneNumber: String? = null,
        avatarUrl: String? = null
    ): Resource<Profile> = withContext(Dispatchers.IO) {
        val uid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
        if (uid.isNullOrBlank()) return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

        val currentProfile = when (val p = getUserProfile(uid, forceRefresh = true)) {
            is Resource.Success -> p.data
            else -> getStoredProfileFallback(uid)
                ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.profile_fetch_failed))
        }

        val updated = currentProfile.copy(
            displayName = displayName,
            name = displayName,
            username = username,
            bio = bio,
            statusMessage = statusMessage,
            phoneNumber = phoneNumber ?: currentProfile.phoneNumber,
            avatarUrl = avatarUrl ?: currentProfile.avatarUrl,
            avatar = avatarUrl ?: currentProfile.avatar
        )

        val success = saveProfileToFirebase(updated)
        if (success) {
            profileCache[uid] = updated
            sessionManager.secureStorage.setCachedUsername(username)
            sessionManager.secureStorage.setCachedDisplayName(displayName)

            // Update Firebase Auth user display name and photoUrl
            try {
                val fbUser = FirebaseManager.auth.currentUser
                val profileChangeBuilder = com.google.firebase.auth.UserProfileChangeRequest.Builder()
                    .setDisplayName(displayName)
                if (!updated.avatarUrl.isNullOrBlank()) {
                    profileChangeBuilder.setPhotoUri(android.net.Uri.parse(updated.avatarUrl))
                }
                fbUser?.updateProfile(profileChangeBuilder.build())
            } catch (_: Exception) {}

            Resource.Success(updated)
        } else {
            Resource.Error(ServiceLocator.getString(R.string.profile_update_failed))
        }
    }

    suspend fun uploadAvatar(
        context: android.content.Context,
        imageUri: android.net.Uri,
        onProgress: (Float) -> Unit = {}
    ): Resource<String> = withContext(Dispatchers.IO) {
        try {
            onProgress(0.1f)
            // Compress image to a temporary file
            val tempFile = com.msi.openchat.core.media.MediaCompressionManager.compressMedia(
                context = context,
                sourceUriString = imageUri.toString(),
                type = "image",
                mimeType = "image/jpeg"
            ) ?: com.msi.openchat.core.media.MediaCompressionManager.copyUriToTempFile(
                context = context,
                uriString = imageUri.toString(),
                mimeType = "image/jpeg"
            ) ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.profile_image_process_failed))

            onProgress(0.2f)
            val uploadRes = com.msi.openchat.core.backend.BackendManager.uploadFile(
                file = tempFile,
                mimeType = "image/jpeg",
                bucket = Constants.BUCKET_AVATARS,
                onProgress = { p -> onProgress(0.2f + p * 0.8f) }
            )

            // Delete temporary scratch file
            try { tempFile.delete() } catch (_: Exception) {}

            when (uploadRes) {
                is Resource.Success<String> -> {
                    onProgress(1.0f)
                    Resource.Success(uploadRes.data)
                }
                is Resource.Error -> {
                    Resource.Error(uploadRes.message)
                }
                else -> Resource.Error(ServiceLocator.getString(R.string.profile_upload_incomplete))
            }
        } catch (e: Exception) {
            Resource.Error(ServiceLocator.getString(R.string.profile_avatar_upload_error, e.message.orEmpty()), e)
        }
    }

    suspend fun updateOnlineStatus(status: String) = withContext(Dispatchers.IO) {
        val uid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid ?: return@withContext
        val userNode = usersRef.child(uid)

        val updates = HashMap<String, Any?>()
        updates["online_status"] = status
        updates["last_seen"] = ServerValue.TIMESTAMP

        try {
            if (status == "online") {
                // Arm server-side disconnect hook FIRST so sudden connection drops mark offline automatically
                val disconnectUpdates = HashMap<String, Any?>()
                disconnectUpdates["online_status"] = "offline"
                disconnectUpdates["last_seen"] = ServerValue.TIMESTAMP
                userNode.onDisconnect().updateChildren(disconnectUpdates)
            } else {
                userNode.onDisconnect().cancel()
            }
            userNode.updateChildren(updates)
        } catch (e: Exception) {
            Log.w(tag, "Failed to update online status ($status): ${e.message}")
        }
    }

    fun observeUserProfile(userId: String): Flow<Profile?> = callbackFlow {
        // Emit cached immediately to avoid lag
        profileCache[userId]?.let { trySend(it) }
        val currentUid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (isSnapshotDeleted(snapshot)) {
                    if (userId.isNotBlank() && userId != currentUid) {
                        val deleted = deletedUserPlaceholder(userId)
                        profileCache[userId] = deleted
                        trySend(deleted)
                    } else {
                        trySend(null)
                    }
                } else {
                    val p = parseProfileSnapshot(snapshot, userId)
                    profileCache[userId] = p
                    trySend(p)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(tag, "observeUserProfile error for $userId: ${error.message}")
            }
        }
        try {
            usersRef.child(userId).addValueEventListener(listener)
        } catch (e: Exception) {
            close(e)
        }
        awaitClose { usersRef.child(userId).removeEventListener(listener) }
    }

    fun observeUserProfiles(userIds: List<String>): Flow<Map<String, Profile>> = callbackFlow {
        if (userIds.isEmpty()) {
            trySend(emptyMap())
            awaitClose {}
            return@callbackFlow
        }

        val currentUid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
        val map = mutableMapOf<String, Profile>()
        userIds.forEach { id -> profileCache[id]?.let { map[id] = it } }
        if (map.isNotEmpty()) {
            trySend(map.toMap())
        }

        val listeners = mutableMapOf<String, ValueEventListener>()
        userIds.distinct().forEach { uid ->
            val l = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (isSnapshotDeleted(snapshot)) {
                        if (uid.isNotBlank() && uid != currentUid) {
                            val deleted = deletedUserPlaceholder(uid)
                            profileCache[uid] = deleted
                            map[uid] = deleted
                            trySend(map.toMap())
                        }
                    } else {
                        val p = parseProfileSnapshot(snapshot, uid)
                        profileCache[uid] = p
                        map[uid] = p
                        trySend(map.toMap())
                    }
                }
                override fun onCancelled(error: DatabaseError) {}
            }
            listeners[uid] = l
            try {
                usersRef.child(uid).addValueEventListener(l)
            } catch (_: Exception) {}
        }

        awaitClose {
            listeners.forEach { (uid, l) -> usersRef.child(uid).removeEventListener(l) }
        }
    }

    fun updateFcmToken(userId: String, token: String) {
        if (userId.isNotBlank() && token.isNotBlank()) {
            com.msi.openchat.core.backend.IncomingEventCoordinator.syncFcmToken(null, token)
        }
    }

    private fun parseProfileSnapshot(snapshot: DataSnapshot, fallbackId: String): Profile {
        val isDeleted = snapshot.child("is_deleted").getValue(Boolean::class.java) == true
        if (isDeleted) {
            return deletedUserPlaceholder(snapshot.child("id").getValue(String::class.java) ?: fallbackId)
        }
        val id = snapshot.child("id").getValue(String::class.java) ?: fallbackId
        val username = snapshot.child("username").getValue(String::class.java)
        val displayName = snapshot.child("display_name").getValue(String::class.java)
            ?: snapshot.child("name").getValue(String::class.java)
            ?: username
            ?: ServiceLocator.getString(R.string.common_user)
        val name = snapshot.child("name").getValue(String::class.java)
        val email = snapshot.child("email").getValue(String::class.java)
        val phoneNumber = snapshot.child("phone_number").getValue(String::class.java)
        val avatarUrl = snapshot.child("avatar_url").getValue(String::class.java)
        val bio = snapshot.child("bio").getValue(String::class.java)
        val statusMessage = snapshot.child("status_message").getValue(String::class.java) ?: "Available"
        val onlineStatus = snapshot.child("online_status").getValue(String::class.java) ?: "offline"
        val lastSeen = snapshot.child("last_seen").value?.toString()
        val showLastSeen = snapshot.child("show_last_seen").getValue(Boolean::class.java) ?: true
        val showReadReceipts = snapshot.child("show_read_receipts").getValue(Boolean::class.java) ?: true

        return Profile(
            id = id,
            username = username,
            displayName = displayName,
            name = name,
            email = email,
            phoneNumber = phoneNumber,
            avatarUrl = avatarUrl,
            avatar = avatarUrl,
            bio = bio,
            statusMessage = statusMessage,
            onlineStatus = onlineStatus,
            lastSeen = lastSeen,
            showLastSeen = showLastSeen,
            showReadReceipts = showReadReceipts,
            isDeleted = false
        )
    }

    /**
     * Resolves avatar URL for a profile or cached user, returning null if missing or deleted so UI falls back to default avatar.
     */
    fun getAvatarUrl(userId: String): String? {
        val p = profileCache[userId]
        if (p?.isDeleted == true) return null
        return p?.avatarUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: p?.avatar?.trim()?.takeIf { it.isNotBlank() }
    }

    fun getAvatarUrl(profile: Profile?): String? {
        if (profile?.isDeleted == true) return null
        return profile?.avatarUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: profile?.avatar?.trim()?.takeIf { it.isNotBlank() }
    }
}

