package com.labours.communicaterecording.bootstrap

import android.app.Application
import com.labours.communicaterecording.worker.RecordingScheduler

class RecordingApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        RecordingScheduler.schedulePeriodicScan(this)
        RecordingScheduler.scheduleImmediateScan(this)
    }
}
