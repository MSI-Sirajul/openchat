package com.msi.openchat.core.backend

import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Exponential backoff with jitter policy for transient backend/socket reconnections.
 * Prevents hot retry loops, thundering herds, and wasted battery when offline or degraded.
 */
class ReconnectBackoffPolicy(
    private val baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
    private val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
    private val multiplier: Double = DEFAULT_MULTIPLIER,
    private val jitterRatio: Double = DEFAULT_JITTER_RATIO,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val randomProvider: (Double, Double) -> Double = { minVal, maxVal ->
        Random.nextDouble(minVal, maxVal)
    }
) {
    @Volatile
    var attemptCount: Int = 0
        private set

    companion object {
        const val DEFAULT_BASE_DELAY_MS = 2_000L
        const val DEFAULT_MAX_DELAY_MS = 120_000L
        const val DEFAULT_MULTIPLIER = 2.0
        const val DEFAULT_JITTER_RATIO = 0.25
        const val DEFAULT_MAX_ATTEMPTS = 8
    }

    /**
     * Computes the next retry delay in milliseconds (with symmetric jitter) and increments [attemptCount].
     * Returns null when [attemptCount] has reached [maxAttempts].
     */
    @Synchronized
    fun nextDelayMs(): Long? {
        if (attemptCount >= maxAttempts) {
            return null
        }
        val expDelay = (baseDelayMs * multiplier.pow(attemptCount.toDouble())).toLong()
        val capped = min(expDelay, maxDelayMs).coerceAtLeast(baseDelayMs)
        attemptCount++
        if (jitterRatio <= 0.0) return capped
        val jitterBound = capped * jitterRatio
        val jitter = randomProvider(-jitterBound, jitterBound)
        return (capped + jitter).toLong().coerceIn(baseDelayMs / 2L, maxDelayMs)
    }

    /**
     * Resets attempt counter after a healthy connection or explicit network transition.
     */
    @Synchronized
    fun reset() {
        attemptCount = 0
    }

    @Synchronized
    fun isExhausted(): Boolean = attemptCount >= maxAttempts
}
