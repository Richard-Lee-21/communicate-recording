package com.labours.communicaterecording.uploadqueue

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UploadTaskRepositoryTest {

    private lateinit var dao: FakeUploadTaskDao
    private lateinit var repository: UploadTaskRepository

    private val key1 = "0000000000000000000000000000000000000000000000000000000000000001"
    private val key2 = "0000000000000000000000000000000000000000000000000000000000000002"
    private val sha1 = "1111111111111111111111111111111111111111111111111111111111111111"

    @Before
    fun setUp() {
        dao = FakeUploadTaskDao()
        repository = UploadTaskRepositoryImpl(dao)
    }

    private fun createTask(
        key: String = key1,
        uri: String = "content://audio/1",
        createdAt: Long = 1000L,
        nextAttemptAt: Long = 0L,
        status: UploadTaskStatus = UploadTaskStatus.PENDING,
    ): UploadTaskEntity {
        return UploadTaskEntity(
            idempotencyKey = key,
            contentUri = uri,
            originalFilename = "file.wav",
            contentType = "audio/wav",
            totalSize = 1000L,
            contentSha256 = sha1,
            status = status,
            nextAttemptAtEpochMs = nextAttemptAt,
            createdAtEpochMs = createdAt,
            updatedAtEpochMs = createdAt
        )
    }

    @Test
    fun `enqueue is idempotent by key and contentUri`() = runBlocking {
        val task1 = createTask(key = key1, uri = "content://audio/1")
        val enqueued1 = repository.enqueue(task1)
        assertTrue(enqueued1)

        // Duplicate key
        val taskDuplicateKey = createTask(key = key1, uri = "content://audio/2")
        val enqueuedDuplicateKey = repository.enqueue(taskDuplicateKey)
        assertFalse(enqueuedDuplicateKey)

        // Duplicate URI
        val taskDuplicateUri = createTask(key = key2, uri = "content://audio/1")
        val enqueuedDuplicateUri = repository.enqueue(taskDuplicateUri)
        assertFalse(enqueuedDuplicateUri)
    }

    @Test
    fun `claimNextReady claims oldest eligible pending task`() = runBlocking {
        val task1 = createTask(key = key1, uri = "content://audio/1", createdAt = 2000L, nextAttemptAt = 100L)
        val task2 = createTask(key = key2, uri = "content://audio/2", createdAt = 1000L, nextAttemptAt = 100L)

        repository.enqueue(task1)
        repository.enqueue(task2)

        val claimed = repository.claimNextReady(nowEpochMs = 200L)
        assertNotNull(claimed)
        assertEquals(key2, claimed!!.idempotencyKey)
        assertEquals(UploadTaskStatus.UPLOADING, claimed.status)

        val secondClaimed = repository.claimNextReady(nowEpochMs = 200L)
        assertNotNull(secondClaimed)
        assertEquals(key1, secondClaimed!!.idempotencyKey)

        val thirdClaimed = repository.claimNextReady(nowEpochMs = 200L)
        assertNull(thirdClaimed)
    }

    @Test
    fun `claimNextReady respects nextAttemptAtEpochMs threshold`() = runBlocking {
        val taskFuture = createTask(key = key1, uri = "content://audio/1", nextAttemptAt = 5000L)
        repository.enqueue(taskFuture)

        val claimedEarly = repository.claimNextReady(nowEpochMs = 1000L)
        assertNull(claimedEarly)

        val claimedOnTime = repository.claimNextReady(nowEpochMs = 5000L)
        assertNotNull(claimedOnTime)
        assertEquals(key1, claimedOnTime!!.idempotencyKey)
    }

    @Test
    fun `resetInterrupted converts UPLOADING tasks to RETRY_WAIT`() = runBlocking {
        val task = createTask(key = key1, uri = "content://audio/1")
        repository.enqueue(task)
        repository.claimNextReady(nowEpochMs = 100L)

        // Process restart
        val resetCount = repository.resetInterrupted(nowEpochMs = 500L)
        assertEquals(1, resetCount)

        val fetched = repository.getTaskById(key1)
        assertNotNull(fetched)
        assertEquals(UploadTaskStatus.RETRY_WAIT, fetched!!.status)
        assertEquals(500L, fetched.nextAttemptAtEpochMs)

        // Can be claimed immediately after reset
        val claimedAgain = repository.claimNextReady(nowEpochMs = 500L)
        assertNotNull(claimedAgain)
        assertEquals(key1, claimedAgain!!.idempotencyKey)
    }

    @Test
    fun `markCompleted sets status to COMPLETED and confirmedOffset to totalSize`() = runBlocking {
        val task = createTask(key = key1, uri = "content://audio/1")
        repository.enqueue(task)
        repository.claimNextReady(nowEpochMs = 100L)

        val success = repository.markCompleted(key1, nowEpochMs = 200L)
        assertTrue(success)

        val fetched = repository.getTaskById(key1)
        assertNotNull(fetched)
        assertEquals(UploadTaskStatus.COMPLETED, fetched!!.status)
        assertEquals(1000L, fetched.confirmedOffset)
        assertNull(fetched.lastError)

        // Completed task cannot be claimed
        val claimed = repository.claimNextReady(nowEpochMs = 300L)
        assertNull(claimed)
    }

    @Test
    fun `markFailed sets status to FAILED and records error`() = runBlocking {
        val task = createTask(key = key1, uri = "content://audio/1")
        repository.enqueue(task)
        repository.claimNextReady(nowEpochMs = 100L)

        val success = repository.markFailed(key1, errorText = "HTTP 400 Bad Request", nowEpochMs = 200L)
        assertTrue(success)

        val fetched = repository.getTaskById(key1)
        assertNotNull(fetched)
        assertEquals(UploadTaskStatus.FAILED, fetched!!.status)
        assertEquals("HTTP 400 Bad Request", fetched.lastError)

        // Failed task cannot be claimed
        val claimed = repository.claimNextReady(nowEpochMs = 300L)
        assertNull(claimed)
    }

    @Test
    fun `updateProgress updates serverUploadId and confirmedOffset while UPLOADING`() = runBlocking {
        val task = createTask(key = key1, uri = "content://audio/1")
        repository.enqueue(task)
        repository.claimNextReady(nowEpochMs = 100L)

        val updated = repository.updateProgress(
            idempotencyKey = key1,
            serverUploadId = "srv-999",
            confirmedOffset = 500L,
            nowEpochMs = 150L
        )
        assertTrue(updated)

        val fetched = repository.getTaskById(key1)
        assertNotNull(fetched)
        assertEquals("srv-999", fetched!!.serverUploadId)
        assertEquals(500L, fetched.confirmedOffset)
    }
}
