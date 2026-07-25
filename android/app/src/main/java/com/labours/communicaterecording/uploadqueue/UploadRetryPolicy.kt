package com.labours.communicaterecording.uploadqueue

import kotlin.math.min
import kotlin.math.pow

class UploadRetryPolicy(
    val initialDelayMs: Long = DEFAULT_INITIAL_DELAY_MS,
    val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
    val backoffFactor: Double = DEFAULT_BACKOFF_FACTOR,
) {
    companion object {
        const val DEFAULT_INITIAL_DELAY_MS: Long = 30_000L // 30 seconds
        const val DEFAULT_MAX_DELAY_MS: Long = 1_800_000L // 30 minutes
        const val DEFAULT_BACKOFF_FACTOR: Double = 2.0
    }

    init {
        require(initialDelayMs > 0) { "initialDelayMs must be positive" }
        require(maxDelayMs >= initialDelayMs) { "maxDelayMs must be >= initialDelayMs" }
        require(backoffFactor >= 1.0) { "backoffFactor must be >= 1.0" }
    }

    fun calculateDelayMs(attemptCount: Int): Long {
        if (attemptCount <= 1) {
            return initialDelayMs
        }
        val exponent = attemptCount - 1
        val rawCalculated = initialDelayMs * backoffFactor.pow(exponent.toDouble())
        if (rawCalculated.isInfinite() || rawCalculated > maxDelayMs.toDouble()) {
            return maxDelayMs
        }
        val delay = rawCalculated.toLong()
        return min(maxDelayMs, maxOf(initialDelayMs, delay))
    }

    fun calculateNextAttemptEpochMs(attemptCount: Int, nowEpochMs: Long): Long {
        return nowEpochMs + calculateDelayMs(attemptCount)
    }
}
