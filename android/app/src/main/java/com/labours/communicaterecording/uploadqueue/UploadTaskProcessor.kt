package com.labours.communicaterecording.uploadqueue

import com.labours.communicaterecording.network.CreateOrResumeRequest
import com.labours.communicaterecording.network.ResumableUploadApi
import com.labours.communicaterecording.network.ServerUploadSession
import com.labours.communicaterecording.network.UploadApiException
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

class UploadTaskProcessor(
    private val repository: UploadTaskRepository,
    private val api: ResumableUploadApi,
    private val contentSource: UploadContentSource,
    private val connectionSettingsStore: UploadConnectionSettingsStore,
    private val retryPolicy: UploadRetryPolicy = UploadRetryPolicy(),
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun processTask(task: UploadTaskEntity): ProcessResult = withContext(Dispatchers.IO) {
        require(task.status == UploadTaskStatus.UPLOADING) {
            "Task must be in UPLOADING status, was ${task.status}"
        }

        val now = timeProvider()

        // 1. Require connection settings
        val settings = connectionSettingsStore.getSettings()
        if (settings == null) {
            val nextAttempt = retryPolicy.calculateNextAttemptEpochMs(task.attemptCount + 1, now)
            repository.markRetry(
                idempotencyKey = task.idempotencyKey,
                nextAttemptAtEpochMs = nextAttempt,
                errorText = "Missing connection settings",
                nowEpochMs = now,
            )
            return@withContext ProcessResult.RETRY_SCHEDULED
        }

        val baseUrl = try {
            UploadConnectionSettingsStore.normalizeAndValidateBaseUrl(settings.baseUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext handlePermanentError(task, "Invalid connection settings", now)
        }

        val deviceUuid = try {
            UploadConnectionSettingsStore.normalizeAndValidateUuid(settings.deviceUuid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext handlePermanentError(task, "Invalid connection settings", now)
        }

        // 2. Create or resume session
        var serverUploadId = task.serverUploadId
        var currentOffset = task.confirmedOffset
        var session: ServerUploadSession

        try {
            if (serverUploadId == null) {
                session = api.createOrResume(
                    baseUrl = baseUrl,
                    request = CreateOrResumeRequest(
                        deviceId = deviceUuid,
                        idempotencyKey = task.idempotencyKey,
                        contentSha256 = task.contentSha256,
                        totalSize = task.totalSize,
                        originalFilename = task.originalFilename,
                        contentType = task.contentType,
                    ),
                )
                validateSession(session = session, expectedDeviceId = deviceUuid, task = task, expectedUploadId = null)
                serverUploadId = session.id
                currentOffset = session.receivedBytes
            } else {
                session = api.getStatus(baseUrl = baseUrl, uploadId = serverUploadId)
                validateSession(session = session, expectedDeviceId = deviceUuid, task = task, expectedUploadId = serverUploadId)
                currentOffset = session.receivedBytes
            }

            // Reconcile and persist server id/received_bytes before reading local bytes
            repository.updateProgress(
                idempotencyKey = task.idempotencyKey,
                serverUploadId = serverUploadId,
                confirmedOffset = currentOffset,
                nowEpochMs = now,
            )

            if (session.isCompleted) {
                repository.markCompleted(idempotencyKey = task.idempotencyKey, nowEpochMs = now)
                return@withContext ProcessResult.COMPLETED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UploadApiException) {
            return@withContext handleApiException(task, e, now)
        } catch (e: IOException) {
            return@withContext handleRetryableError(task, "Network error", now)
        } catch (e: Exception) {
            return@withContext handlePermanentError(task, "Failed to create or query session", now)
        }

        // 3. Sequentially upload 1 MiB chunks from confirmed offset using a single stream
        var reconciliationCount = 0
        var stream: UploadContentStream? = null

        stream = try {
            contentSource.openStream(task.contentUri, currentOffset)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext handlePermanentError(task, "Content inaccessible or truncated", now)
        }

        try {
            while (currentOffset < task.totalSize) {
                val bytesToRead = minOf(CHUNK_SIZE_BYTES.toLong(), task.totalSize - currentOffset).toInt()

                val chunk: ByteArray = try {
                    val activeStream = stream ?: contentSource.openStream(task.contentUri, currentOffset).also { stream = it }
                    activeStream.readChunk(bytesToRead)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withContext handlePermanentError(task, "Content inaccessible or truncated", now)
                }

                if (chunk.size != bytesToRead) {
                    return@withContext handlePermanentError(task, "Content inaccessible or truncated", now)
                }

                try {
                    val chunkStartOffset = currentOffset
                    session = api.uploadChunk(
                        baseUrl = baseUrl,
                        uploadId = serverUploadId,
                        offset = chunkStartOffset,
                        chunkData = chunk,
                    )
                    validateSession(session = session, expectedDeviceId = deviceUuid, task = task, expectedUploadId = serverUploadId)
                    require(!session.isCompleted) { "Chunk endpoint returned completed session" }
                    require(session.receivedBytes == chunkStartOffset + chunk.size) {
                        "Chunk endpoint returned invalid progress"
                    }
                    currentOffset = session.receivedBytes

                    repository.updateProgress(
                        idempotencyKey = task.idempotencyKey,
                        serverUploadId = serverUploadId,
                        confirmedOffset = currentOffset,
                        nowEpochMs = now,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UploadApiException) {
                    if ((e.isOffsetMismatch || e.expectedOffset != null) && reconciliationCount < MAX_RECONCILIATIONS) {
                        reconciliationCount++
                        try {
                            stream?.close()
                        } catch (_: Exception) {}
                        stream = null

                        val statusSession = try {
                            api.getStatus(baseUrl, serverUploadId)
                        } catch (statusEx: CancellationException) {
                            throw statusEx
                        } catch (statusEx: UploadApiException) {
                            return@withContext handleApiException(task, statusEx, now)
                        } catch (statusEx: IOException) {
                            return@withContext handleRetryableError(task, "Network error", now)
                        } catch (statusEx: Exception) {
                            return@withContext handlePermanentError(
                                task,
                                "Failed to query session during reconciliation",
                                now,
                            )
                        }

                        try {
                            validateSession(statusSession, deviceUuid, task, serverUploadId)
                        } catch (statusEx: CancellationException) {
                            throw statusEx
                        } catch (statusEx: Exception) {
                            return@withContext handlePermanentError(task, "Invalid session during reconciliation", now)
                        }

                        if (statusSession.isCompleted) {
                            repository.markCompleted(idempotencyKey = task.idempotencyKey, nowEpochMs = now)
                            return@withContext ProcessResult.COMPLETED
                        }

                        val serverOffset = statusSession.receivedBytes
                        if (serverOffset !in 0..task.totalSize) {
                            return@withContext handlePermanentError(task, "Invalid server offset during reconciliation", now)
                        }

                        currentOffset = serverOffset
                        repository.updateProgress(
                            idempotencyKey = task.idempotencyKey,
                            serverUploadId = serverUploadId,
                            confirmedOffset = currentOffset,
                            nowEpochMs = now,
                        )
                        stream = try {
                            contentSource.openStream(task.contentUri, currentOffset)
                        } catch (streamEx: CancellationException) {
                            throw streamEx
                        } catch (streamEx: Exception) {
                            return@withContext handlePermanentError(task, "Content inaccessible or truncated", now)
                        }
                        continue
                    } else {
                        return@withContext handleApiException(task, e, now)
                    }
                } catch (e: IOException) {
                    return@withContext handleRetryableError(task, "Network error", now)
                } catch (e: Exception) {
                    return@withContext handlePermanentError(task, "Unexpected upload chunk error", now)
                }
            }
        } finally {
            try {
                stream?.close()
            } catch (_: Exception) {}
        }

        // 4. Mandatory complete upload session
        try {
            val completedSession = api.complete(baseUrl = baseUrl, uploadId = serverUploadId)
            validateSession(completedSession, deviceUuid, task, serverUploadId)
            require(completedSession.isCompleted) { "Session status must be COMPLETED after complete endpoint" }
            repository.markCompleted(idempotencyKey = task.idempotencyKey, nowEpochMs = now)
            return@withContext ProcessResult.COMPLETED
        } catch (e: CancellationException) {
            throw e
        } catch (e: UploadApiException) {
            return@withContext handleApiException(task, e, now)
        } catch (e: IOException) {
            return@withContext handleRetryableError(task, "Network error", now)
        } catch (e: Exception) {
            return@withContext handlePermanentError(task, "Failed to complete upload session", now)
        }
    }

    private fun validateSession(
        session: ServerUploadSession,
        expectedDeviceId: String,
        task: UploadTaskEntity,
        expectedUploadId: String?,
    ) {
        require(session.id.isNotBlank()) { "Session ID cannot be blank" }
        if (expectedUploadId != null) {
            require(session.id == expectedUploadId) { "Session ID mismatch" }
        }
        require(session.deviceId == expectedDeviceId) { "Device ID mismatch" }
        require(session.idempotencyKey == task.idempotencyKey) { "Idempotency key mismatch" }
        require(session.contentSha256.equals(task.contentSha256, ignoreCase = true)) { "Content SHA256 mismatch" }
        require(session.totalSize == task.totalSize) { "Total size mismatch" }
        require(session.receivedBytes in 0..task.totalSize) { "Received bytes out of range" }

        val statusUpper = session.status.uppercase(Locale.ROOT)
        require(statusUpper == "PENDING" || statusUpper == "COMPLETED") { "Invalid session status" }

        if (statusUpper == "COMPLETED") {
            require(session.receivedBytes == task.totalSize) { "Completed session receivedBytes must equal totalSize" }
        }
    }

    private suspend fun handleApiException(
        task: UploadTaskEntity,
        e: UploadApiException,
        now: Long,
    ): ProcessResult {
        return if (e.isRetryable) {
            val category = when {
                e.statusCode in 500..599 -> "Server error"
                e.statusCode == 429 -> "Rate limit exceeded"
                e.statusCode == 408 -> "Request timeout"
                else -> "Network error"
            }
            handleRetryableError(task, category, now)
        } else {
            val category = if (e.statusCode != null) "HTTP error ${e.statusCode}" else "Protocol error"
            handlePermanentError(task, category, now)
        }
    }

    private suspend fun handleRetryableError(
        task: UploadTaskEntity,
        errorCategory: String,
        now: Long,
    ): ProcessResult {
        val nextAttempt = retryPolicy.calculateNextAttemptEpochMs(task.attemptCount + 1, now)
        repository.markRetry(
            idempotencyKey = task.idempotencyKey,
            nextAttemptAtEpochMs = nextAttempt,
            errorText = errorCategory,
            nowEpochMs = now,
        )
        return ProcessResult.RETRY_SCHEDULED
    }

    private suspend fun handlePermanentError(
        task: UploadTaskEntity,
        errorCategory: String,
        now: Long,
    ): ProcessResult {
        repository.markFailed(
            idempotencyKey = task.idempotencyKey,
            errorText = errorCategory,
            nowEpochMs = now,
        )
        return ProcessResult.FAILED
    }

    companion object {
        private const val CHUNK_SIZE_BYTES = 1024 * 1024 // 1 MiB
        private const val MAX_RECONCILIATIONS = 3
    }
}
