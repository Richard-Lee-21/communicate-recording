package com.labours.communicaterecording.uploadqueue

class UploadTaskRepositoryImpl(
    private val dao: UploadTaskDao,
) : UploadTaskRepository {

    override suspend fun enqueue(task: UploadTaskEntity): Boolean {
        val rowId = dao.insertTask(task)
        return rowId != -1L
    }

    override suspend fun getTaskById(idempotencyKey: String): UploadTaskEntity? {
        return dao.getTaskByIdempotencyKey(idempotencyKey)
    }

    override suspend fun getTaskByContentUri(contentUri: String): UploadTaskEntity? {
        return dao.getTaskByContentUri(contentUri)
    }

    override suspend fun getNonTerminalTasks(): List<UploadTaskEntity> {
        return dao.getNonTerminalTasks()
    }

    override suspend fun countNonTerminalTasks(): Int {
        return dao.countNonTerminalTasks()
    }

    override suspend fun claimNextReady(nowEpochMs: Long): UploadTaskEntity? {
        return dao.claimNextReady(nowEpochMs)
    }

    override suspend fun resetInterrupted(nowEpochMs: Long): Int {
        return dao.resetInterrupted(nowEpochMs)
    }

    override suspend fun updateProgress(
        idempotencyKey: String,
        serverUploadId: String?,
        confirmedOffset: Long,
        nowEpochMs: Long,
    ): Boolean {
        val existing = dao.getTaskByIdempotencyKey(idempotencyKey) ?: return false
        require(confirmedOffset in 0..existing.totalSize) {
            "confirmedOffset ($confirmedOffset) must be between 0 and totalSize (${existing.totalSize})"
        }
        val updatedRows = dao.updateProgress(
            idempotencyKey = idempotencyKey,
            serverUploadId = serverUploadId,
            confirmedOffset = confirmedOffset,
            now = nowEpochMs,
        )
        return updatedRows > 0
    }

    override suspend fun markRetry(
        idempotencyKey: String,
        nextAttemptAtEpochMs: Long,
        errorText: String?,
        nowEpochMs: Long,
    ): Boolean {
        val safeError = sanitizeErrorText(errorText)
        val updatedRows = dao.markRetry(
            idempotencyKey = idempotencyKey,
            nextAttemptAtEpochMs = nextAttemptAtEpochMs,
            errorText = safeError,
            now = nowEpochMs,
        )
        return updatedRows > 0
    }

    override suspend fun markCompleted(idempotencyKey: String, nowEpochMs: Long): Boolean {
        val updatedRows = dao.markCompleted(idempotencyKey, nowEpochMs)
        return updatedRows > 0
    }

    override suspend fun markFailed(
        idempotencyKey: String,
        errorText: String?,
        nowEpochMs: Long,
    ): Boolean {
        val safeError = sanitizeErrorText(errorText)
        val updatedRows = dao.markFailed(
            idempotencyKey = idempotencyKey,
            errorText = safeError,
            now = nowEpochMs,
        )
        return updatedRows > 0
    }

    private fun sanitizeErrorText(errorText: String?): String? {
        if (errorText == null) return null
        val trimmed = errorText.trim()
        return if (trimmed.length > MAX_ERROR_TEXT_LENGTH) {
            trimmed.take(MAX_ERROR_TEXT_LENGTH)
        } else {
            trimmed
        }
    }

    companion object {
        private const val MAX_ERROR_TEXT_LENGTH = 1000
    }
}
