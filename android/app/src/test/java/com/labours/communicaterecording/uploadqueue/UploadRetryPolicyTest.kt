package com.labours.communicaterecording.uploadqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UploadRetryPolicyTest {

    private lateinit var policy: UploadRetryPolicy

    @Before
    fun setUp() {
        policy = UploadRetryPolicy()
    }

    @Test
    fun `initial attempt 1 starts at 30 seconds`() {
        assertEquals(30_000L, policy.calculateDelayMs(1))
    }

    @Test
    fun `attempt 0 or negative defaults to initial delay`() {
        assertEquals(30_000L, policy.calculateDelayMs(0))
        assertEquals(30_000L, policy.calculateDelayMs(-1))
    }

    @Test
    fun `delay increases exponentially for early attempts`() {
        assertEquals(30_000L, policy.calculateDelayMs(1))
        assertEquals(60_000L, policy.calculateDelayMs(2))
        assertEquals(120_000L, policy.calculateDelayMs(3))
        assertEquals(240_000L, policy.calculateDelayMs(4))
        assertEquals(480_000L, policy.calculateDelayMs(5))
        assertEquals(960_000L, policy.calculateDelayMs(6))
    }

    @Test
    fun `delay is capped at 30 minutes`() {
        // Attempt 7 would be 1,920,000 ms, which exceeds 1,800,000 ms (30 mins)
        assertEquals(1_800_000L, policy.calculateDelayMs(7))
        assertEquals(1_800_000L, policy.calculateDelayMs(10))
        assertEquals(1_800_000L, policy.calculateDelayMs(100))
    }

    @Test
    fun `delays are within bounds for all attempts from 1 to 50`() {
        for (attempt in 1..50) {
            val delay = policy.calculateDelayMs(attempt)
            assertTrue("Delay $delay should be >= 30,000", delay >= 30_000L)
            assertTrue("Delay $delay should be <= 1,800,000", delay <= 1_800_000L)
        }
    }

    @Test
    fun `delays are strictly monotonic non-decreasing`() {
        var previousDelay = 0L
        for (attempt in 1..50) {
            val currentDelay = policy.calculateDelayMs(attempt)
            assertTrue(
                "Attempt $attempt delay ($currentDelay) should be >= previous delay ($previousDelay)",
                currentDelay >= previousDelay
            )
            previousDelay = currentDelay
        }
    }

    @Test
    fun `calculateNextAttemptEpochMs adds delay correctly`() {
        val now = 1000000L
        val expectedNext = now + 60_000L
        assertEquals(expectedNext, policy.calculateNextAttemptEpochMs(2, now))
    }

    @Test
    fun `custom policy parameters work as expected`() {
        val customPolicy = UploadRetryPolicy(
            initialDelayMs = 10_000L,
            maxDelayMs = 40_000L,
            backoffFactor = 2.0
        )
        assertEquals(10_000L, customPolicy.calculateDelayMs(1))
        assertEquals(20_000L, customPolicy.calculateDelayMs(2))
        assertEquals(40_000L, customPolicy.calculateDelayMs(3))
        assertEquals(40_000L, customPolicy.calculateDelayMs(4))
    }
}
