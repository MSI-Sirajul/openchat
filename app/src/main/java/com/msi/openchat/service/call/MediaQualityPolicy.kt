package com.msi.openchat.service.call

import kotlin.math.min

/**
 * Pure-Kotlin policy engine driving:
 * - Real network quality classification from RTT, packet loss rate, and jitter.
 * - Opus HD audio SDP tuning (FEC, DTX, 48kHz wideband, adaptive target bitrate).
 * - Video sender RtpParameters adaptation that ALWAYS prioritizes HQ/HD audio.
 * - Exponential backoff schedule for non-destructive ICE restart recovery.
 */
object MediaQualityPolicy {

    const val MAX_RECONNECT_WINDOW_MS = 90_000L
    private const val MIN_RECONNECT_DELAY_MS = 2_000L
    private const val MAX_RECONNECT_DELAY_MS = 12_000L

    data class AudioQualityProfile(
        val quality: NetworkQuality,
        val maxBitrateBps: Int,
        val ptimeMs: Int,
        val useInBandFec: Boolean,
        val useDtx: Boolean,
        val label: String
    )

    data class VideoQualityProfile(
        val quality: NetworkQuality,
        val maxBitrateBps: Int,
        val maxFramerate: Int,
        val scaleResolutionDownBy: Double,
        val label: String
    )

    fun evaluateNetworkQuality(
        rttMs: Int,
        lossRatePercent: Double,
        jitterMs: Int
    ): NetworkQuality {
        if (rttMs <= 0 && lossRatePercent <= 0.0 && jitterMs <= 0) {
            return NetworkQuality.UNKNOWN
        }
        return when {
            rttMs in 1..90 && lossRatePercent < 1.0 && jitterMs <= 20 -> NetworkQuality.EXCELLENT
            rttMs <= 180 && lossRatePercent < 3.0 && jitterMs <= 40 -> NetworkQuality.GOOD
            rttMs <= 350 && lossRatePercent < 7.0 && jitterMs <= 75 -> NetworkQuality.FAIR
            else -> NetworkQuality.POOR
        }
    }

    /**
     * Always preserves wideband HD/HQ speech clarity with in-band FEC enabled,
     * especially during video calls where video scales down before audio degrades.
     */
    fun audioProfileFor(quality: NetworkQuality, isVideoCall: Boolean): AudioQualityProfile {
        return when (quality) {
            NetworkQuality.EXCELLENT -> AudioQualityProfile(
                quality = quality,
                maxBitrateBps = if (isVideoCall) 64_000 else 64_000,
                ptimeMs = 20,
                useInBandFec = true,
                useDtx = true,
                label = "HD Audio"
            )
            NetworkQuality.GOOD, NetworkQuality.UNKNOWN -> AudioQualityProfile(
                quality = quality,
                maxBitrateBps = if (isVideoCall) 48_000 else 48_000,
                ptimeMs = 20,
                useInBandFec = true,
                useDtx = true,
                label = "HD Audio"
            )
            NetworkQuality.FAIR -> AudioQualityProfile(
                quality = quality,
                maxBitrateBps = if (isVideoCall) 40_000 else 32_000,
                ptimeMs = 20,
                useInBandFec = true,
                useDtx = true,
                label = "HQ Voice"
            )
            NetworkQuality.POOR -> AudioQualityProfile(
                quality = quality,
                maxBitrateBps = if (isVideoCall) 28_000 else 24_000,
                ptimeMs = 40,
                useInBandFec = true,
                useDtx = true,
                label = "Stable Voice"
            )
        }
    }

    /**
     * Adaptive video encoding targets scaled by real network RTT, loss, and jitter.
     * Drops video resolution/bitrate gracefully so audio remains crystal clear.
     */
    fun videoProfileFor(quality: NetworkQuality): VideoQualityProfile {
        return when (quality) {
            NetworkQuality.EXCELLENT -> VideoQualityProfile(
                quality = quality,
                maxBitrateBps = 1_500_000,
                maxFramerate = 30,
                scaleResolutionDownBy = 1.0,
                label = "HD 720p"
            )
            NetworkQuality.GOOD, NetworkQuality.UNKNOWN -> VideoQualityProfile(
                quality = quality,
                maxBitrateBps = 900_000,
                maxFramerate = 24,
                scaleResolutionDownBy = 1.35,
                label = "540p"
            )
            NetworkQuality.FAIR -> VideoQualityProfile(
                quality = quality,
                maxBitrateBps = 450_000,
                maxFramerate = 18,
                scaleResolutionDownBy = 2.0,
                label = "360p"
            )
            NetworkQuality.POOR -> VideoQualityProfile(
                quality = quality,
                maxBitrateBps = 180_000,
                maxFramerate = 12,
                scaleResolutionDownBy = 3.0,
                label = "Data Saver"
            )
        }
    }

    fun computeReconnectDelayMs(attempt: Int): Long {
        val safeAttempt = attempt.coerceAtLeast(1).coerceAtMost(6)
        val raw = MIN_RECONNECT_DELAY_MS * (1L shl (safeAttempt - 1))
        return min(raw, MAX_RECONNECT_DELAY_MS)
    }

    /**
     * Enhances the Opus `a=fmtp` line in SDP for wideband HD voice, packet-loss resilience
     * (in-band FEC), discontinuous transmission (DTX), and target average bitrate.
     */
    fun enhanceOpusSdp(sdp: String, profile: AudioQualityProfile): String {
        if (sdp.isBlank()) return sdp
        val lineEnding = if (sdp.contains("\r\n")) "\r\n" else "\n"
        val lines = sdp.split(lineEnding).toMutableList()

        val opusRegex = Regex("^a=rtpmap:(\\d+)\\s+opus/48000", RegexOption.IGNORE_CASE)
        val opusPayloadType = lines.firstNotNullOfOrNull { line ->
            opusRegex.find(line)?.groupValues?.getOrNull(1)
        } ?: return sdp

        val desiredParams = linkedMapOf(
            "minptime" to "10",
            "useinbandfec" to if (profile.useInBandFec) "1" else "0",
            "usedtx" to if (profile.useDtx) "1" else "0",
            "maxaveragebitrate" to profile.maxBitrateBps.toString(),
            "maxplaybackrate" to "48000",
            "stereo" to "0"
        )

        val fmtpPrefix = "a=fmtp:$opusPayloadType "
        val fmtpIndex = lines.indexOfFirst { it.startsWith(fmtpPrefix) }
        if (fmtpIndex >= 0) {
            val existingParamsStr = lines[fmtpIndex].removePrefix(fmtpPrefix).trim()
            val merged = linkedMapOf<String, String>()
            if (existingParamsStr.isNotEmpty()) {
                existingParamsStr.split(";").forEach { entry ->
                    val trimmed = entry.trim()
                    if (trimmed.contains("=")) {
                        val key = trimmed.substringBefore("=").trim()
                        val value = trimmed.substringAfter("=").trim()
                        if (key.isNotEmpty()) merged[key] = value
                    }
                }
            }
            desiredParams.forEach { (k, v) -> merged[k] = v }
            lines[fmtpIndex] = fmtpPrefix + merged.entries.joinToString(";") { "${it.key}=${it.value}" }
        } else {
            val rtpmapIndex = lines.indexOfFirst { opusRegex.containsMatchIn(it) }
            val newFmtpLine = fmtpPrefix + desiredParams.entries.joinToString(";") { "${it.key}=${it.value}" }
            if (rtpmapIndex >= 0) {
                lines.add(rtpmapIndex + 1, newFmtpLine)
            }
        }

        return lines.joinToString(lineEnding)
    }
}
