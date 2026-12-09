package com.msi.openchat.feature.voice

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.widget.Toast
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.media.PersistableUriManager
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

class AudioPlayerHelper(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
) {
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var activeTempAudioFile: File? = null

    private val _currentlyPlayingId = MutableStateFlow<String?>(null)
    val currentlyPlayingId: StateFlow<String?> = _currentlyPlayingId.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    fun playAudio(messageId: String, audioUrl: String, onCompletion: () -> Unit = {}) {
        stopAudio()

        try {
            val player = MediaPlayer()
            mediaPlayer = player

            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            player.setOnPreparedListener { mp ->
                mp.start()
                _currentlyPlayingId.value = messageId
                val duration = mp.duration.toFloat()

                progressJob?.cancel()
                progressJob = scope.launch {
                    while (isActive && mp.isPlaying) {
                        val current = mp.currentPosition.toFloat()
                        _playbackProgress.value = if (duration > 0f) (current / duration).coerceIn(0f, 1f) else 0f
                        delay(100)
                    }
                }
            }
            player.setOnCompletionListener {
                stopAudio()
                onCompletion()
            }
            player.setOnErrorListener { _, what, extra ->
                Log.e("AudioPlayerHelper", "Playback error: $what, $extra")
                stopAudio()
                true
            }

            when {
                audioUrl.startsWith("content://") -> {
                    val uri = Uri.parse(audioUrl)
                    val ctx = ServiceLocator.context
                    if (!PersistableUriManager.isUriAccessible(ctx, uri)) {
                        Toast.makeText(
                            ctx,
                            ctx.getString(R.string.chat_audio_device_inaccessible),
                            Toast.LENGTH_SHORT
                        ).show()
                        stopAudio()
                        return
                    }
                    player.setDataSource(ctx, uri)
                }
                audioUrl.startsWith("data:") -> {
                    val base64Data = audioUrl.substringAfter("base64,")
                    val decodedBytes = Base64.decode(base64Data, Base64.DEFAULT)
                    val cacheDir = ServiceLocator.contextOrNull()?.cacheDir
                    val tempAudioFile = File.createTempFile("voice_note_", ".m4a", cacheDir)
                    activeTempAudioFile = tempAudioFile
                    tempAudioFile.writeBytes(decodedBytes)
                    player.setDataSource(tempAudioFile.absolutePath)
                }
                audioUrl.startsWith("file://") -> {
                    player.setDataSource(audioUrl.removePrefix("file://"))
                }
                else -> {
                    player.setDataSource(audioUrl)
                }
            }
            player.prepareAsync()
        } catch (e: Exception) {
            Log.e("AudioPlayerHelper", "Failed to play audio: ${e.message}")
            stopAudio()
        }
    }

    fun stopAudio() {
        progressJob?.cancel()
        progressJob = null
        _currentlyPlayingId.value = null
        _playbackProgress.value = 0f
        try {
            mediaPlayer?.apply {
                if (isPlaying) stop()
                release()
            }
        } catch (_: Exception) {}
        mediaPlayer = null
        try {
            activeTempAudioFile?.delete()
        } catch (_: Exception) {}
        activeTempAudioFile = null
    }
}
