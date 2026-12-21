package com.msi.openchat.feature.voice

import android.content.BroadcastReceiver
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import android.widget.Toast
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.media.PersistableUriManager
import com.msi.openchat.service.call.AudioSwitchManager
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
    private var noisyReceiver: BroadcastReceiver? = null

    private val _currentlyPlayingId = MutableStateFlow<String?>(null)
    val currentlyPlayingId: StateFlow<String?> = _currentlyPlayingId.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val supportedSpeeds = listOf(1.0f, 1.5f, 2.0f)
    private var pendingSeekFraction: Float? = null

    fun cyclePlaybackSpeed(): Float {
        val current = _playbackSpeed.value
        val currentIndex = supportedSpeeds.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val next = supportedSpeeds[(currentIndex + 1) % supportedSpeeds.size]
        setPlaybackSpeed(next)
        return next
    }

    fun setPlaybackSpeed(speed: Float) {
        val normalized = supportedSpeeds.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f
        _playbackSpeed.value = normalized
        applySpeedToPlayer(mediaPlayer, normalized)
    }

    fun seekToFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val mp = mediaPlayer
        if (mp == null || _currentlyPlayingId.value == null) {
            pendingSeekFraction = clamped
            _playbackProgress.value = clamped
            return
        }
        try {
            val duration = mp.duration
            if (duration > 0) {
                val targetMs = (duration * clamped).toInt().coerceIn(0, duration)
                mp.seekTo(targetMs)
                _playbackProgress.value = clamped
            } else {
                pendingSeekFraction = clamped
            }
        } catch (e: Exception) {
            Log.w("AudioPlayerHelper", "seekToFraction failed: ${e.message}")
        }
    }

    private fun applySpeedToPlayer(player: MediaPlayer?, speed: Float) {
        if (player == null) return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            try {
                val params = player.playbackParams
                params.speed = speed
                player.playbackParams = params
            } catch (e: Exception) {
                Log.w("AudioPlayerHelper", "PlaybackParams speed apply skipped: ${e.message}")
            }
        }
    }

    fun playAudio(messageId: String, audioUrl: String, initialSeekFraction: Float? = null, onCompletion: () -> Unit = {}) {
        stopAudio()
        pendingSeekFraction = initialSeekFraction?.coerceIn(0f, 1f)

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
                applySpeedToPlayer(mp, _playbackSpeed.value)
                ServiceLocator.contextOrNull()?.let { ctx ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        AudioSwitchManager.resolvePreferredOutputDevice(ctx)?.let { dev ->
                            try { mp.setPreferredDevice(dev) } catch (_: Exception) {}
                        }
                    }
                    noisyReceiver = AudioSwitchManager.registerBecomingNoisyReceiver(ctx) {
                        stopAudio()
                    }
                }
                val duration = mp.duration.toFloat()
                pendingSeekFraction?.let { frac ->
                    if (duration > 0f) {
                        mp.seekTo((duration * frac).toInt().coerceIn(0, mp.duration))
                        _playbackProgress.value = frac
                    }
                    pendingSeekFraction = null
                }
                mp.start()
                _currentlyPlayingId.value = messageId

                progressJob?.cancel()
                progressJob = scope.launch {
                    while (isActive && mp.isPlaying) {
                        val current = mp.currentPosition.toFloat()
                        _playbackProgress.value = if (duration > 0f) (current / duration).coerceIn(0f, 1f) else 0f
                        delay(80)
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
        ServiceLocator.contextOrNull()?.let { ctx ->
            AudioSwitchManager.unregisterReceiverSafely(ctx, noisyReceiver)
        }
        noisyReceiver = null
        try {
            activeTempAudioFile?.delete()
        } catch (_: Exception) {}
        activeTempAudioFile = null
    }
}
