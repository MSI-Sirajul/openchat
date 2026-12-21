package com.msi.openchat.feature.ai.media

import android.content.BroadcastReceiver
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.service.call.AudioSwitchManager
import java.util.Locale

/**
 * Coordinates single active inline MediaPlayer instance for playable HTTPS audio links
 * inside AI chat with clean lifecycle release and graceful error handling.
 */
object AiMediaAudioController {

    private var player: MediaPlayer? = null
    private var activeUrl: String? = null
    private var activePlayBtn: ImageButton? = null
    private var activeSeekBar: SeekBar? = null
    private var activeTimeText: TextView? = null
    private var isPrepared = false
    private var noisyReceiver: BroadcastReceiver? = null

    private val handler = Handler(Looper.getMainLooper())
    private val progressTask = object : Runnable {
        override fun run() {
            val mp = player ?: return
            if (isPrepared && mp.isPlaying) {
                val pos = mp.currentPosition
                val dur = mp.duration.coerceAtLeast(1)
                activeSeekBar?.max = dur
                activeSeekBar?.progress = pos
                activeTimeText?.text = "${formatMs(pos)} / ${formatMs(dur)}"
                handler.postDelayed(this, 400L)
            }
        }
    }

    fun togglePlay(
        url: String,
        playBtn: ImageButton,
        seekBar: SeekBar,
        timeText: TextView
    ) {
        if (!AiMediaExtractor.isSafePublicHttpsUrl(url)) {
            timeText.text = "Blocked unsafe audio URL"
            return
        }
        val existing = player
        if (existing != null && activeUrl == url) {
            if (isPrepared) {
                if (existing.isPlaying) {
                    existing.pause()
                    playBtn.setImageResource(R.drawable.ic_play_24)
                    handler.removeCallbacks(progressTask)
                } else {
                    existing.start()
                    playBtn.setImageResource(R.drawable.ic_pause_24)
                    handler.post(progressTask)
                }
            }
            return
        }

        stopAll()
        activeUrl = url
        activePlayBtn = playBtn
        activeSeekBar = seekBar
        activeTimeText = timeText
        isPrepared = false
        timeText.text = "Loading..."

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(url)
                setOnPreparedListener {
                    isPrepared = true
                    ServiceLocator.contextOrNull()?.let { ctx ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            AudioSwitchManager.resolvePreferredOutputDevice(ctx)?.let { dev ->
                                try { setPreferredDevice(dev) } catch (_: Exception) {}
                            }
                        }
                        noisyReceiver = AudioSwitchManager.registerBecomingNoisyReceiver(ctx) {
                            val mp = player
                            if (mp != null && isPrepared && mp.isPlaying) {
                                mp.pause()
                                activePlayBtn?.setImageResource(R.drawable.ic_play_24)
                                handler.removeCallbacks(progressTask)
                            }
                        }
                    }
                    seekBar.max = duration.coerceAtLeast(1)
                    timeText.text = "0:00 / ${formatMs(duration)}"
                    playBtn.setImageResource(R.drawable.ic_pause_24)
                    start()
                    handler.post(progressTask)
                }
                setOnCompletionListener {
                    playBtn.setImageResource(R.drawable.ic_play_24)
                    seekBar.progress = 0
                    timeText.text = "0:00 / ${formatMs(duration)}"
                    handler.removeCallbacks(progressTask)
                }
                setOnErrorListener { _, _, _ ->
                    timeText.text = "Unable to play audio"
                    playBtn.setImageResource(R.drawable.ic_play_24)
                    stopAll()
                    true
                }
                prepareAsync()
            }
            player = mp
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && isPrepared && activeUrl == url) {
                        player?.seekTo(progress)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        } catch (_: Exception) {
            timeText.text = "Playback unavailable"
            stopAll()
        }
    }

    fun isPlaying(url: String): Boolean {
        return activeUrl == url && isPrepared && player?.isPlaying == true
    }

    fun detachIfBound(url: String, playBtn: ImageButton) {
        if (activeUrl == url && activePlayBtn === playBtn) {
            stopAll()
        }
    }

    @JvmStatic
    fun stopAll() {
        handler.removeCallbacks(progressTask)
        activePlayBtn?.setImageResource(R.drawable.ic_play_24)
        try {
            player?.stop()
        } catch (_: Exception) {}
        try {
            player?.release()
        } catch (_: Exception) {}
        ServiceLocator.contextOrNull()?.let { ctx ->
            AudioSwitchManager.unregisterReceiverSafely(ctx, noisyReceiver)
        }
        noisyReceiver = null
        player = null
        activeUrl = null
        activePlayBtn = null
        activeSeekBar = null
        activeTimeText = null
        isPrepared = false
    }

    private fun formatMs(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val min = totalSec / 60
        val sec = totalSec % 60
        return String.format(Locale.US, "%d:%02d", min, sec)
    }
}
