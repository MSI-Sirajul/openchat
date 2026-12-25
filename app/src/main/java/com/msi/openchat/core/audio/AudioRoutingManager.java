package com.msi.openchat.core.audio;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Centralized singleton Audio Routing Manager shared by Audio Calls, Video Calls,
 * Call Services, and the Audio Output Selector UI.
 *
 * Guarantees ONE authoritative audio route controller per active call session:
 * - On Android 12+ (API 31+): strictly uses {@link AudioManager#getAvailableCommunicationDevices()},
 *   {@link AudioManager#setCommunicationDevice(AudioDeviceInfo)}, and
 *   {@link AudioManager.OnCommunicationDeviceChangedListener}. Active UI route icons only update
 *   once Android confirms the actual route change via callback (or safe timeout check).
 * - On Android 7.1–11 (API 25–30): cleanly handles legacy SCO / wired / speaker routing.
 * - Priority policy:
 *   1. New external headset connected mid-call -> auto-switch (Wired > USB > Bluetooth).
 *   2. User manual selection -> preserved until a NEW device connects or call ends.
 *   3. Disconnected active headset -> clean deterministic fallback (Wired > USB > Bluetooth > default).
 * - Full resource cleanup on call end ({@code clearCommunicationDevice()}, mode restore, listener removal).
 */
public class AudioRoutingManager {
    private static final String TAG = "AudioRoutingManager";
    private static final long ROUTE_CONFIRM_TIMEOUT_MS = 900L;

    private static volatile AudioRoutingManager instance;

    private final Context appContext;
    private final AudioDeviceRepository repository;
    @Nullable
    private final AudioManager audioManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<AudioRouteListener> listeners = new CopyOnWriteArraySet<>();
    private final MutableLiveData<AudioRouteState> stateLiveData =
            new MutableLiveData<>(AudioRouteState.defaultState(false));

    private volatile AudioRouteState currentState = AudioRouteState.defaultState(false);

    @Nullable
    private String activeSessionId = null;
    private boolean isMonitoring = false;
    private boolean defaultToSpeaker = false;
    private int savedAudioMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerOn = false;
    @Nullable
    private AudioFocusRequest audioFocusRequest = null;

    // Tracks manual selection & known external device IDs so manual choices are respected.
    @Nullable
    private Integer manualDeviceId = null;
    @Nullable
    private AudioRouteType manualRouteType = null;
    private Set<Integer> knownExternalDeviceIds = new HashSet<>();
    private int confirmedActiveDeviceId = 0;
    @NonNull
    private AudioRouteType confirmedActiveRoute = AudioRouteType.EARPIECE;
    @Nullable
    private AudioRouteType pendingRoute = null;
    private int pendingDeviceId = 0;
    private boolean scoActive = false;

    private boolean deviceCallbackRegistered = false;
    private boolean commListenerRegistered = false;
    private boolean legacyReceiverRegistered = false;

    private final Runnable confirmTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isMonitoring || pendingRoute == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AudioDeviceModel actual = repository.getCurrentCommunicationDeviceModel();
                if (actual != null) {
                    confirmedActiveDeviceId = actual.getId();
                    confirmedActiveRoute = actual.getRouteType();
                } else {
                    Log.w(TAG, "Timed out awaiting communication device confirmation for " + pendingRoute);
                }
            }
            pendingRoute = null;
            pendingDeviceId = 0;
            publishCurrentState(false);
        }
    };

    private final AudioDeviceCallback audioDeviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            if (!isMonitoring) return;
            mainHandler.post(() -> handleDeviceTopologyChanged("added"));
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            if (!isMonitoring) return;
            mainHandler.post(() -> handleDeviceTopologyChanged("removed"));
        }
    };

    @Nullable
    private final Object commDeviceChangedListener;

    private final BroadcastReceiver legacyRouteReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isMonitoring || intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_HEADSET_PLUG.equals(action)) {
                mainHandler.post(() -> handleDeviceTopologyChanged("headset_plug"));
            } else if (AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED.equals(action)) {
                int state = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_ERROR
                );
                scoActive = (state == AudioManager.SCO_AUDIO_STATE_CONNECTED);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    mainHandler.post(() -> {
                        if (scoActive) {
                            confirmedActiveDeviceId = AudioDeviceRepository.LEGACY_ID_BLUETOOTH;
                            confirmedActiveRoute = AudioRouteType.BLUETOOTH;
                            pendingRoute = null;
                            pendingDeviceId = 0;
                        } else if (confirmedActiveRoute == AudioRouteType.BLUETOOTH) {
                            handleDeviceTopologyChanged("sco_disconnected");
                            return;
                        }
                        publishCurrentState(false);
                    });
                }
            }
        }
    };

    public static AudioRoutingManager getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (AudioRoutingManager.class) {
                if (instance == null) {
                    instance = new AudioRoutingManager(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    public AudioRoutingManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.repository = new AudioDeviceRepository(this.appContext);
        this.audioManager = repository.getAudioManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            this.commDeviceChangedListener = createCommunicationDeviceListenerApi31();
        } else {
            this.commDeviceChangedListener = null;
        }
    }

    @SuppressLint("NewApi")
    private AudioManager.OnCommunicationDeviceChangedListener createCommunicationDeviceListenerApi31() {
        return device -> {
            if (!isMonitoring) return;
            mainHandler.removeCallbacks(confirmTimeoutRunnable);
            if (device != null) {
                AudioRouteType mapped = AudioDeviceRepository.mapAndroidDeviceType(device.getType());
                if (mapped != AudioRouteType.OTHER) {
                    confirmedActiveDeviceId = device.getId();
                    confirmedActiveRoute = mapped;
                    Log.i(TAG, "OS confirmed communication device: " + mapped + " (id=" + device.getId() + ", name=" + device.getProductName() + ")");
                }
            }
            pendingRoute = null;
            pendingDeviceId = 0;
            publishCurrentState(false);
        };
    }

    @NonNull
    public AudioRouteState getState() {
        return currentState;
    }

    @NonNull
    public LiveData<AudioRouteState> getStateLiveData() {
        return stateLiveData;
    }

    public boolean isMonitoring() {
        return isMonitoring;
    }

    public void addListener(@NonNull AudioRouteListener listener) {
        listeners.add(listener);
        listener.onAudioRouteStateChanged(currentState);
    }

    public void removeListener(@NonNull AudioRouteListener listener) {
        listeners.remove(listener);
    }

    /**
     * Begins or updates centralized call audio routing for the active Audio or Video call session.
     */
    @SuppressWarnings("deprecation")
    public void startCallSession(@NonNull String sessionId, boolean preferSpeakerDefault) {
        try {
            AudioManager am = audioManager;
            if (am == null) return;

            boolean alreadyOwnedBySame = sessionId.equals(activeSessionId) && isMonitoring;
            activeSessionId = sessionId;
            this.defaultToSpeaker = preferSpeakerDefault;

            if (!isMonitoring) {
                savedAudioMode = am.getMode();
                savedSpeakerOn = am.isSpeakerphoneOn();
                isMonitoring = true;
                manualDeviceId = null;
                manualRouteType = null;
                knownExternalDeviceIds.clear();
                confirmedActiveRoute = preferSpeakerDefault ? AudioRouteType.SPEAKER : AudioRouteType.EARPIECE;
                confirmedActiveDeviceId = 0;
            } else if (!alreadyOwnedBySame) {
                // Transitioned from a previous call session (e.g., audio -> video); reset manual override.
                manualDeviceId = null;
                manualRouteType = null;
            }

            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            requestCallAudioFocus(am);
            registerObservers(am);

            List<AudioDeviceModel> devices = repository.queryAvailableDeviceModels(confirmedActiveDeviceId, confirmedActiveRoute);
            knownExternalDeviceIds = extractExternalDeviceIds(devices);

            AudioDeviceModel initialTarget = resolveInitialDevice(devices, preferSpeakerDefault);
            if (initialTarget != null) {
                routeToDeviceInternal(am, initialTarget, false);
            } else {
                publishCurrentState(false);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to start call audio session: " + t.getMessage());
        }
    }

    /**
     * Convenience entry point matching call service lifecycle naming.
     */
    public void startMonitoring(boolean preferSpeakerDefault) {
        startCallSession("default_call_session", preferSpeakerDefault);
    }

    /**
     * Refreshes available devices and resolves routing without overriding an active manual choice.
     */
    public void refreshAvailableDevices() {
        mainHandler.post(() -> handleDeviceTopologyChanged("manual_refresh"));
    }

    /**
     * Synchronizes available audio devices immediately after runtime permissions (e.g.
     * {@code BLUETOOTH_CONNECT}) are granted, before starting or connecting a call.
     * Does NOT take ownership of {@code activeSessionId} so the call service's
     * {@link com.msi.openchat.service.call.AudioSwitchManager} retains sole cleanup ownership.
     */
    public void syncDevicesBeforeCall(boolean preferSpeakerDefault) {
        try {
            if (isMonitoring) {
                mainHandler.post(() -> handleDeviceTopologyChanged("pre_call_sync"));
                return;
            }
            List<AudioDeviceModel> devices = repository.queryAvailableDeviceModels(
                    confirmedActiveDeviceId,
                    confirmedActiveRoute
            );
            AudioDeviceModel target = resolveInitialDevice(devices, preferSpeakerDefault);
            AudioRouteType resolvedRoute = target != null
                    ? target.getRouteType()
                    : (preferSpeakerDefault ? AudioRouteType.SPEAKER : AudioRouteType.EARPIECE);
            int resolvedId = target != null ? target.getId() : 0;

            List<AudioDeviceModel> marked = repository.queryAvailableDeviceModels(resolvedId, resolvedRoute);
            AudioDeviceModel activeDevice = null;
            for (AudioDeviceModel d : marked) {
                if (d.isActive()) {
                    activeDevice = d;
                    break;
                }
            }
            if (activeDevice == null && !marked.isEmpty()) {
                activeDevice = findBestDeviceForRoute(marked, resolvedRoute);
            }
            AudioDeviceInfo preferredMic = repository.resolvePreferredInputDevice();
            boolean hasBtMic = preferredMic != null && AudioDeviceRepository.isBluetoothInputType(preferredMic.getType());
            boolean hasWiredMic = preferredMic != null && AudioDeviceRepository.isWiredInputType(preferredMic.getType());

            confirmedActiveDeviceId = resolvedId;
            confirmedActiveRoute = resolvedRoute;
            emitState(new AudioRouteState(
                    resolvedRoute,
                    activeDevice,
                    marked,
                    false,
                    null,
                    hasBtMic,
                    hasWiredMic
            ));
        } catch (Throwable t) {
            Log.w(TAG, "syncDevicesBeforeCall warning: " + t.getMessage());
        }
    }

    /**
     * Stops monitoring and releases OS communication routing if {@code sessionId} matches the active owner.
     */
    public void stopCallSession(@Nullable String sessionId) {
        if (sessionId != null && activeSessionId != null && !sessionId.equals(activeSessionId)) {
            Log.d(TAG, "Ignoring stopCallSession for non-owner session=" + sessionId + " (active=" + activeSessionId + ")");
            return;
        }
        stopMonitoring();
    }

    /**
     * Stops device listeners, clears API 31+ communication device, stops legacy SCO, restores mode & focus.
     */
    @SuppressWarnings("deprecation")
    public void stopMonitoring() {
        try {
            mainHandler.removeCallbacks(confirmTimeoutRunnable);
            isMonitoring = false;
            activeSessionId = null;
            manualDeviceId = null;
            manualRouteType = null;
            pendingRoute = null;
            pendingDeviceId = 0;
            knownExternalDeviceIds.clear();

            AudioManager am = audioManager;
            if (am != null) {
                unregisterObservers(am);
                stopLegacyBluetoothSco(am);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        am.clearCommunicationDevice();
                    } catch (Throwable t) {
                        Log.w(TAG, "clearCommunicationDevice warning: " + t.getMessage());
                    }
                }
                am.setSpeakerphoneOn(savedSpeakerOn);
                am.setMicrophoneMute(false);
                am.setMode(AudioManager.MODE_NORMAL);
                abandonCallAudioFocus(am);
            }

            confirmedActiveDeviceId = 0;
            confirmedActiveRoute = defaultToSpeaker ? AudioRouteType.SPEAKER : AudioRouteType.EARPIECE;
            emitState(AudioRouteState.defaultState(defaultToSpeaker));
        } catch (Throwable t) {
            Log.w(TAG, "Error stopping audio routing monitor: " + t.getMessage());
        }
    }

    /**
     * Selects a specific available communication device (preferred for Bottom Sheet taps).
     * Returns true if Android accepted the routing request. The active UI state updates
     * after OS callback confirmation.
     */
    public boolean selectAudioDevice(@NonNull AudioDeviceModel target) {
        AudioManager am = audioManager;
        if (am == null) return false;
        manualDeviceId = target.getId();
        manualRouteType = target.getRouteType();
        return routeToDeviceInternal(am, target, true);
    }

    /**
     * Selects a communication route by exact Android {@link AudioDeviceInfo} type constant.
     */
    public boolean selectAudioRoute(int androidDeviceType) {
        AudioManager am = audioManager;
        if (am == null) return false;
        AudioRouteType mapped = AudioDeviceRepository.mapAndroidDeviceType(androidDeviceType);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioDeviceInfo info = repository.findCommunicationDeviceByType(androidDeviceType);
            if (info == null) return false;
            AudioDeviceModel model = repository.toModel(info, false);
            return selectAudioDevice(model);
        }
        return selectAudioRouteType(mapped);
    }

    /**
     * Selects the best available device matching {@link AudioRouteType}.
     */
    public boolean selectAudioRouteType(@NonNull AudioRouteType routeType) {
        List<AudioDeviceModel> devices = repository.queryAvailableDeviceModels(confirmedActiveDeviceId, confirmedActiveRoute);
        AudioDeviceModel target = findBestDeviceForRoute(devices, routeType);
        if (target == null) return false;
        return selectAudioDevice(target);
    }

    /**
     * Deterministic tap-to-cycle helper preserved for backwards compatibility.
     */
    @NonNull
    public AudioRouteType cycleAudioRoute() {
        List<AudioDeviceModel> devices = repository.queryAvailableDeviceModels(confirmedActiveDeviceId, confirmedActiveRoute);
        AudioRouteType next = computeNextRoute(devices, confirmedActiveRoute);
        selectAudioRouteType(next);
        return next;
    }

    public void setMicrophoneMute(boolean muted) {
        try {
            if (audioManager != null) {
                audioManager.setMicrophoneMute(muted);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to set mic mute: " + t.getMessage());
        }
    }

    public boolean isMicrophoneMuted() {
        try {
            return audioManager != null && audioManager.isMicrophoneMute();
        } catch (Throwable t) {
            return false;
        }
    }

    private void handleDeviceTopologyChanged(@NonNull String reason) {
        if (!isMonitoring) return;
        AudioManager am = audioManager;
        if (am == null) return;

        List<AudioDeviceModel> available = repository.queryAvailableDeviceModels(confirmedActiveDeviceId, confirmedActiveRoute);
        Set<Integer> currentExternalIds = extractExternalDeviceIds(available);

        // Detect newly plugged/connected external devices (ID not previously present).
        Set<Integer> newlyConnectedIds = new HashSet<>(currentExternalIds);
        newlyConnectedIds.removeAll(knownExternalDeviceIds);

        AudioDeviceModel target = resolveDeviceAfterChange(
                knownExternalDeviceIds,
                available,
                confirmedActiveDeviceId,
                confirmedActiveRoute,
                manualDeviceId,
                manualRouteType,
                defaultToSpeaker
        );

        if (!newlyConnectedIds.isEmpty()) {
            // New headset connected mid-call -> clear previous manual override so auto-transfer happens.
            manualDeviceId = null;
            manualRouteType = null;
        } else if (manualDeviceId != null && !containsDeviceId(available, manualDeviceId)) {
            manualDeviceId = null;
            manualRouteType = null;
        }

        knownExternalDeviceIds = currentExternalIds;
        Log.i(TAG, "Device topology changed (" + reason + "): count=" + available.size()
                + ", newIds=" + newlyConnectedIds + ", target=" + target);

        if (target != null && (target.getId() != confirmedActiveDeviceId || target.getRouteType() != confirmedActiveRoute)) {
            routeToDeviceInternal(am, target, false);
        } else {
            publishCurrentState(false);
        }
    }

    private boolean routeToDeviceInternal(
            @NonNull AudioManager am,
            @NonNull AudioDeviceModel target,
            boolean isManualRequest
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return routeToDeviceApi31(am, target, isManualRequest);
        }
        return routeToLegacyDevice(am, target);
    }

    @SuppressLint("NewApi")
    private boolean routeToDeviceApi31(
            @NonNull AudioManager am,
            @NonNull AudioDeviceModel target,
            boolean isManualRequest
    ) {
        try {
            if (target.getRouteType() == AudioRouteType.BLUETOOTH
                    && !AudioDeviceRepository.hasBluetoothConnectPermission(appContext)) {
                Log.w(TAG, "BLUETOOTH_CONNECT not granted; cannot route to Bluetooth");
                publishCurrentState(false);
                return false;
            }

            AudioDeviceInfo info = repository.findCommunicationDeviceById(target.getId());
            if (info == null) {
                info = repository.findCommunicationDeviceByType(target.getType());
            }
            if (info == null) {
                Log.w(TAG, "Requested communication device no longer available: " + target);
                publishCurrentState(false);
                return false;
            }

            // If OS already confirmed this exact device, publish immediately.
            AudioDeviceInfo current = am.getCommunicationDevice();
            if (current != null && current.getId() == info.getId()) {
                mainHandler.removeCallbacks(confirmTimeoutRunnable);
                confirmedActiveDeviceId = info.getId();
                confirmedActiveRoute = AudioDeviceRepository.mapAndroidDeviceType(info.getType());
                pendingRoute = null;
                pendingDeviceId = 0;
                publishCurrentState(false);
                return true;
            }

            boolean accepted = am.setCommunicationDevice(info);
            if (accepted) {
                // Do NOT mark active until OnCommunicationDeviceChangedListener confirms!
                pendingRoute = target.getRouteType();
                pendingDeviceId = info.getId();
                mainHandler.removeCallbacks(confirmTimeoutRunnable);
                mainHandler.postDelayed(confirmTimeoutRunnable, ROUTE_CONFIRM_TIMEOUT_MS);
                publishCurrentState(true);
                return true;
            } else {
                Log.w(TAG, "setCommunicationDevice rejected for " + target + " (manual=" + isManualRequest + ")");
                mainHandler.removeCallbacks(confirmTimeoutRunnable);
                pendingRoute = null;
                pendingDeviceId = 0;
                // Keep previous active state intact.
                publishCurrentState(false);
                return false;
            }
        } catch (SecurityException se) {
            Log.w(TAG, "SecurityException in setCommunicationDevice: " + se.getMessage());
            pendingRoute = null;
            pendingDeviceId = 0;
            publishCurrentState(false);
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "Error in setCommunicationDevice: " + t.getMessage());
            pendingRoute = null;
            pendingDeviceId = 0;
            publishCurrentState(false);
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean routeToLegacyDevice(@NonNull AudioManager am, @NonNull AudioDeviceModel target) {
        try {
            AudioRouteType route = target.getRouteType();
            switch (route) {
                case BLUETOOTH:
                    if (!AudioDeviceRepository.hasBluetoothConnectPermission(appContext)) {
                        return false;
                    }
                    am.setSpeakerphoneOn(false);
                    if (!am.isBluetoothScoOn()) {
                        am.setBluetoothScoOn(true);
                        am.startBluetoothSco();
                        scoActive = true;
                        pendingRoute = AudioRouteType.BLUETOOTH;
                        pendingDeviceId = target.getId();
                        mainHandler.removeCallbacks(confirmTimeoutRunnable);
                        mainHandler.postDelayed(confirmTimeoutRunnable, ROUTE_CONFIRM_TIMEOUT_MS);
                        publishCurrentState(true);
                        return true;
                    }
                    break;
                case WIRED_HEADSET:
                case USB_HEADSET:
                    stopLegacyBluetoothSco(am);
                    am.setSpeakerphoneOn(false);
                    break;
                case SPEAKER:
                    stopLegacyBluetoothSco(am);
                    am.setSpeakerphoneOn(true);
                    break;
                case EARPIECE:
                case OTHER:
                default:
                    stopLegacyBluetoothSco(am);
                    am.setSpeakerphoneOn(false);
                    break;
            }
            confirmedActiveDeviceId = target.getId();
            confirmedActiveRoute = route;
            pendingRoute = null;
            pendingDeviceId = 0;
            publishCurrentState(false);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Legacy route switch failed for " + target + ": " + t.getMessage());
            publishCurrentState(false);
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private void stopLegacyBluetoothSco(@NonNull AudioManager am) {
        try {
            if (scoActive || am.isBluetoothScoOn()) {
                am.stopBluetoothSco();
                am.setBluetoothScoOn(false);
                scoActive = false;
            }
        } catch (Throwable ignored) {}
    }

    private void requestCallAudioFocus(@NonNull AudioManager am) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(true)
                        .setOnAudioFocusChangeListener(focusChange -> { /* Keep VoIP stream active */ })
                        .build();
                audioFocusRequest = request;
                am.requestAudioFocus(request);
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
        } catch (Throwable t) {
            Log.w(TAG, "AudioFocus request warning: " + t.getMessage());
        }
    }

    @SuppressWarnings("deprecation")
    private void abandonCallAudioFocus(@NonNull AudioManager am) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest != null) {
                    am.abandonAudioFocusRequest(audioFocusRequest);
                    audioFocusRequest = null;
                }
            } else {
                am.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) {}
    }

    @SuppressLint("NewApi")
    private void registerObservers(@NonNull AudioManager am) {
        if (!deviceCallbackRegistered) {
            try {
                am.registerAudioDeviceCallback(audioDeviceCallback, mainHandler);
                deviceCallbackRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "registerAudioDeviceCallback warning: " + t.getMessage());
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !commListenerRegistered && commDeviceChangedListener != null) {
            try {
                am.addOnCommunicationDeviceChangedListener(
                        appContext.getMainExecutor(),
                        (AudioManager.OnCommunicationDeviceChangedListener) commDeviceChangedListener
                );
                commListenerRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "addOnCommunicationDeviceChangedListener warning: " + t.getMessage());
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !legacyReceiverRegistered) {
            try {
                IntentFilter filter = new IntentFilter();
                filter.addAction(Intent.ACTION_HEADSET_PLUG);
                filter.addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED);
                ContextCompat.registerReceiver(
                        appContext,
                        legacyRouteReceiver,
                        filter,
                        ContextCompat.RECEIVER_NOT_EXPORTED
                );
                legacyReceiverRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "register legacy route receiver warning: " + t.getMessage());
            }
        }
    }

    @SuppressLint("NewApi")
    private void unregisterObservers(@NonNull AudioManager am) {
        if (deviceCallbackRegistered) {
            try {
                am.unregisterAudioDeviceCallback(audioDeviceCallback);
            } catch (Throwable ignored) {}
            deviceCallbackRegistered = false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commListenerRegistered && commDeviceChangedListener != null) {
            try {
                am.removeOnCommunicationDeviceChangedListener(
                        (AudioManager.OnCommunicationDeviceChangedListener) commDeviceChangedListener
                );
            } catch (Throwable ignored) {}
            commListenerRegistered = false;
        }
        if (legacyReceiverRegistered) {
            try {
                appContext.unregisterReceiver(legacyRouteReceiver);
            } catch (Throwable ignored) {}
            legacyReceiverRegistered = false;
        }
    }

    private void publishCurrentState(boolean switching) {
        List<AudioDeviceModel> devices = repository.queryAvailableDeviceModels(confirmedActiveDeviceId, confirmedActiveRoute);
        AudioDeviceModel activeDevice = null;
        for (AudioDeviceModel d : devices) {
            if (d.isActive()) {
                activeDevice = d;
                break;
            }
        }
        if (activeDevice == null && !devices.isEmpty()) {
            activeDevice = findBestDeviceForRoute(devices, confirmedActiveRoute);
        }
        AudioDeviceInfo preferredMic = repository.resolvePreferredInputDevice();
        boolean hasBtMic = preferredMic != null && AudioDeviceRepository.isBluetoothInputType(preferredMic.getType());
        boolean hasWiredMic = preferredMic != null && AudioDeviceRepository.isWiredInputType(preferredMic.getType());

        AudioRouteState nextState = new AudioRouteState(
                confirmedActiveRoute,
                activeDevice,
                devices,
                switching,
                switching ? pendingRoute : null,
                hasBtMic,
                hasWiredMic
        );
        emitState(nextState);
    }

    private void emitState(@NonNull AudioRouteState nextState) {
        currentState = nextState;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stateLiveData.setValue(nextState);
        } else {
            stateLiveData.postValue(nextState);
        }
        for (AudioRouteListener listener : listeners) {
            try {
                listener.onAudioRouteStateChanged(nextState);
            } catch (Throwable t) {
                Log.w(TAG, "Listener error: " + t.getMessage());
            }
        }
    }

    private static Set<Integer> extractExternalDeviceIds(@NonNull List<AudioDeviceModel> devices) {
        Set<Integer> ids = new HashSet<>();
        for (AudioDeviceModel d : devices) {
            if (d.getRouteType().isExternalHeadset()) {
                ids.add(d.getId());
            }
        }
        return ids;
    }

    private static boolean containsDeviceId(@NonNull List<AudioDeviceModel> devices, int id) {
        for (AudioDeviceModel d : devices) {
            if (d.getId() == id) return true;
        }
        return false;
    }

    @Nullable
    public static AudioDeviceModel findBestDeviceForRoute(
            @NonNull List<AudioDeviceModel> devices,
            @NonNull AudioRouteType routeType
    ) {
        for (AudioDeviceModel d : devices) {
            if (d.getRouteType() == routeType) return d;
        }
        return null;
    }

    /**
     * Deterministic initial route priority:
     * Wired Headset > USB Headset > Bluetooth > Default (Speaker for video, Earpiece for audio).
     */
    @Nullable
    public static AudioDeviceModel resolveInitialDevice(
            @NonNull List<AudioDeviceModel> available,
            boolean defaultToSpeaker
    ) {
        if (available.isEmpty()) return null;
        AudioDeviceModel wired = findBestDeviceForRoute(available, AudioRouteType.WIRED_HEADSET);
        if (wired != null) return wired;
        AudioDeviceModel usb = findBestDeviceForRoute(available, AudioRouteType.USB_HEADSET);
        if (usb != null) return usb;
        AudioDeviceModel bt = findBestDeviceForRoute(available, AudioRouteType.BLUETOOTH);
        if (bt != null) return bt;
        if (defaultToSpeaker) {
            AudioDeviceModel spk = findBestDeviceForRoute(available, AudioRouteType.SPEAKER);
            if (spk != null) return spk;
        }
        AudioDeviceModel ear = findBestDeviceForRoute(available, AudioRouteType.EARPIECE);
        if (ear != null) return ear;
        return available.get(0);
    }

    /**
     * Pure hot-plug & manual-override resolution logic:
     * 1. Newly connected external headset auto-switches (Wired > USB > Bluetooth).
     * 2. Active manual selection is respected as long as that device remains available.
     * 3. Currently active device stays active if still available.
     * 4. Otherwise falls back deterministically (Wired > USB > Bluetooth > default).
     */
    @Nullable
    public static AudioDeviceModel resolveDeviceAfterChange(
            @NonNull Set<Integer> previousExternalIds,
            @NonNull List<AudioDeviceModel> available,
            int currentDeviceId,
            @NonNull AudioRouteType currentRoute,
            @Nullable Integer manualDeviceId,
            @Nullable AudioRouteType manualRouteType,
            boolean defaultToSpeaker
    ) {
        if (available.isEmpty()) return null;

        AudioDeviceModel newWired = null;
        AudioDeviceModel newUsb = null;
        AudioDeviceModel newBt = null;
        for (AudioDeviceModel d : available) {
            if (!d.getRouteType().isExternalHeadset()) continue;
            if (!previousExternalIds.contains(d.getId())) {
                if (d.getRouteType() == AudioRouteType.WIRED_HEADSET && newWired == null) {
                    newWired = d;
                } else if (d.getRouteType() == AudioRouteType.USB_HEADSET && newUsb == null) {
                    newUsb = d;
                } else if (d.getRouteType() == AudioRouteType.BLUETOOTH && newBt == null) {
                    newBt = d;
                }
            }
        }
        if (newWired != null) return newWired;
        if (newUsb != null) return newUsb;
        if (newBt != null) return newBt;

        if (manualDeviceId != null) {
            for (AudioDeviceModel d : available) {
                if (d.getId() == manualDeviceId) return d;
            }
        }
        if (manualRouteType != null) {
            AudioDeviceModel matchedManual = findBestDeviceForRoute(available, manualRouteType);
            if (matchedManual != null) return matchedManual;
        }
        for (AudioDeviceModel d : available) {
            if (d.getId() == currentDeviceId) return d;
        }
        AudioDeviceModel matchedCurrent = findBestDeviceForRoute(available, currentRoute);
        if (matchedCurrent != null) return matchedCurrent;

        return resolveInitialDevice(available, defaultToSpeaker);
    }

    @NonNull
    public static AudioRouteType computeNextRoute(
            @NonNull List<AudioDeviceModel> available,
            @NonNull AudioRouteType currentRoute
    ) {
        AudioRouteType[] order = new AudioRouteType[]{
                AudioRouteType.BLUETOOTH,
                AudioRouteType.WIRED_HEADSET,
                AudioRouteType.USB_HEADSET,
                AudioRouteType.SPEAKER,
                AudioRouteType.EARPIECE
        };
        List<AudioRouteType> present = new java.util.ArrayList<>();
        for (AudioRouteType type : order) {
            if (findBestDeviceForRoute(available, type) != null) {
                present.add(type);
            }
        }
        if (present.isEmpty()) return AudioRouteType.SPEAKER;
        int idx = present.indexOf(currentRoute);
        return idx == -1 ? present.get(0) : present.get((idx + 1) % present.size());
    }
}
