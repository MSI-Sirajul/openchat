package com.msi.openchat

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.backend.BackendConnectionManager
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.EventDeduplicator
import com.msi.openchat.core.backend.IncomingEvent
import android.app.AlarmManager
import com.msi.openchat.core.backend.ReconnectBackoffPolicy
import com.msi.openchat.core.backend.ServiceRecallCoordinator
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.presence.PresenceHelper
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.videocall.VideoCallService
import com.msi.openchat.service.call.OpenChatCallService
import com.msi.openchat.service.call.OpenChatKeepAliveService
import com.msi.openchat.service.notification.OpenChatFirebaseMessagingService
import com.msi.openchat.service.sync.OpenChatBootReceiver
import com.msi.openchat.service.sync.ServiceRecallReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackendArchitectureAndServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        BackendManager.resetEventDeduplicationForTests()
        OpenChatBootReceiver.resetCooldownForTests(context)
    }

    @After
    fun tearDown() {
        BackendManager.resetEventDeduplicationForTests()
        OpenChatBootReceiver.resetCooldownForTests(context)
        try {
            ServiceLocator.sessionManager.clearSession()
        } catch (_: Exception) {}
    }

    @Test
    fun `ReconnectBackoffPolicy applies exponential growth cap jitter and reset`() {
        var fixedJitter = 0.0
        val policy = ReconnectBackoffPolicy(
            baseDelayMs = 1_000L,
            maxDelayMs = 8_000L,
            multiplier = 2.0,
            jitterRatio = 0.25,
            maxAttempts = 5,
            randomProvider = { _, _ -> fixedJitter }
        )

        assertEquals(1_000L, policy.nextDelayMs())
        assertEquals(2_000L, policy.nextDelayMs())
        assertEquals(4_000L, policy.nextDelayMs())
        assertEquals(8_000L, policy.nextDelayMs())
        assertEquals(8_000L, policy.nextDelayMs())
        assertTrue(policy.isExhausted())
        assertNull(policy.nextDelayMs())

        policy.reset()
        assertEquals(0, policy.attemptCount)
        assertFalse(policy.isExhausted())

        fixedJitter = 200.0
        val jittered = policy.nextDelayMs()!!
        assertEquals(1_200L, jittered)
    }

    @Test
    fun `EventDeduplicator enforces idempotency TTL expiration and bounded LRU eviction`() {
        var nowMs = 1_000L
        val dedupe = EventDeduplicator(maxEntries = 3, ttlMs = 5_000L, clockMs = { nowMs })

        assertTrue(dedupe.shouldProcess("evt_1"))
        assertFalse(dedupe.shouldProcess("evt_1"))
        assertTrue(dedupe.shouldProcess("evt_2"))
        assertTrue(dedupe.shouldProcess("evt_3"))
        assertEquals(3, dedupe.size())

        // Adding a 4th item evicts oldest (evt_1)
        assertTrue(dedupe.shouldProcess("evt_4"))
        assertEquals(3, dedupe.size())
        assertTrue(dedupe.shouldProcess("evt_1"))

        // Advance past TTL -> previously seen evt_4 expires and is accepted again
        nowMs += 6_000L
        assertTrue(dedupe.shouldProcess("evt_4"))
    }

    @Test
    fun `IncomingEvent parser classifies messages calls cancels and sync events accurately`() {
        val audioEvent = IncomingEvent.fromRawMap(
            data = mapOf(
                "type" to "incoming_call",
                "call_id" to "audio_call_abc",
                "call_type" to "audio",
                "sender_id" to "caller_1",
                "recipient_id" to "me_1"
            ),
            isHighPriority = true
        )
        assertEquals(IncomingEvent.Type.AUDIO_CALL, audioEvent.type)
        assertEquals("AUDIO_CALL:audio_call_abc", audioEvent.eventId)
        assertEquals("me_1", audioEvent.recipientId)

        val videoEvent = IncomingEvent.fromRawMap(
            data = mapOf(
                "type" to "incoming_call",
                "call_id" to "video_call_xyz",
                "sender_id" to "caller_2"
            ),
            isHighPriority = true
        )
        assertEquals(IncomingEvent.Type.VIDEO_CALL, videoEvent.type)

        val cancelEvent = IncomingEvent.fromRawMap(
            data = mapOf("type" to "call_cancelled", "call_id" to "audio_call_abc")
        )
        assertEquals(IncomingEvent.Type.CALL_CANCEL, cancelEvent.type)

        val syncEvent = IncomingEvent.fromRawMap(
            data = mapOf("type" to "background_sync", "event_id" to "sync_9")
        )
        assertEquals(IncomingEvent.Type.SYNC, syncEvent.type)
        assertEquals("SYNC:sync_9", syncEvent.eventId)
    }

    @Test
    fun `BackendManager dispatchIncomingEvent validates auth recipient priority idempotency and isolation`() {
        val calls = mutableListOf<String>()
        val handler = recordingHandler(calls)

        // 1. Unauthenticated rejected
        val unauthResult = BackendManager.dispatchIncomingEvent(
            context = context,
            event = IncomingEvent(eventId = "e1", type = IncomingEvent.Type.MESSAGE),
            authenticatedUidOverride = "",
            isCallBusyOverride = false,
            handler = handler
        )
        assertEquals(IncomingEvent.DispatchResult.IGNORED_UNAUTHENTICATED, unauthResult)
        assertTrue(calls.isEmpty())

        // 2. Wrong recipient rejected
        val wrongRecipient = BackendManager.dispatchIncomingEvent(
            context = context,
            event = IncomingEvent(eventId = "e2", type = IncomingEvent.Type.MESSAGE, recipientId = "other_user"),
            authenticatedUidOverride = "me_1",
            isCallBusyOverride = false,
            handler = handler
        )
        assertEquals(IncomingEvent.DispatchResult.IGNORED_WRONG_RECIPIENT, wrongRecipient)
        assertTrue(calls.isEmpty())

        // 3. Ordinary message routes ONLY to onMessage (never starts call handler)
        val msgEvent = IncomingEvent(
            eventId = "MESSAGE:msg_1",
            type = IncomingEvent.Type.MESSAGE,
            recipientId = "me_1",
            conversationId = "direct_a_b",
            body = "Hello"
        )
        assertEquals(
            IncomingEvent.DispatchResult.HANDLED,
            BackendManager.dispatchIncomingEvent(context, msgEvent, "me_1", false, handler)
        )
        assertEquals(listOf("message:MESSAGE:msg_1"), calls)

        // 4. Duplicate event ID is strictly dropped
        assertEquals(
            IncomingEvent.DispatchResult.IGNORED_DUPLICATE,
            BackendManager.dispatchIncomingEvent(context, msgEvent, "me_1", false, handler)
        )
        assertEquals(1, calls.size)

        // 5. Low-priority FCM call event is deferred to sync (never rings directly)
        calls.clear()
        val lowPrioCall = IncomingEvent(
            eventId = "AUDIO_CALL:audio_call_low",
            type = IncomingEvent.Type.AUDIO_CALL,
            callId = "audio_call_low",
            isHighPriority = false,
            source = IncomingEvent.SOURCE_FCM
        )
        assertEquals(
            IncomingEvent.DispatchResult.IGNORED_LOW_PRIORITY,
            BackendManager.dispatchIncomingEvent(context, lowPrioCall, "me_1", false, handler)
        )
        assertEquals(listOf("sync:AUDIO_CALL:audio_call_low"), calls)

        // 6. High-priority audio and video calls route to isolated handlers & respect busy guard
        calls.clear()
        val audioCall = IncomingEvent(
            eventId = "AUDIO_CALL:audio_call_10",
            type = IncomingEvent.Type.AUDIO_CALL,
            callId = "audio_call_10",
            callType = "audio",
            isHighPriority = true,
            source = IncomingEvent.SOURCE_FCM
        )
        assertEquals(
            IncomingEvent.DispatchResult.HANDLED,
            BackendManager.dispatchIncomingEvent(context, audioCall, "me_1", false, handler)
        )
        val videoCall = IncomingEvent(
            eventId = "VIDEO_CALL:video_call_20",
            type = IncomingEvent.Type.VIDEO_CALL,
            callId = "video_call_20",
            callType = "video",
            isHighPriority = true,
            source = IncomingEvent.SOURCE_FCM
        )
        assertEquals(
            IncomingEvent.DispatchResult.IGNORED_BUSY,
            BackendManager.dispatchIncomingEvent(context, videoCall, "me_1", true, handler)
        )
        assertEquals(listOf("audio:audio_call_10"), calls)

        // 7. Call cancel routes cleanly
        calls.clear()
        val cancel = IncomingEvent(
            eventId = "CALL_CANCEL:audio_call_10",
            type = IncomingEvent.Type.CALL_CANCEL,
            callId = "audio_call_10",
            callType = "audio"
        )
        assertEquals(
            IncomingEvent.DispatchResult.HANDLED,
            BackendManager.dispatchIncomingEvent(context, cancel, "me_1", true, handler)
        )
        assertEquals(listOf("cancel:audio_call_10"), calls)
    }

    @Test
    fun `OpenChatBootReceiver debounces duplicates and never launches keep-alive FGS on boot`() {
        val shadowApp = Shadows.shadowOf(context as Application)
        while (shadowApp.nextStartedService != null) {
            // drain
        }

        val receiver = OpenChatBootReceiver()
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertNull("Boot receiver must not launch a foreground service on BOOT_COMPLETED", shadowApp.nextStartedService)

        // Second broadcast immediately after should be ignored by cooldown
        assertFalse(OpenChatBootReceiver.shouldHandleBootBroadcast(context))
        assertFalse(OpenChatBootReceiver.shouldHandleBootBroadcast(context, System.currentTimeMillis() + 5_000L))
        assertTrue(
            OpenChatBootReceiver.shouldHandleBootBroadcast(
                context,
                System.currentTimeMillis() + OpenChatBootReceiver.BOOT_COOLDOWN_MS + 1_000L
            )
        )
    }

    @Test
    fun `manifest declares optimized permissions and accurate non-exported service attributes`() {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(
            context.packageName,
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS
        )

        val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(permissions.contains("android.permission.CHANGE_WIFI_STATE"))
        assertFalse(permissions.contains("android.permission.ACCESS_WIFI_STATE"))
        assertFalse(permissions.contains("android.permission.CHANGE_NETWORK_STATE"))
        assertFalse(permissions.contains("android.permission.BLUETOOTH_ADMIN"))
        assertFalse(permissions.contains("android.permission.BLUETOOTH_SCAN"))
        assertFalse(permissions.contains("android.permission.NEARBY_WIFI_DEVICES"))
        assertTrue(permissions.contains("android.permission.INTERNET"))
        assertTrue(permissions.contains("android.permission.ACCESS_NETWORK_STATE"))

        val servicesByName = pkgInfo.services.orEmpty().associateBy { it.name }
        val audioSvc = servicesByName[OpenChatCallService::class.java.name]
        val videoSvc = servicesByName[VideoCallService::class.java.name]
        val keepAliveSvc = servicesByName[OpenChatKeepAliveService::class.java.name]
        val fcmSvc = servicesByName[OpenChatFirebaseMessagingService::class.java.name]

        assertNotNull(audioSvc)
        assertNotNull(videoSvc)
        assertNotNull(keepAliveSvc)
        assertNotNull(fcmSvc)

        assertFalse(audioSvc!!.exported)
        assertFalse(videoSvc!!.exported)
        assertFalse(keepAliveSvc!!.exported)
        assertFalse(fcmSvc!!.exported)

        assertEquals(0, audioSvc.flags and ServiceInfo.FLAG_STOP_WITH_TASK)
        assertEquals(0, videoSvc.flags and ServiceInfo.FLAG_STOP_WITH_TASK)
        // Keep-alive bridge survives clearing from recents
        assertEquals(0, keepAliveSvc.flags and ServiceInfo.FLAG_STOP_WITH_TASK)

        assertTrue(permissions.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
        assertTrue(permissions.contains("android.permission.RECEIVE_BOOT_COMPLETED"))

        val receiversByName = pkgInfo.receivers.orEmpty().associateBy { it.name }
        val recallReceiver = receiversByName[ServiceRecallReceiver::class.java.name]
        assertNotNull(recallReceiver)
        assertFalse(recallReceiver!!.exported)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertEquals(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL,
                audioSvc.foregroundServiceType
            )
            assertEquals(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL,
                videoSvc.foregroundServiceType
            )
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, keepAliveSvc.foregroundServiceType)
        }
    }

    @Test
    fun `OpenChatKeepAliveService exposes LocalBinder returns START_STICKY when authenticated and VideoCallService stops on invalid accept`() {
        val keepAliveController = Robolectric.buildService(OpenChatKeepAliveService::class.java).create()
        try {
            // Exposes working LocalBinder for BackendManager coordination
            val binder = keepAliveController.get().onBind(Intent(context, OpenChatKeepAliveService::class.java))
            assertTrue(binder is OpenChatKeepAliveService.LocalBinder)

            // Unauthenticated -> START_NOT_STICKY
            ServiceLocator.sessionManager.clearSession()
            val unauthResult = keepAliveController.get().onStartCommand(
                Intent(context, OpenChatKeepAliveService::class.java).apply {
                    action = OpenChatKeepAliveService.ACTION_START
                },
                0,
                1
            )
            assertEquals(Service.START_NOT_STICKY, unauthResult)

            // Authenticated -> START_STICKY
            ServiceLocator.sessionManager.saveSession("test_token", "test_refresh", "user_1", "user@test.com")
            val authResult = keepAliveController.get().onStartCommand(
                Intent(context, OpenChatKeepAliveService::class.java).apply {
                    action = OpenChatKeepAliveService.ACTION_START
                },
                0,
                2
            )
            assertEquals(Service.START_STICKY, authResult)

            // Explicit stop -> START_NOT_STICKY
            val stopResult = keepAliveController.get().onStartCommand(
                Intent(context, OpenChatKeepAliveService::class.java).apply {
                    action = OpenChatKeepAliveService.ACTION_STOP
                },
                0,
                3
            )
            assertEquals(Service.START_NOT_STICKY, stopResult)
        } finally {
            keepAliveController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }

        val videoController = Robolectric.buildService(VideoCallService::class.java).create()
        try {
            val result = videoController.get().onStartCommand(
                Intent(context, VideoCallService::class.java).apply {
                    action = VideoCallService.ACTION_ACCEPT
                    putExtra(VideoCallService.EXTRA_CALL_ID, "")
                },
                0,
                1
            )
            assertEquals(Service.START_NOT_STICKY, result)
            assertTrue(Shadows.shadowOf(videoController.get()).isStoppedBySelf)
        } finally {
            videoController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `presence stays online while connected within 12-minute grace window and turns offline on disconnect or timeout`() {
        val now = 1_700_000_000_000L

        // Foreground + connected -> online
        assertTrue(BackendConnectionManager.shouldBeOnlineNow(true, true, true, now, now))

        // Backgrounded 5 minutes ago + connected -> STILL online
        assertTrue(
            BackendConnectionManager.shouldBeOnlineNow(
                isNetworkAvailable = true,
                isFirebaseConnected = true,
                isAppForegrounded = false,
                lastAppEntryAtMs = now - 5L * 60_000L,
                nowMs = now
            )
        )

        // Backgrounded 5 minutes ago + server disconnected -> OFFLINE
        assertFalse(
            BackendConnectionManager.shouldBeOnlineNow(
                isNetworkAvailable = true,
                isFirebaseConnected = false,
                isAppForegrounded = false,
                lastAppEntryAtMs = now - 5L * 60_000L,
                nowMs = now
            )
        )

        // Backgrounded 13 minutes ago + connected -> OFFLINE (passed 12-min idle window)
        assertFalse(
            BackendConnectionManager.shouldBeOnlineNow(
                isNetworkAvailable = true,
                isFirebaseConnected = true,
                isAppForegrounded = false,
                lastAppEntryAtMs = now - 13L * 60_000L,
                nowMs = now
            )
        )

        // Backgrounded 20 minutes ago + active call + connected -> STILL online
        assertTrue(
            BackendConnectionManager.shouldBeOnlineNow(
                isNetworkAvailable = true,
                isFirebaseConnected = true,
                isAppForegrounded = false,
                lastAppEntryAtMs = now - 20L * 60_000L,
                nowMs = now,
                isCallActive = true
            )
        )

        // Active call + server disconnected -> OFFLINE
        assertFalse(
            BackendConnectionManager.shouldBeOnlineNow(
                isNetworkAvailable = true,
                isFirebaseConnected = false,
                isAppForegrounded = false,
                lastAppEntryAtMs = now - 2L * 60_000L,
                nowMs = now,
                isCallActive = true
            )
        )

        // PresenceHelper 15-minute freshness window & formatPresenceStatus alignment
        val recentOnline = Profile(
            id = "u1",
            onlineStatus = "online",
            lastSeen = (now - 10L * 60_000L).toString()
        )
        assertTrue(PresenceHelper.isUserOnline(recentOnline, now))
        assertEquals("Online", PresenceHelper.formatPresenceStatus(recentOnline, now))

        val staleOnline = Profile(
            id = "u2",
            onlineStatus = "online",
            lastSeen = (now - 16L * 60_000L).toString()
        )
        assertFalse(PresenceHelper.isUserOnline(staleOnline, now))
        assertTrue(PresenceHelper.formatPresenceStatus(staleOnline, now) != "Online")

        val disconnectedProfile = Profile(
            id = "u3",
            onlineStatus = "offline",
            lastSeen = (now - 10_000L).toString()
        )
        assertFalse(PresenceHelper.isUserOnline(disconnectedProfile, now))

        // Boot receiver accepts QUICKBOOT_POWERON too
        assertTrue(OpenChatBootReceiver.isSupportedAction("android.intent.action.QUICKBOOT_POWERON"))
        assertTrue(OpenChatBootReceiver.isSupportedAction("com.htc.intent.action.QUICKBOOT_POWERON"))
        assertTrue(OpenChatBootReceiver.isSupportedAction(Intent.ACTION_BOOT_COMPLETED))
    }

    @Test
    fun `bindKeepAliveService skips when not running, stop prevents reschedule race, and idle cutoff alarm stays isolated`() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarmManager = Shadows.shadowOf(alarmManager)

        // 1. Must never illegally cold-start FGS when service is not running
        assertFalse(OpenChatKeepAliveService.isRunning())
        assertFalse(ServiceRecallCoordinator.bindKeepAliveService(context))

        // 2. Calling stop() before destroy() while authenticated must NOT schedule a recall alarm
        ServiceRecallCoordinator.cancelScheduledRecall(context)
        ServiceRecallCoordinator.cancelIdlePresenceCutoff(context)
        val initialAlarmCount = shadowAlarmManager.scheduledAlarms.size

        ServiceLocator.sessionManager.saveSession("test_token", "test_refresh", "user_1", "user@test.com")
        val controller = Robolectric.buildService(OpenChatKeepAliveService::class.java).create()
        try {
            OpenChatKeepAliveService.stop(context)
        } finally {
            controller.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(initialAlarmCount, shadowAlarmManager.scheduledAlarms.size)

        // 3. Idle presence cutoff alarm and recall alarm use distinct PendingIntents
        ServiceRecallCoordinator.scheduleDelayedRecall(context, 15_000L, "task_removed")
        ServiceRecallCoordinator.scheduleIdlePresenceCutoff(context, 60_000L)
        assertEquals(initialAlarmCount + 2, shadowAlarmManager.scheduledAlarms.size)

        ServiceRecallCoordinator.cancelIdlePresenceCutoff(context)
        assertEquals(initialAlarmCount + 1, shadowAlarmManager.scheduledAlarms.size)

        ServiceRecallCoordinator.cancelScheduledRecall(context)
        assertEquals(initialAlarmCount, shadowAlarmManager.scheduledAlarms.size)
    }

    private fun recordingHandler(calls: MutableList<String>) = object : BackendManager.IncomingEventHandler {
        override fun onMessage(event: IncomingEvent) { calls.add("message:${event.eventId}") }
        override fun onAudioCall(event: IncomingEvent) { calls.add("audio:${event.callId}") }
        override fun onVideoCall(event: IncomingEvent) { calls.add("video:${event.callId}") }
        override fun onCallCancel(event: IncomingEvent) { calls.add("cancel:${event.callId}") }
        override fun onMissedAudioCall(event: IncomingEvent) { calls.add("missed_audio") }
        override fun onMissedVideoCall(event: IncomingEvent) { calls.add("missed_video") }
        override fun onFriendRequest(event: IncomingEvent) { calls.add("friend_req:${event.requestId}") }
        override fun onFriendAccepted(event: IncomingEvent) { calls.add("friend_acc:${event.conversationId}") }
        override fun onNewFriend(event: IncomingEvent) { calls.add("new_friend:${event.senderId}") }
        override fun onAnnouncement(event: IncomingEvent) { calls.add("announcement") }
        override fun onAppUpdate(event: IncomingEvent) { calls.add("app_update") }
        override fun onSecurityAlert(event: IncomingEvent) { calls.add("security") }
        override fun onAccountImportant(event: IncomingEvent) { calls.add("account") }
        override fun onSync(event: IncomingEvent) { calls.add("sync:${event.eventId}") }
    }
}
