package com.labours.communicaterecording.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.labours.communicaterecording.scan.ContentResolverCandidateInspector
import com.labours.communicaterecording.scan.RecordingScanner
import com.labours.communicaterecording.settings.OemRecordingSettingsStore
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import com.labours.communicaterecording.source.SafOemRecordingSource
import com.labours.communicaterecording.uploadqueue.UploadDatabase
import com.labours.communicaterecording.uploadqueue.UploadTaskRepositoryImpl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

class RecordingScanWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val context = applicationContext
            val oemSettingsStore = OemRecordingSettingsStore(context)
            val recordingSource = SafOemRecordingSource(context, oemSettingsStore)

            val database = UploadDatabase.getInstance(context)
            val repository = UploadTaskRepositoryImpl(database.uploadTaskDao())
            val connectionSettingsStore = UploadConnectionSettingsStore(context)
            val inspector = ContentResolverCandidateInspector(context)

            val scanner = RecordingScanner(
                source = recordingSource,
                repository = repository,
                connectionSettingsStore = connectionSettingsStore,
                inspector = inspector,
            )

            val result = withContext(Dispatchers.IO) {
                scanner.scan()
            }

            if (result.shouldEnqueueUploadWorker) {
                RecordingScheduler.enqueueUploadQueueWork(context)
            }

            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Background scan worker returns success without retry spinning on unhandled errors
            Result.success()
        }
    }
}
