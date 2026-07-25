package com.labours.communicaterecording.worker

import androidx.work.WorkRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingSchedulerTest {

    @Test
    fun `scheduler unique work names match requirements`() {
        assertEquals("periodic_recording_scan", RecordingScheduler.PERIODIC_SCAN_WORK_NAME)
        assertEquals("immediate_recording_scan", RecordingScheduler.IMMEDIATE_SCAN_WORK_NAME)
        assertEquals("upload_queue_work", RecordingScheduler.UPLOAD_QUEUE_WORK_NAME)
    }

    @Test
    fun `periodic scan interval is 30 minutes`() {
        assertEquals(30L, RecordingScheduler.PERIODIC_SCAN_INTERVAL_MINUTES)
    }

    @Test
    fun `initial backoff is no lower than platform minimum`() {
        assertTrue(RecordingScheduler.INITIAL_BACKOFF_MILLIS >= WorkRequest.MIN_BACKOFF_MILLIS)
    }
}
