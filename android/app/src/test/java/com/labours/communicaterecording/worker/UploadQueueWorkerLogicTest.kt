package com.labours.communicaterecording.worker

import com.labours.communicaterecording.uploadqueue.FakeUploadTaskDao
import com.labours.communicaterecording.uploadqueue.ProcessResult
import com.labours.communicaterecording.uploadqueue.UploadTaskEntity
import com.labours.communicaterecording.uploadqueue.UploadTaskRepositoryImpl
import com.labours.communicaterecording.uploadqueue.UploadTaskStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class UploadQueueWorkerLogicTest {

    private lateinit var dao: FakeUploadTaskDao
    private lateinit var repository: UploadTaskRepositoryImpl
    private val nowMs = 1_000_000L

    @Before
    fun setUp() {
        dao = FakeUploadTaskDao()
        repository = UploadTaskRepositoryImpl(dao)
    }

    @Test
    fun `resetInterrupted resets tasks left in UPLOADING state`() = runBlocking {
        val task = createTask("0000000000000000000000000000000000000000000000000000000000000001", "content://1")
        repository.enqueue(task)
        dao.claimNextReady(nowMs) // Moves task to UPLOADING

        val uploadingBefore = repository.getTaskById(task.idempotencyKey)
        assertEquals(UploadTaskStatus.UPLOADING, uploadingBefore?.status)

        val resetCount = repository.resetInterrupted(nowMs)
        assertEquals(1, resetCount)

        val taskAfter = repository.getTaskById(task.idempotencyKey)
        assertEquals(UploadTaskStatus.RETRY_WAIT, taskAfter?.status)
    }

    @Test
    fun `worker logic returns RETRY_SCHEDULED when a task requests retry`() = runBlocking {
        val task1 = createTask("0000000000000000000000000000000000000000000000000000000000000001", "content://1")
        val task2 = createTask("0000000000000000000000000000000000000000000000000000000000000002", "content://2")
        repository.enqueue(task1)
        repository.enqueue(task2)

        // Mock task processor handler
        val taskResults = mutableMapOf(
            task1.idempotencyKey to ProcessResult.RETRY_SCHEDULED,
            task2.idempotencyKey to ProcessResult.COMPLETED,
        )

        var finalDecision = ProcessResult.COMPLETED
        var processedCount = 0
        val maxTasks = UploadQueueWorker.MAX_TASKS_PER_RUN

        repository.resetInterrupted(nowMs)

        while (processedCount < maxTasks) {
            val task = repository.claimNextReady(nowMs) ?: break
            val res = taskResults[task.idempotencyKey] ?: ProcessResult.FAILED
            if (res == ProcessResult.RETRY_SCHEDULED) {
                finalDecision = ProcessResult.RETRY_SCHEDULED
                break
            }
            processedCount++
        }

        assertEquals(ProcessResult.RETRY_SCHEDULED, finalDecision)
    }

    @Test
    fun `worker logic continues when tasks result in COMPLETED or FAILED`() = runBlocking {
        val task1 = createTask("0000000000000000000000000000000000000000000000000000000000000001", "content://1")
        val task2 = createTask("0000000000000000000000000000000000000000000000000000000000000002", "content://2")
        repository.enqueue(task1)
        repository.enqueue(task2)

        val taskResults = mapOf(
            task1.idempotencyKey to ProcessResult.COMPLETED,
            task2.idempotencyKey to ProcessResult.FAILED,
        )

        var processedCount = 0
        val maxTasks = UploadQueueWorker.MAX_TASKS_PER_RUN

        repository.resetInterrupted(nowMs)

        while (processedCount < maxTasks) {
            val task = repository.claimNextReady(nowMs) ?: break
            val res = taskResults[task.idempotencyKey] ?: ProcessResult.FAILED
            if (res == ProcessResult.RETRY_SCHEDULED) {
                break
            }
            processedCount++
        }

        assertEquals(2, processedCount)
    }

    private fun createTask(key: String, uri: String): UploadTaskEntity {
        return UploadTaskEntity(
            idempotencyKey = key,
            contentUri = uri,
            originalFilename = "audio.m4a",
            contentType = "audio/mp4",
            totalSize = 1024L,
            contentSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
            status = UploadTaskStatus.PENDING,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
        )
    }
}
