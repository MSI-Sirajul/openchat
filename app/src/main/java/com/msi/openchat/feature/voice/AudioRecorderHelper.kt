package com.msi.openchat.feature.voice

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Reactive Kotlin bridge over the single native Java [VoiceRecordingManager] engine.
 * Preserves existing [ServiceLocator], [ChatViewModel], and test contracts with zero
 * duplicate [android.media.MediaRecorder] or [android.media.MediaPlayer] instances.
 */
class AudioRecorderHelper(
    private val context: Context,
    @Suppress("UNUSED_PARAMETER")
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
) {
    enum class RecordingState {
        IDLE,
        RECORDING_HOLD,
        RECORDING_LOCKED,
        RECORDING_PAUSED
    }

    val manager: VoiceRecordingManager = VoiceRecordingManager(context)

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingState = MutableStateFlow(RecordingState.IDLE)
    val recordingState: StateFlow<RecordingState> = _recordingState.asStateFlow()

    private val _recorderState = MutableStateFlow(VoiceRecordingManager.State.IDLE)
    val recorderState: StateFlow<VoiceRecordingManager.State> = _recorderState.asStateFlow()

    private val _recordingDurationSeconds = MutableStateFlow(0)
    val recordingDurationSeconds: StateFlow<Int> = _recordingDurationSeconds.asStateFlow()

    private val _recordingElapsedMs = MutableStateFlow(0L)
    val recordingElapsedMs: StateFlow<Long> = _recordingElapsedMs.asStateFlow()

    private val _amplitudeFlow = MutableStateFlow(0f)
    val amplitudeFlow: StateFlow<Float> = _amplitudeFlow.asStateFlow()

    private val _waveformSamples = MutableStateFlow<List<Float>>(emptyList())
    val waveformSamples: StateFlow<List<Float>> = _waveformSamples.asStateFlow()

    private val _isPreviewPlaying = MutableStateFlow(false)
    val isPreviewPlaying: StateFlow<Boolean> = _isPreviewPlaying.asStateFlow()

    private val _previewProgress = MutableStateFlow(0f)
    val previewProgress: StateFlow<Float> = _previewProgress.asStateFlow()

    private val _previewPositionMs = MutableStateFlow(0L)
    val previewPositionMs: StateFlow<Long> = _previewPositionMs.asStateFlow()

    private val _previewPlaybackSpeed = MutableStateFlow(1.0f)
    val previewPlaybackSpeed: StateFlow<Float> = _previewPlaybackSpeed.asStateFlow()

    private val _recordingError = MutableStateFlow<String?>(null)
    val recordingError: StateFlow<String?> = _recordingError.asStateFlow()

    private var preferredActiveState: RecordingState = RecordingState.RECORDING_LOCKED

    init {
        manager.setListener(object : VoiceRecordingManager.Listener {
            override fun onStateChanged(state: VoiceRecordingManager.State) {
                _recorderState.value = state
                when (state) {
                    VoiceRecordingManager.State.IDLE -> {
                        _isRecording.value = false
                        _recordingState.value = RecordingState.IDLE
                        _amplitudeFlow.value = 0f
                        _isPreviewPlaying.value = false
                        _previewProgress.value = 0f
                        _previewPositionMs.value = 0L
                        _recordingElapsedMs.value = 0L
                        _recordingDurationSeconds.value = 0
                        _waveformSamples.value = emptyList()
                    }
                    VoiceRecordingManager.State.RECORDING -> {
                        _isRecording.value = true
                        _recordingState.value = preferredActiveState
                    }
                    VoiceRecordingManager.State.PAUSED -> {
                        _isRecording.value = false
                        _recordingState.value = RecordingState.RECORDING_PAUSED
                        _amplitudeFlow.value = 0f
                    }
                }
            }

            override fun onAmplitudeSample(normalizedAmplitude: Float, waveformSnapshot: FloatArray) {
                _amplitudeFlow.value = normalizedAmplitude
                _waveformSamples.value = waveformSnapshot.toList()
            }

            override fun onDurationUpdated(elapsedMs: Long, elapsedSeconds: Int) {
                _recordingElapsedMs.value = elapsedMs
                _recordingDurationSeconds.value = elapsedSeconds
            }

            override fun onPreviewPlaybackStateChanged(
                isPlaying: Boolean,
                progress: Float,
                positionMs: Long,
                durationMs: Long
            ) {
                _isPreviewPlaying.value = isPlaying
                _previewProgress.value = progress
                _previewPositionMs.value = positionMs
                if (durationMs > _recordingElapsedMs.value && _recorderState.value == VoiceRecordingManager.State.PAUSED) {
                    _recordingElapsedMs.value = durationMs
                }
            }

            override fun onPlaybackSpeedChanged(speed: Float) {
                _previewPlaybackSpeed.value = speed
            }

            override fun onError(message: String) {
                _recordingError.value = message
            }
        })
    }

    @JvmOverloads
    fun startRecording(initialState: RecordingState = RecordingState.RECORDING_LOCKED): Boolean {
        preferredActiveState = if (initialState == RecordingState.IDLE || initialState == RecordingState.RECORDING_PAUSED) {
            RecordingState.RECORDING_LOCKED
        } else {
            initialState
        }
        _recordingError.value = null
        _waveformSamples.value = emptyList()
        _recordingElapsedMs.value = 0L
        _recordingDurationSeconds.value = 0
        _previewProgress.value = 0f
        _previewPositionMs.value = 0L
        _isPreviewPlaying.value = false
        _recorderState.value = VoiceRecordingManager.State.RECORDING
        _recordingState.value = preferredActiveState
        _isRecording.value = true
        manager.startRecording()
        return true
    }

    fun pauseRecording() {
        manager.pauseRecording()
    }

    fun resumeRecording() {
        _recordingError.value = null
        preferredActiveState = RecordingState.RECORDING_LOCKED
        manager.resumeRecording()
    }

    fun togglePreviewPlayback() {
        manager.togglePreviewPlayback()
    }

    fun pausePreviewPlayback() {
        manager.pausePreviewPlayback()
    }

    fun seekPreviewToFraction(fraction: Float) {
        manager.seekPreviewToFraction(fraction)
    }

    fun cyclePreviewSpeed(): Float {
        return manager.cyclePlaybackSpeed()
    }

    fun clearError() {
        _recordingError.value = null
    }

    fun lockRecording() {
        preferredActiveState = RecordingState.RECORDING_LOCKED
        if (_recordingState.value == RecordingState.RECORDING_HOLD) {
            _recordingState.value = RecordingState.RECORDING_LOCKED
        }
    }

    fun hasActiveSession(): Boolean = manager.hasActiveSession() || _recorderState.value != VoiceRecordingManager.State.IDLE

    fun getElapsedMs(): Long = manager.elapsedMs

    fun stopAndFinalize(onStopped: (VoiceRecordingManager.RecordedResult?) -> Unit) {
        manager.stopAndFinalize { result ->
            onStopped(result)
        }
    }

    fun stopRecording(discard: Boolean = false): File? {
        if (discard) {
            manager.cancelAndDiscard()
            return null
        }
        var output: File? = null
        manager.stopAndFinalize { result ->
            output = result?.file
        }
        return output
    }

    companion object {
        const val AMPLITUDE_SAMPLE_INTERVAL_MS = VoiceRecordingManager.AMPLITUDE_SAMPLE_INTERVAL_MS
    }
}
