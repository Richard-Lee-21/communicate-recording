package com.labours.communicaterecording.uploadqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadTaskEntityTest {

    private val validHex64 = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"

    private fun createValidEntity(
        idempotencyKey: String = validHex64,
        contentSha256: String = validHex64,
        totalSize: Long = 1024L,
        confirmedOffset: Long = 0L,
    ): UploadTaskEntity {
        return UploadTaskEntity(
            idempotencyKey = idempotencyKey,
            contentUri = "content://media/external/audio/media/123",
            originalFilename = "recording.wav",
            contentType = "audio/wav",
            totalSize = totalSize,
            contentSha256 = contentSha256,
            confirmedOffset = confirmedOffset,
            createdAtEpochMs = 1000L,
            updatedAtEpochMs = 1000L
        )
    }

    @Test
    fun `valid entity constructs successfully`() {
        val entity = createValidEntity()
        assertEquals(validHex64, entity.idempotencyKey)
        assertEquals(1024L, entity.totalSize)
        assertEquals(0L, entity.confirmedOffset)
        assertEquals(UploadTaskStatus.PENDING, entity.status)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zero totalSize fails invariant`() {
        createValidEntity(totalSize = 0L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `negative totalSize fails invariant`() {
        createValidEntity(totalSize = -500L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `negative confirmedOffset fails invariant`() {
        createValidEntity(confirmedOffset = -1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `confirmedOffset exceeding totalSize fails invariant`() {
        createValidEntity(totalSize = 1000L, confirmedOffset = 1001L)
    }

    @Test
    fun `confirmedOffset equal to totalSize is valid`() {
        val entity = createValidEntity(totalSize = 1000L, confirmedOffset = 1000L)
        assertEquals(1000L, entity.confirmedOffset)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `uppercase idempotencyKey fails hex invariant`() {
        val uppercaseHex = validHex64.uppercase()
        createValidEntity(idempotencyKey = uppercaseHex)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid character in idempotencyKey fails hex invariant`() {
        val invalidHex = "z" + validHex64.drop(1)
        createValidEntity(idempotencyKey = invalidHex)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `short idempotencyKey fails hex invariant`() {
        createValidEntity(idempotencyKey = "a1b2c3d4")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `uppercase contentSha256 fails hex invariant`() {
        createValidEntity(contentSha256 = validHex64.uppercase())
    }

    @Test
    fun `UploadTaskStatus isTerminal property works correctly`() {
        assertFalse(UploadTaskStatus.PENDING.isTerminal)
        assertFalse(UploadTaskStatus.UPLOADING.isTerminal)
        assertFalse(UploadTaskStatus.RETRY_WAIT.isTerminal)
        assertTrue(UploadTaskStatus.COMPLETED.isTerminal)
        assertTrue(UploadTaskStatus.FAILED.isTerminal)
    }

    @Test
    fun `UploadTaskStatus isClaimable property works correctly`() {
        assertTrue(UploadTaskStatus.PENDING.isClaimable)
        assertFalse(UploadTaskStatus.UPLOADING.isClaimable)
        assertTrue(UploadTaskStatus.RETRY_WAIT.isClaimable)
        assertFalse(UploadTaskStatus.COMPLETED.isClaimable)
        assertFalse(UploadTaskStatus.FAILED.isClaimable)
    }
}
