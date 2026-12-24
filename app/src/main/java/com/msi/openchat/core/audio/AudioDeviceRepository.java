package com.msi.openchat.core.audio;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Authoritative communication audio device discovery layer.
 *
 * On Android 12 (API 31) and newer, strictly inspects
 * {@link AudioManager#getAvailableCommunicationDevices()} so only genuinely usable VoIP
 * communication routes (SCO, BLE Headset, Wired Headset/Headphones, USB Headset, Speaker, Earpiece)
 * are surfaced — paired A2DP-only Bluetooth audio devices are NOT mistakenly treated as call audio.
 *
 * On Android 7.1–11 (API 25–30), provides a clean compatibility mapping using
 * {@link AudioManager#getDevices(int)} with deterministic synthetic IDs.
 */
public class AudioDeviceRepository {
    private static final String TAG = "AudioDeviceRepo";

    // Deterministic synthetic IDs for legacy API < 31 device entries.
    public static final int LEGACY_ID_BLUETOOTH = -1001;
    public static final int LEGACY_ID_WIRED_HEADSET = -1002;
    public static final int LEGACY_ID_USB_HEADSET = -1003;
    public static final int LEGACY_ID_SPEAKER = -1004;
    public static final int LEGACY_ID_EARPIECE = -1005;

    private final Context appContext;
    @Nullable
    private final AudioManager audioManager;

    public AudioDeviceRepository(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.audioManager = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
    }

    @Nullable
    public AudioManager getAudioManager() {
        return audioManager;
    }

    public static boolean hasBluetoothConnectPermission(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    @NonNull
    public static AudioRouteType mapAndroidDeviceType(int type) {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
            return AudioRouteType.BLUETOOTH;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            return AudioRouteType.BLUETOOTH;
        }
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
            return AudioRouteType.WIRED_HEADSET;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET) {
            return AudioRouteType.USB_HEADSET;
        }
        if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
            return AudioRouteType.SPEAKER;
        }
        if (type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
            return AudioRouteType.EARPIECE;
        }
        return AudioRouteType.OTHER;
    }

    public static boolean isSupportedCommunicationType(int type) {
        return mapAndroidDeviceType(type) != AudioRouteType.OTHER;
    }

    public static boolean isBluetoothInputType(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET);
    }

    public static boolean isWiredInputType(int type) {
        return type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET);
    }

    @NonNull
    public List<AudioDeviceInfo> getAvailableCommunicationDeviceInfos() {
        AudioManager am = audioManager;
        if (am == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Collections.emptyList();
        }
        try {
            List<AudioDeviceInfo> raw = am.getAvailableCommunicationDevices();
            boolean allowBt = hasBluetoothConnectPermission(appContext);
            List<AudioDeviceInfo> filtered = new ArrayList<>();
            for (AudioDeviceInfo info : raw) {
                if (info == null) continue;
                int type = info.getType();
                AudioRouteType routeType = mapAndroidDeviceType(type);
                if (routeType == AudioRouteType.OTHER) continue;
                if (routeType == AudioRouteType.BLUETOOTH && !allowBt) continue;
                filtered.add(info);
            }
            return filtered;
        } catch (SecurityException se) {
            Log.w(TAG, "SecurityException querying communication devices: " + se.getMessage());
            return Collections.emptyList();
        } catch (Throwable t) {
            Log.w(TAG, "Error querying communication devices: " + t.getMessage());
            return Collections.emptyList();
        }
    }

    @Nullable
    public AudioDeviceInfo findCommunicationDeviceById(int deviceId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;
        for (AudioDeviceInfo info : getAvailableCommunicationDeviceInfos()) {
            if (info.getId() == deviceId) {
                return info;
            }
        }
        return null;
    }

    @Nullable
    public AudioDeviceInfo findCommunicationDeviceByType(int deviceType) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;
        for (AudioDeviceInfo info : getAvailableCommunicationDeviceInfos()) {
            if (info.getType() == deviceType) {
                return info;
            }
        }
        return null;
    }

    @Nullable
    public AudioDeviceInfo findCommunicationDeviceByRouteType(@NonNull AudioRouteType routeType) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;
        AudioDeviceInfo preferred = null;
        for (AudioDeviceInfo info : getAvailableCommunicationDeviceInfos()) {
            if (mapAndroidDeviceType(info.getType()) == routeType) {
                if (preferred == null) {
                    preferred = info;
                } else if (routeType == AudioRouteType.BLUETOOTH
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && info.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    // Prefer BLE Audio headset when both BLE and SCO profiles are exposed.
                    preferred = info;
                } else if (routeType == AudioRouteType.WIRED_HEADSET
                        && info.getType() == AudioDeviceInfo.TYPE_WIRED_HEADSET) {
                    // Prefer headset with microphone over headphones-only.
                    preferred = info;
                }
            }
        }
        return preferred;
    }

    @SuppressLint("NewApi")
    @Nullable
    public AudioDeviceModel getCurrentCommunicationDeviceModel() {
        AudioManager am = audioManager;
        if (am == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;
        try {
            AudioDeviceInfo current = am.getCommunicationDevice();
            if (current == null) return null;
            AudioRouteType routeType = mapAndroidDeviceType(current.getType());
            if (routeType == AudioRouteType.OTHER) return null;
            if (routeType == AudioRouteType.BLUETOOTH && !hasBluetoothConnectPermission(appContext)) {
                return null;
            }
            return toModel(current, true);
        } catch (Throwable t) {
            Log.w(TAG, "Error reading current communication device: " + t.getMessage());
            return null;
        }
    }

    @NonNull
    public List<AudioDeviceModel> queryAvailableDeviceModels(int activeDeviceId, @NonNull AudioRouteType activeRouteType) {
        Map<Integer, AudioDeviceModel> unique = new LinkedHashMap<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            List<AudioDeviceInfo> infos = getAvailableCommunicationDeviceInfos();
            for (AudioDeviceInfo info : infos) {
                boolean isActive = (activeDeviceId != 0 && info.getId() == activeDeviceId)
                        || (activeDeviceId == 0 && mapAndroidDeviceType(info.getType()) == activeRouteType);
                unique.put(info.getId(), toModel(info, isActive));
            }
        }

        if (unique.isEmpty()) {
            // Legacy API 25-30 (or Robolectric/empty API 31 fallback)
            for (AudioDeviceModel legacy : queryLegacyDeviceModels(activeDeviceId, activeRouteType)) {
                unique.put(legacy.getId(), legacy);
            }
        }

        List<AudioDeviceModel> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparingInt(d -> uiSortOrder(d.getRouteType())));
        return sorted;
    }

    @SuppressWarnings("deprecation")
    @NonNull
    private List<AudioDeviceModel> queryLegacyDeviceModels(int activeDeviceId, @NonNull AudioRouteType activeRouteType) {
        List<AudioDeviceModel> list = new ArrayList<>();
        AudioManager am = audioManager;
        if (am == null) {
            list.add(buildFallbackModel(LEGACY_ID_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioRouteType.EARPIECE, activeDeviceId, activeRouteType));
            list.add(buildFallbackModel(LEGACY_ID_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioRouteType.SPEAKER, activeDeviceId, activeRouteType));
            return list;
        }

        boolean allowBt = hasBluetoothConnectPermission(appContext);
        boolean hasBt = false;
        String btName = null;
        boolean hasWired = false;
        boolean hasWiredMic = false;
        String wiredName = null;
        boolean hasUsb = false;
        String usbName = null;
        boolean hasEarpiece = false;

        try {
            AudioDeviceInfo[] outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            for (AudioDeviceInfo dev : outputs) {
                int t = dev.getType();
                String name = safeProductName(dev);
                if (allowBt && (t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t == AudioDeviceInfo.TYPE_BLE_HEADSET))) {
                    hasBt = true;
                    if (btName == null && name != null) btName = name;
                } else if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
                    hasWired = true;
                    if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET) hasWiredMic = true;
                    if (wiredName == null && name != null) wiredName = name;
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && t == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    hasUsb = true;
                    if (usbName == null && name != null) usbName = name;
                } else if (t == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    hasEarpiece = true;
                }
            }
            if (allowBt && !hasBt && am.isBluetoothScoOn()) {
                hasBt = true;
            }
            if (!hasWired && am.isWiredHeadsetOn()) {
                hasWired = true;
            }
            if (outputs.length == 0) {
                hasEarpiece = true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Legacy device scan warning: " + t.getMessage());
            hasEarpiece = true;
        }

        if (hasBt) {
            String title = btName != null ? btName : appContext.getString(R.string.call_bluetooth);
            String sub = appContext.getString(R.string.call_audio_bt_subtitle);
            boolean active = activeDeviceId == LEGACY_ID_BLUETOOTH || (activeDeviceId == 0 && activeRouteType == AudioRouteType.BLUETOOTH);
            list.add(new AudioDeviceModel(LEGACY_ID_BLUETOOTH, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioRouteType.BLUETOOTH, title, sub, active));
        }
        if (hasWired) {
            int wiredType = hasWiredMic ? AudioDeviceInfo.TYPE_WIRED_HEADSET : AudioDeviceInfo.TYPE_WIRED_HEADPHONES;
            String title = wiredName != null ? wiredName : appContext.getString(R.string.call_headset);
            String sub = appContext.getString(R.string.call_audio_wired_subtitle);
            boolean active = activeDeviceId == LEGACY_ID_WIRED_HEADSET || (activeDeviceId == 0 && activeRouteType == AudioRouteType.WIRED_HEADSET);
            list.add(new AudioDeviceModel(LEGACY_ID_WIRED_HEADSET, wiredType, AudioRouteType.WIRED_HEADSET, title, sub, active));
        }
        if (hasUsb) {
            int usbType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? AudioDeviceInfo.TYPE_USB_HEADSET
                    : AudioDeviceInfo.TYPE_WIRED_HEADSET;
            String title = usbName != null ? usbName : appContext.getString(R.string.call_usb_headset);
            String sub = appContext.getString(R.string.call_audio_usb_subtitle);
            boolean active = activeDeviceId == LEGACY_ID_USB_HEADSET || (activeDeviceId == 0 && activeRouteType == AudioRouteType.USB_HEADSET);
            list.add(new AudioDeviceModel(LEGACY_ID_USB_HEADSET, usbType, AudioRouteType.USB_HEADSET, title, sub, active));
        }
        if (hasEarpiece) {
            list.add(buildFallbackModel(LEGACY_ID_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioRouteType.EARPIECE, activeDeviceId, activeRouteType));
        }
        list.add(buildFallbackModel(LEGACY_ID_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioRouteType.SPEAKER, activeDeviceId, activeRouteType));
        return list;
    }

    @NonNull
    public AudioDeviceModel toModel(@NonNull AudioDeviceInfo info, boolean isActive) {
        int type = info.getType();
        AudioRouteType routeType = mapAndroidDeviceType(type);
        String productName = safeProductName(info);
        String displayName;
        String subtitle;

        switch (routeType) {
            case BLUETOOTH:
                boolean isBle = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && type == AudioDeviceInfo.TYPE_BLE_HEADSET;
                displayName = productName != null ? productName : appContext.getString(R.string.call_bluetooth);
                subtitle = appContext.getString(isBle ? R.string.call_audio_ble_subtitle : R.string.call_audio_bt_subtitle);
                break;
            case WIRED_HEADSET:
                displayName = productName != null ? productName : appContext.getString(R.string.call_headset);
                subtitle = appContext.getString(R.string.call_audio_wired_subtitle);
                break;
            case USB_HEADSET:
                displayName = productName != null ? productName : appContext.getString(R.string.call_usb_headset);
                subtitle = appContext.getString(R.string.call_audio_usb_subtitle);
                break;
            case SPEAKER:
                displayName = appContext.getString(R.string.call_speaker);
                subtitle = appContext.getString(R.string.call_audio_speaker_subtitle);
                break;
            case EARPIECE:
            default:
                displayName = appContext.getString(R.string.call_earpiece);
                subtitle = appContext.getString(R.string.call_audio_earpiece_subtitle);
                break;
        }
        return new AudioDeviceModel(info.getId(), type, routeType, displayName, subtitle, isActive);
    }

    @Nullable
    public AudioDeviceInfo resolvePreferredInputDevice() {
        AudioManager am = audioManager;
        if (am == null) return null;
        try {
            AudioDeviceInfo[] inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS);
            boolean allowBt = hasBluetoothConnectPermission(appContext);
            AudioDeviceInfo wiredMic = null;
            AudioDeviceInfo btMic = null;
            for (AudioDeviceInfo dev : inputs) {
                int type = dev.getType();
                if (allowBt && isBluetoothInputType(type) && btMic == null) {
                    btMic = dev;
                } else if (isWiredInputType(type) && wiredMic == null) {
                    wiredMic = dev;
                }
            }
            if (wiredMic != null) return wiredMic;
            return btMic;
        } catch (Throwable t) {
            return null;
        }
    }

    private AudioDeviceModel buildFallbackModel(
            int id,
            int type,
            @NonNull AudioRouteType routeType,
            int activeDeviceId,
            @NonNull AudioRouteType activeRouteType
    ) {
        String title = routeType == AudioRouteType.SPEAKER
                ? appContext.getString(R.string.call_speaker)
                : appContext.getString(R.string.call_earpiece);
        String subtitle = routeType == AudioRouteType.SPEAKER
                ? appContext.getString(R.string.call_audio_speaker_subtitle)
                : appContext.getString(R.string.call_audio_earpiece_subtitle);
        boolean active = activeDeviceId == id || (activeDeviceId == 0 && activeRouteType == routeType);
        return new AudioDeviceModel(id, type, routeType, title, subtitle, active);
    }

    @Nullable
    private String safeProductName(@NonNull AudioDeviceInfo dev) {
        try {
            CharSequence raw = dev.getProductName();
            if (raw == null) return null;
            String trimmed = raw.toString().trim();
            if (TextUtils.isEmpty(trimmed)) return null;
            // Ignore generic OEM placeholders like "built-in" or model codes for internal routes
            String lower = trimmed.toLowerCase();
            if (lower.equals("unknown") || lower.equals("built-in")) return null;
            return trimmed;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int uiSortOrder(@NonNull AudioRouteType type) {
        switch (type) {
            case BLUETOOTH:
                return 0;
            case WIRED_HEADSET:
                return 1;
            case USB_HEADSET:
                return 2;
            case SPEAKER:
                return 3;
            case EARPIECE:
                return 4;
            case OTHER:
            default:
                return 5;
        }
    }
}
