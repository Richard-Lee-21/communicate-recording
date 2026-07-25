package com.labours.communicaterecording.uploadqueue

interface UploadTaskRepository {
    suspend fun enqueue(task: UploadTaskEntity): Boolean
    suspend fun getTaskById(idempotencyKey: String): UploadTaskEntity?
    suspend fun getTaskByContentUri(contentUri: String): UploadTaskEntity?
    suspend fun getNonTerminalTasks(): List<UploadTaskEntity>
    suspend fun countNonTerminalTasks(): Int
    suspend fun claimNextReady(nowEpochMs: Long): UploadTaskEntity?
    suspend fun resetInterrupted(nowEpochMs: Long): Int
    suspend fun updateProgress(
        idempotencyKey: String,
        serverUploadId: String?,
        confirmedOffset: Long,
        nowEpochMs: Long,
    ): Boolean
    suspend fun markRetry(
        idempotencyKey: String,
        nextAttemptAtEpochMs: Long,
        errorText: String?,
        nowEpochMs: Long,
    ): Boolean
    suspend fun markCompleted(idempotencyKey: String, nowEpochMs: Long): Boolean
    suspend fun markFailed(idempotencyKey: String, errorText: String?, nowEpochMs: Long): Boolean
}
