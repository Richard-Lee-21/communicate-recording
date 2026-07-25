package com.labours.communicaterecording.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import java.util.concurrent.TimeUnit

object RecordingScheduler {

    const val PERIODIC_SCAN_WORK_NAME = "periodic_recording_scan"
    const val IMMEDIATE_SCAN_WORK_NAME = "immediate_recording_scan"
    const val UPLOAD_QUEUE_WORK_NAME = "upload_queue_work"

    const val PERIODIC_SCAN_INTERVAL_MINUTES = 30L
    const val INITIAL_BACKOFF_MILLIS = WorkRequest.MIN_BACKOFF_MILLIS // 10,000 ms

    fun schedulePeriodicScan(context: Context) {
        val request = PeriodicWorkRequestBuilder<RecordingScanWorker>(
            PERIODIC_SCAN_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        ).build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_SCAN_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun scheduleImmediateScan(context: Context) {
        val request = OneTimeWorkRequestBuilder<RecordingScanWorker>()
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_SCAN_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueUploadQueueWork(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<UploadQueueWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                INITIAL_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS,
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            UPLOAD_QUEUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }
}
