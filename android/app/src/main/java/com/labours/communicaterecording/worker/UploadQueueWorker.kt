package com.labours.communicaterecording.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.labours.communicaterecording.network.OkHttpResumableUploadApi
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import com.labours.communicaterecording.uploadqueue.ContentResolverUploadContentSource
import com.labours.communicaterecording.uploadqueue.ProcessResult
import com.labours.communicaterecording.uploadqueue.UploadDatabase
import com.labours.communicaterecording.uploadqueue.UploadTaskProcessor
import com.labours.communicaterecording.uploadqueue.UploadTaskRepositoryImpl
import okhttp3.OkHttpClient
import kotlin.coroutines.cancellation.CancellationException

class UploadQueueWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val context = applicationContext
            val connectionSettingsStore = UploadConnectionSettingsStore(context)
            val settings = connectionSettingsStore.getSettings()

            // If connection settings are missing, return success without retry spinning
            if (settings == null) {
                return Result.success()
            }

            val database = UploadDatabase.getInstance(context)
            val repository = UploadTaskRepositoryImpl(database.uploadTaskDao())
            val contentSource = ContentResolverUploadContentSource(context)
            val okHttpClient = OkHttpClient()
            val api = OkHttpResumableUploadApi(okHttpClient)
            val processor = UploadTaskProcessor(
                repository = repository,
                api = api,
                contentSource = contentSource,
                connectionSettingsStore = connectionSettingsStore,
            )

            // Before processing, reset interrupted UPLOADING tasks
            repository.resetInterrupted(System.currentTimeMillis())

            var processedCount = 0
            while (processedCount < MAX_TASKS_PER_RUN) {
                val now = System.currentTimeMillis()
                val task = repository.claimNextReady(now) ?: break

                val processResult = try {
                    processor.processTask(task)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    val retryAt = System.currentTimeMillis() + UNEXPECTED_ERROR_RETRY_DELAY_MS
                    repository.markRetry(
                        idempotencyKey = task.idempotencyKey,
                        nextAttemptAtEpochMs = retryAt,
                        errorText = "Unexpected processing error",
                        nowEpochMs = System.currentTimeMillis(),
                    )
                    return Result.retry()
                }

                if (processResult == ProcessResult.RETRY_SCHEDULED) {
                    return Result.retry()
                }

                processedCount++
            }

            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.success()
        }
    }

    companion object {
        const val MAX_TASKS_PER_RUN = 20
        private const val UNEXPECTED_ERROR_RETRY_DELAY_MS = 30_000L
    }
}
