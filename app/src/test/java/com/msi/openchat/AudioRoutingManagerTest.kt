package com.msi.openchat

import android.media.AudioDeviceInfo
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.R
import com.msi.openchat.core.audio.AudioDeviceModel
import com.msi.openchat.core.audio.AudioDeviceRepository
import com.msi.openchat.core.audio.AudioRouteState
import com.msi.openchat.core.audio.AudioRouteType
import com.msi.openchat.core.audio.AudioRoutingManager
import com.msi.openchat.feature.calls.ui.AudioOutputBottomSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioRoutingManagerTest {

    private val btDevice = AudioDeviceModel(
        10,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioRouteType.BLUETOOTH,
        "Buds Pro",
        "Bluetooth audio",
        false
    )
    private val bleDevice = AudioDeviceModel(
        11,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioRouteType.BLUETOOTH,
        "LE Headset",
        "Bluetooth LE Audio",
        false
    )
    private val wiredDevice = AudioDeviceModel(
        20,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioRouteType.WIRED_HEADSET,
        "Wired Headset",
        "Wired audio",
        false
    )
    private val usbDevice = AudioDeviceModel(
        30,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioRouteType.USB_HEADSET,
        "USB-C Headset",
        "USB audio",
        false
    )
    private val speakerDevice = AudioDeviceModel(
        40,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioRouteType.SPEAKER,
        "Speaker",
        "Phone loudspeaker",
        false
    )
    private val earpieceDevice = AudioDeviceModel(
        50,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        AudioRouteType.EARPIECE,
        "Earpiece",
        "Phone earpiece",
        false
    )

    @Test
    fun mapAndroidDeviceType_mapsSupportedCommTypesAndIgnoresA2dp() {
        assertEquals(AudioRouteType.BLUETOOTH, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertEquals(AudioRouteType.BLUETOOTH, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertEquals(AudioRouteType.WIRED_HEADSET, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertEquals(AudioRouteType.WIRED_HEADSET, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals(AudioRouteType.USB_HEADSET, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(AudioRouteType.SPEAKER, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertEquals(AudioRouteType.EARPIECE, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        // A2DP-only paired devices must NOT be treated as VoIP communication devices.
        assertEquals(AudioRouteType.OTHER, AudioDeviceRepository.mapAndroidDeviceType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
    }

    @Test
    fun resolveInitialDevice_appliesDeterministicPriority() {
        // Wired > USB > Bluetooth > default
        val all = listOf(earpieceDevice, speakerDevice, btDevice, usbDevice, wiredDevice)
        assertEquals(wiredDevice.id, AudioRoutingManager.resolveInitialDevice(all, false)?.id)
        assertEquals(wiredDevice.id, AudioRoutingManager.resolveInitialDevice(all, true)?.id)

        val usbAndBt = listOf(earpieceDevice, speakerDevice, btDevice, usbDevice)
        assertEquals(usbDevice.id, AudioRoutingManager.resolveInitialDevice(usbAndBt, true)?.id)

        val btOnly = listOf(earpieceDevice, speakerDevice, btDevice)
        assertEquals(btDevice.id, AudioRoutingManager.resolveInitialDevice(btOnly, false)?.id)

        val internalOnly = listOf(earpieceDevice, speakerDevice)
        assertEquals(earpieceDevice.id, AudioRoutingManager.resolveInitialDevice(internalOnly, false)?.id)
        assertEquals(speakerDevice.id, AudioRoutingManager.resolveInitialDevice(internalOnly, true)?.id)
    }

    @Test
    fun resolveDeviceAfterChange_respectsManualOverrideAndAutoSwitchesOnNewPlug() {
        // User manually chose speaker while BT was already connected -> stays on speaker.
        val withBtAndSpeaker = listOf(btDevice, speakerDevice, earpieceDevice)
        val stayedOnSpeaker = AudioRoutingManager.resolveDeviceAfterChange(
            setOf(btDevice.id),
            withBtAndSpeaker,
            speakerDevice.id,
            AudioRouteType.SPEAKER,
            speakerDevice.id,
            AudioRouteType.SPEAKER,
            false
        )
        assertEquals(speakerDevice.id, stayedOnSpeaker?.id)

        // New USB headset plugged in mid-call -> overrides manual speaker choice.
        val withNewUsb = listOf(btDevice, usbDevice, speakerDevice, earpieceDevice)
        val autoSwitchedUsb = AudioRoutingManager.resolveDeviceAfterChange(
            setOf(btDevice.id),
            withNewUsb,
            speakerDevice.id,
            AudioRouteType.SPEAKER,
            speakerDevice.id,
            AudioRouteType.SPEAKER,
            false
        )
        assertEquals(usbDevice.id, autoSwitchedUsb?.id)

        // Active Bluetooth disconnected with wired still present -> falls back to wired.
        val afterBtDrop = listOf(wiredDevice, speakerDevice, earpieceDevice)
        val fallbackWired = AudioRoutingManager.resolveDeviceAfterChange(
            setOf(btDevice.id, wiredDevice.id),
            afterBtDrop,
            btDevice.id,
            AudioRouteType.BLUETOOTH,
            btDevice.id,
            AudioRouteType.BLUETOOTH,
            true
        )
        assertEquals(wiredDevice.id, fallbackWired?.id)

        // USB disconnected with no other headsets -> falls back to default (speaker for video).
        val afterUsbDrop = listOf(speakerDevice, earpieceDevice)
        val fallbackSpeaker = AudioRoutingManager.resolveDeviceAfterChange(
            setOf(usbDevice.id),
            afterUsbDrop,
            usbDevice.id,
            AudioRouteType.USB_HEADSET,
            usbDevice.id,
            AudioRouteType.USB_HEADSET,
            true
        )
        assertEquals(speakerDevice.id, fallbackSpeaker?.id)
    }

    @Test
    fun computeNextRoute_cyclesAllRoutesIncludingUsb() {
        val all = listOf(btDevice, wiredDevice, usbDevice, speakerDevice, earpieceDevice)
        assertEquals(AudioRouteType.WIRED_HEADSET, AudioRoutingManager.computeNextRoute(all, AudioRouteType.BLUETOOTH))
        assertEquals(AudioRouteType.USB_HEADSET, AudioRoutingManager.computeNextRoute(all, AudioRouteType.WIRED_HEADSET))
        assertEquals(AudioRouteType.SPEAKER, AudioRoutingManager.computeNextRoute(all, AudioRouteType.USB_HEADSET))
        assertEquals(AudioRouteType.EARPIECE, AudioRoutingManager.computeNextRoute(all, AudioRouteType.SPEAKER))
        assertEquals(AudioRouteType.BLUETOOTH, AudioRoutingManager.computeNextRoute(all, AudioRouteType.EARPIECE))
    }

    @Test
    fun audioOutputBottomSheet_rendersActiveCheckAndTriggersSelection() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_OpenChat_CallScreen)

        var selected: AudioDeviceModel? = null
        val sheet = AudioOutputBottomSheet(activity, null, false) { device ->
            selected = device
        }
        sheet.show()

        val activeUsb = usbDevice.withActive(true)
        val state = AudioRouteState(
            AudioRouteType.USB_HEADSET,
            activeUsb,
            listOf(bleDevice, wiredDevice, activeUsb, speakerDevice, earpieceDevice),
            false,
            null,
            true,
            true
        )
        sheet.renderState(state)

        val container = sheet.findViewById<LinearLayout>(R.id.container_audio_devices)
        assertNotNull(container)
        assertEquals(5, container!!.childCount)

        // Row 2 is USB (active)
        val usbRow = container.getChildAt(2)
        val usbTitle = usbRow.findViewById<TextView>(R.id.text_device_name)
        val usbCheck = usbRow.findViewById<ImageView>(R.id.icon_device_active)
        assertEquals("USB-C Headset", usbTitle.text.toString())
        assertEquals(View.VISIBLE, usbCheck.visibility)

        // Row 3 is Speaker (inactive) -> tap selects it
        val speakerRow = container.getChildAt(3)
        val speakerCheck = speakerRow.findViewById<ImageView>(R.id.icon_device_active)
        assertEquals(View.GONE, speakerCheck.visibility)

        assertTrue(speakerRow.performClick())
        assertNotNull(selected)
        assertSame(speakerDevice, selected)
    }

    @Test
    fun syncDevicesBeforeCall_updatesCurrentStateWithoutStealingSessionOwnership() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val manager = AudioRoutingManager.getInstance(context)
        manager.syncDevicesBeforeCall(true)
        assertNotNull(manager.state)
        assertEquals(false, manager.state.isSwitching)
        // Must not fail or steal ownership when ending a non-matching session id
        manager.stopCallSession("non_matching_session")
        assertNotNull(manager.state)
    }
}
