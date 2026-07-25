package com.labours.communicaterecording.uploadqueue

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class UploadTaskDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertTask(task: UploadTaskEntity): Long

    @Query("SELECT * FROM upload_tasks WHERE idempotencyKey = :idempotencyKey")
    abstract suspend fun getTaskByIdempotencyKey(idempotencyKey: String): UploadTaskEntity?

    @Query("SELECT * FROM upload_tasks WHERE contentUri = :contentUri")
    abstract suspend fun getTaskByContentUri(contentUri: String): UploadTaskEntity?

    @Query("SELECT * FROM upload_tasks WHERE status IN ('PENDING', 'UPLOADING', 'RETRY_WAIT') ORDER BY createdAtEpochMs ASC")
    abstract suspend fun getNonTerminalTasks(): List<UploadTaskEntity>

    @Query("SELECT COUNT(*) FROM upload_tasks WHERE status IN ('PENDING', 'UPLOADING', 'RETRY_WAIT')")
    abstract suspend fun countNonTerminalTasks(): Int

    @Query("""
        SELECT * FROM upload_tasks
        WHERE status IN ('PENDING', 'RETRY_WAIT')
          AND nextAttemptAtEpochMs <= :now
        ORDER BY createdAtEpochMs ASC
        LIMIT 1
    """)
    abstract suspend fun findNextReadyTask(now: Long): UploadTaskEntity?

    @Query("""
        UPDATE upload_tasks
        SET status = 'UPLOADING', updatedAtEpochMs = :now
        WHERE idempotencyKey = :idempotencyKey
          AND status IN ('PENDING', 'RETRY_WAIT')
    """)
    abstract suspend fun updateStatusToUploadingOptimistic(idempotencyKey: String, now: Long): Int

    @Transaction
    open suspend fun claimNextReady(now: Long): UploadTaskEntity? {
        val candidate = findNextReadyTask(now) ?: return null
        val updatedRows = updateStatusToUploadingOptimistic(candidate.idempotencyKey, now)
        return if (updatedRows > 0) {
            candidate.copy(
                status = UploadTaskStatus.UPLOADING,
                updatedAtEpochMs = now
            )
        } else {
            null
        }
    }

    @Query("""
        UPDATE upload_tasks
        SET status = 'RETRY_WAIT',
            nextAttemptAtEpochMs = :now,
            updatedAtEpochMs = :now,
            lastError = 'Interrupted by process restart'
        WHERE status = 'UPLOADING'
    """)
    abstract suspend fun resetInterrupted(now: Long): Int

    @Query("""
        UPDATE upload_tasks
        SET serverUploadId = COALESCE(:serverUploadId, serverUploadId),
            confirmedOffset = :confirmedOffset,
            updatedAtEpochMs = :now
        WHERE idempotencyKey = :idempotencyKey AND status = 'UPLOADING'
    """)
    abstract suspend fun updateProgress(
        idempotencyKey: String,
        serverUploadId: String?,
        confirmedOffset: Long,
        now: Long
    ): Int

    @Query("""
        UPDATE upload_tasks
        SET status = 'RETRY_WAIT',
            attemptCount = attemptCount + 1,
            nextAttemptAtEpochMs = :nextAttemptAtEpochMs,
            lastError = :errorText,
            updatedAtEpochMs = :now
        WHERE idempotencyKey = :idempotencyKey AND status = 'UPLOADING'
    """)
    abstract suspend fun markRetry(
        idempotencyKey: String,
        nextAttemptAtEpochMs: Long,
        errorText: String?,
        now: Long
    ): Int

    @Query("""
        UPDATE upload_tasks
        SET status = 'COMPLETED',
            confirmedOffset = totalSize,
            lastError = NULL,
            updatedAtEpochMs = :now
        WHERE idempotencyKey = :idempotencyKey AND status = 'UPLOADING'
    """)
    abstract suspend fun markCompleted(idempotencyKey: String, now: Long): Int

    @Query("""
        UPDATE upload_tasks
        SET status = 'FAILED',
            lastError = :errorText,
            updatedAtEpochMs = :now
        WHERE idempotencyKey = :idempotencyKey AND status = 'UPLOADING'
    """)
    abstract suspend fun markFailed(idempotencyKey: String, errorText: String?, now: Long): Int
}
