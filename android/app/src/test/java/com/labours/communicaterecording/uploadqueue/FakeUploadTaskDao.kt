package com.labours.communicaterecording.uploadqueue

/**
 * JVM 单元测试使用的内存 DAO。它复刻生产 DAO 的状态约束，但不替代 Room 集成测试。
 */
class FakeUploadTaskDao : UploadTaskDao() {

    private val tasks = linkedMapOf<String, UploadTaskEntity>()

    override suspend fun insertTask(task: UploadTaskEntity): Long {
        if (task.idempotencyKey in tasks || tasks.values.any { it.contentUri == task.contentUri }) {
            return -1L
        }
        tasks[task.idempotencyKey] = task
        return tasks.size.toLong()
    }

    override suspend fun getTaskByIdempotencyKey(
        idempotencyKey: String,
    ): UploadTaskEntity? = tasks[idempotencyKey]

    override suspend fun getTaskByContentUri(contentUri: String): UploadTaskEntity? =
        tasks.values.firstOrNull { it.contentUri == contentUri }

    override suspend fun getNonTerminalTasks(): List<UploadTaskEntity> =
        tasks.values
            .filterNot { it.status.isTerminal }
            .sortedBy { it.createdAtEpochMs }

    override suspend fun countNonTerminalTasks(): Int =
        tasks.values.count { !it.status.isTerminal }

    override suspend fun findNextReadyTask(now: Long): UploadTaskEntity? =
        tasks.values
            .asSequence()
            .filter { it.status.isClaimable && it.nextAttemptAtEpochMs <= now }
            .sortedBy { it.createdAtEpochMs }
            .firstOrNull()

    override suspend fun updateStatusToUploadingOptimistic(
        idempotencyKey: String,
        now: Long,
    ): Int = update(idempotencyKey) { task ->
        task.takeIf { it.status.isClaimable }?.copy(
            status = UploadTaskStatus.UPLOADING,
            updatedAtEpochMs = now,
        )
    }

    override suspend fun resetInterrupted(now: Long): Int {
        var changed = 0
        tasks.replaceAll { _, task ->
            if (task.status == UploadTaskStatus.UPLOADING) {
                changed += 1
                task.copy(
                    status = UploadTaskStatus.RETRY_WAIT,
                    nextAttemptAtEpochMs = now,
                    updatedAtEpochMs = now,
                    lastError = "Interrupted by process restart",
                )
            } else {
                task
            }
        }
        return changed
    }

    override suspend fun updateProgress(
        idempotencyKey: String,
        serverUploadId: String?,
        confirmedOffset: Long,
        now: Long,
    ): Int = update(idempotencyKey) { task ->
        task.takeIf { it.status == UploadTaskStatus.UPLOADING }?.copy(
            serverUploadId = serverUploadId ?: task.serverUploadId,
            confirmedOffset = confirmedOffset,
            updatedAtEpochMs = now,
        )
    }

    override suspend fun markRetry(
        idempotencyKey: String,
        nextAttemptAtEpochMs: Long,
        errorText: String?,
        now: Long,
    ): Int = update(idempotencyKey) { task ->
        task.takeIf { it.status == UploadTaskStatus.UPLOADING }?.copy(
            status = UploadTaskStatus.RETRY_WAIT,
            attemptCount = task.attemptCount + 1,
            nextAttemptAtEpochMs = nextAttemptAtEpochMs,
            lastError = errorText,
            updatedAtEpochMs = now,
        )
    }

    override suspend fun markCompleted(idempotencyKey: String, now: Long): Int =
        update(idempotencyKey) { task ->
            task.takeIf { it.status == UploadTaskStatus.UPLOADING }?.copy(
                status = UploadTaskStatus.COMPLETED,
                confirmedOffset = task.totalSize,
                lastError = null,
                updatedAtEpochMs = now,
            )
        }

    override suspend fun markFailed(
        idempotencyKey: String,
        errorText: String?,
        now: Long,
    ): Int = update(idempotencyKey) { task ->
        task.takeIf { it.status == UploadTaskStatus.UPLOADING }?.copy(
            status = UploadTaskStatus.FAILED,
            lastError = errorText,
            updatedAtEpochMs = now,
        )
    }

    private fun update(
        idempotencyKey: String,
        transform: (UploadTaskEntity) -> UploadTaskEntity?,
    ): Int {
        val current = tasks[idempotencyKey] ?: return 0
        val updated = transform(current) ?: return 0
        tasks[idempotencyKey] = updated
        return 1
    }
}
