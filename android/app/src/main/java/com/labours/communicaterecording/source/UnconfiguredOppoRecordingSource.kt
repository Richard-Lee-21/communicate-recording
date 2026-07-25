package com.labours.communicaterecording.source

import com.labours.communicaterecording.matcher.RecordingCandidate

/**
 * 未配置的 OPPO 录音来源。
 *
 * 始终返回空列表并报告"未配置"状态。
 * 不假设任何录音目录路径。
 */
class UnconfiguredOppoRecordingSource : OemRecordingSource {

    override val name: String = "OPPO (unconfigured)"

    /** 始终为 false，表示尚未配置 */
    override val isConfigured: Boolean = false

    /**
     * 因未配置，始终返回空列表。
     */
    override fun queryRecordings(startTimeMillis: Long, endTimeMillis: Long): List<RecordingCandidate> {
        return emptyList()
    }
}
