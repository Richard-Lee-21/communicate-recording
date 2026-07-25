package com.labours.communicaterecording.source

import com.labours.communicaterecording.matcher.RecordingCandidate

/**
 * 测试用假录音来源。可预设返回的录音候选列表。
 */
class FakeOemRecordingSource(
    override val name: String = "FakeSource",
    private val recordings: List<RecordingCandidate> = emptyList(),
) : OemRecordingSource {

    override val isConfigured: Boolean = true

    override fun queryRecordings(startTimeMillis: Long, endTimeMillis: Long): List<RecordingCandidate> {
        return recordings.filter { rec ->
            val t = rec.endTimeMillis ?: return@filter true
            t in startTimeMillis..endTimeMillis
        }
    }
}
