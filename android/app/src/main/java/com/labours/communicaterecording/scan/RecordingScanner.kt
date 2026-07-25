package com.labours.communicaterecording.scan

import com.labours.communicaterecording.idempotency.IdempotencyKeyFactory
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import com.labours.communicaterecording.source.OemRecordingSource
import com.labours.communicaterecording.uploadqueue.UploadTaskEntity
import com.labours.communicaterecording.uploadqueue.UploadTaskRepository
import com.labours.communicaterecording.uploadqueue.UploadTaskStatus
import kotlin.coroutines.cancellation.CancellationException

data class ScanResult(
    val skipped: Boolean,
    val candidatesFound: Int,
    val newTasksEnqueued: Int,
    val shouldEnqueueUploadWorker: Boolean,
)

class RecordingScanner(
    private val source: OemRecordingSource,
    private val repository: UploadTaskRepository,
    private val connectionSettingsStore: UploadConnectionSettingsStore,
    private val inspector: CandidateInspector,
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun scan(): ScanResult {
        if (!source.isConfigured) {
            val nonTerminalCount = repository.countNonTerminalTasks()
            return ScanResult(
                skipped = true,
                candidatesFound = 0,
                newTasksEnqueued = 0,
                shouldEnqueueUploadWorker = nonTerminalCount > 0,
            )
        }

        val settings = connectionSettingsStore.getSettings()
        if (settings == null) {
            val nonTerminalCount = repository.countNonTerminalTasks()
            return ScanResult(
                skipped = true,
                candidatesFound = 0,
                newTasksEnqueued = 0,
                shouldEnqueueUploadWorker = nonTerminalCount > 0,
            )
        }

        val candidates = source.queryRecordings(0L, Long.MAX_VALUE)
        val now = timeProvider()
        var newEnqueuedCount = 0

        for (candidate in candidates) {
            try {
                // 1. Dedupe-before-hash: check if repository already has this content URI
                val existing = repository.getTaskByContentUri(candidate.filePath)
                if (existing != null) {
                    continue
                }

                // 2. Skip files modified within the last 2 minutes
                val modifiedAt = candidate.endTimeMillis
                if (modifiedAt != null && modifiedAt > 0L && (now - modifiedAt) < RECENT_FILE_THRESHOLD_MS) {
                    continue
                }

                // 3. Open and inspect candidate file
                val inspection = inspector.inspectCandidate(
                    contentUri = candidate.filePath,
                    fallbackFileName = candidate.fileName,
                ) ?: continue

                if (inspection.totalSize <= 0L) {
                    continue
                }

                // 4. Generate stable 64-hex idempotency key
                val idempotencyKey = IdempotencyKeyFactory.create(
                    deviceId = settings.deviceUuid,
                    sourceType = SOURCE_TYPE_OEM_RECORDING,
                    metadata = mapOf(
                        "content_sha256" to inspection.contentSha256,
                        "content_uri" to candidate.filePath,
                        "modified_at" to (candidate.endTimeMillis ?: 0L).toString(),
                        "total_size" to inspection.totalSize.toString(),
                    ),
                )

                // 5. Build and enqueue task PENDING
                val task = UploadTaskEntity(
                    idempotencyKey = idempotencyKey,
                    contentUri = candidate.filePath,
                    originalFilename = inspection.safeFilename,
                    contentType = inspection.contentType,
                    totalSize = inspection.totalSize,
                    contentSha256 = inspection.contentSha256,
                    sourceModifiedAtEpochMs = candidate.endTimeMillis,
                    status = UploadTaskStatus.PENDING,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                )

                val enqueued = repository.enqueue(task)
                if (enqueued) {
                    newEnqueuedCount++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Safe exception handling: one candidate failure must not abort the rest.
                // Do not log or store private URI or raw paths.
                continue
            }
        }

        val nonTerminalTasksCount = repository.countNonTerminalTasks()
        val shouldEnqueueUploadWorker = newEnqueuedCount > 0 || nonTerminalTasksCount > 0

        return ScanResult(
            skipped = false,
            candidatesFound = candidates.size,
            newTasksEnqueued = newEnqueuedCount,
            shouldEnqueueUploadWorker = shouldEnqueueUploadWorker,
        )
    }

    companion object {
        const val RECENT_FILE_THRESHOLD_MS = 2 * 60 * 1000L // 2 minutes
        const val SOURCE_TYPE_OEM_RECORDING = "oem_recording"
    }
}
