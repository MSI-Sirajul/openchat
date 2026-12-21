package com.msi.openchat.service.call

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
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsReport
import kotlin.math.roundToInt

/**
 * Dedicated timer-based collector that queries real `peerConnection.getStats()` every 1.5s,
 * computes RTT (ping), packet loss delta rate, jitter, and classifies live [NetworkQuality].
 */
class WebRtcStatsCollector(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val tag = "OpenChatWebRtc_Stats"

    private val _networkStats = MutableStateFlow(CallNetworkStats(quality = NetworkQuality.UNKNOWN))
    val networkStats: StateFlow<CallNetworkStats> = _networkStats.asStateFlow()

    private var statsJob: Job? = null
    private var prevPacketsLost: Long = 0L
    private var prevPacketsReceived: Long = 0L
    private var hasPreviousSample = false

    fun start(
        peerConnectionProvider: () -> PeerConnection?,
        runOnRtcThread: (((() -> Unit)) -> Unit)? = null,
        intervalMs: Long = 1500L
    ) {
        if (statsJob?.isActive == true) return
        statsJob = scope.launch {
            while (isActive) {
                val queryAction: () -> Unit = {
                    try {
                        val pc = peerConnectionProvider()
                        if (pc != null && pc.signalingState() != PeerConnection.SignalingState.CLOSED) {
                            pc.getStats { report ->
                                if (report != null) {
                                    processReport(report)
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        Log.w(tag, "getStats error: ${t.message}")
                    }
                }
                if (runOnRtcThread != null) {
                    runOnRtcThread(queryAction)
                } else {
                    queryAction()
                }
                delay(intervalMs.coerceAtLeast(1000L))
            }
        }
        Log.d(tag, "WebRtcStatsCollector started (interval=${intervalMs}ms)")
    }

    private fun processReport(report: RTCStatsReport) {
        var rttMs = 0
        var totalPacketsLost = 0L
        var totalPacketsReceived = 0L
        var maxJitterMs = 0

        for (stats in report.statsMap.values) {
            val type = stats.type
            val members = stats.members
            when (type) {
                "candidate-pair" -> {
                    val state = members["state"] as? String
                    val nominated = members["nominated"] as? Boolean ?: false
                    val currentRttSec = (members["currentRoundTripTime"] as? Number)?.toDouble()
                    if (currentRttSec != null && currentRttSec > 0.0 && (state == "succeeded" || nominated || rttMs == 0)) {
                        val candidateRtt = (currentRttSec * 1000.0).roundToInt()
                        if (candidateRtt > 0) {
                            rttMs = candidateRtt
                        }
                    }
                }
                "inbound-rtp" -> {
                    val lost = (members["packetsLost"] as? Number)?.toLong() ?: 0L
                    val received = (members["packetsReceived"] as? Number)?.toLong() ?: 0L
                    val jitterSec = (members["jitter"] as? Number)?.toDouble() ?: 0.0
                    totalPacketsLost += lost.coerceAtLeast(0L)
                    totalPacketsReceived += received.coerceAtLeast(0L)
                    val jMs = (jitterSec * 1000.0).roundToInt()
                    if (jMs > maxJitterMs) {
                        maxJitterMs = jMs
                    }
                }
            }
        }

        val deltaLost = if (hasPreviousSample) (totalPacketsLost - prevPacketsLost).coerceAtLeast(0L) else 0L
        val deltaReceived = if (hasPreviousSample) (totalPacketsReceived - prevPacketsReceived).coerceAtLeast(0L) else 0L
        prevPacketsLost = totalPacketsLost
        prevPacketsReceived = totalPacketsReceived
        hasPreviousSample = true

        val deltaTotal = deltaLost + deltaReceived
        val lossRatePercent = if (deltaTotal > 0L) {
            (deltaLost.toDouble() / deltaTotal.toDouble()) * 100.0
        } else {
            0.0
        }

        val quality = MediaQualityPolicy.evaluateNetworkQuality(
            rttMs = rttMs,
            lossRatePercent = lossRatePercent,
            jitterMs = maxJitterMs
        )

        val snapshot = CallNetworkStats(
            rttMs = rttMs,
            packetsLost = totalPacketsLost.toInt(),
            jitterMs = maxJitterMs,
            packetsReceived = totalPacketsReceived.toInt(),
            quality = quality
        )
        _networkStats.value = snapshot
    }

    fun stop() {
        statsJob?.cancel()
        statsJob = null
        Log.d(tag, "WebRtcStatsCollector stopped")
    }

    fun reset() {
        stop()
        prevPacketsLost = 0L
        prevPacketsReceived = 0L
        hasPreviousSample = false
        _networkStats.value = CallNetworkStats(quality = NetworkQuality.UNKNOWN)
    }
}
