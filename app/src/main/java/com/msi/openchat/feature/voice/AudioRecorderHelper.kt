package com.msi.openchat.feature.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class AudioRecorderHelper(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
) {
    enum class RecordingState {
        IDLE,
        RECORDING_HOLD,
        RECORDING_LOCKED
    }

    private var mediaRecorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var timerJob: Job? = null
    private var amplitudeJob: Job? = null
    private var startedAtMs: Long = 0L

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingState = MutableStateFlow(RecordingState.IDLE)
    val recordingState: StateFlow<RecordingState> = _recordingState.asStateFlow()

    private val _recordingDurationSeconds = MutableStateFlow(0)
    val recordingDurationSeconds: StateFlow<Int> = _recordingDurationSeconds.asStateFlow()

    private val _amplitudeFlow = MutableStateFlow(0f)
    val amplitudeFlow: StateFlow<Float> = _amplitudeFlow.asStateFlow()

    @JvmOverloads
    fun startRecording(initialState: RecordingState = RecordingState.RECORDING_HOLD): Boolean {
        if (mediaRecorder != null || _isRecording.value) {
            stopRecording(discard = true)
        }
        return try {
            val file = File(context.cacheDir, "record_${System.currentTimeMillis()}.m4a")
            outputFile = file

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }

            mediaRecorder = recorder
            startedAtMs = System.currentTimeMillis()
            _isRecording.value = true
            _recordingState.value = if (initialState == RecordingState.IDLE) {
                RecordingState.RECORDING_HOLD
            } else {
                initialState
            }
            _recordingDurationSeconds.value = 0
            _amplitudeFlow.value = 0f

            timerJob?.cancel()
            timerJob = scope.launch {
                while (isActive && _isRecording.value) {
                    delay(1000)
                    _recordingDurationSeconds.value += 1
                }
            }

            amplitudeJob?.cancel()
            var smoothed = 0f
            amplitudeJob = scope.launch {
                while (isActive && _isRecording.value) {
                    val raw = try {
                        mediaRecorder?.maxAmplitude ?: 0
                    } catch (_: Exception) {
                        0
                    }
                    val norm = (raw / 18000f).coerceIn(0f, 1f)
                    smoothed = smoothed * 0.35f + norm * 0.65f
                    _amplitudeFlow.value = smoothed
                    delay(AMPLITUDE_SAMPLE_INTERVAL_MS)
                }
            }
            true
        } catch (e: Exception) {
            Log.e("AudioRecorderHelper", "Failed to start recording: ${e.message}")
            stopRecording(discard = true)
            false
        }
    }

    fun lockRecording() {
        if (_recordingState.value == RecordingState.RECORDING_HOLD) {
            _recordingState.value = RecordingState.RECORDING_LOCKED
        }
    }

    fun getElapsedMs(): Long {
        return if (_isRecording.value && startedAtMs > 0L) {
            (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        } else {
            0L
        }
    }

    fun stopRecording(discard: Boolean = false): File? {
        timerJob?.cancel()
        timerJob = null
        amplitudeJob?.cancel()
        amplitudeJob = null
        _isRecording.value = false
        _recordingState.value = RecordingState.IDLE
        _amplitudeFlow.value = 0f
        startedAtMs = 0L

        try {
            mediaRecorder?.apply {
                stop()
                release()
            }
        } catch (e: Exception) {
            Log.e("AudioRecorderHelper", "Error stopping recorder: ${e.message}")
        } finally {
            mediaRecorder = null
        }

        if (discard) {
            outputFile?.delete()
            outputFile = null
            _recordingDurationSeconds.value = 0
            return null
        }

        val result = outputFile
        outputFile = null
        return result
    }

    companion object {
        const val AMPLITUDE_SAMPLE_INTERVAL_MS = 50L
    }
}
