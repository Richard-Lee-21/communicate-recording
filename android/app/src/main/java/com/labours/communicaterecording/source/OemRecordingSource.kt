package com.labours.communicaterecording.source

import com.labours.communicaterecording.matcher.RecordingCandidate

/**
 * OEM 录音来源抽象接口。
 *
 * 各厂商实现此接口，从各自录音存储中检索录音候选项。
 * 不假设或硬编码任何特定目录路径。
 */
interface OemRecordingSource {

    /** 来源名称，用于日志与调试 */
    val name: String

    /** 来源是否已正确配置并可用 */
    val isConfigured: Boolean

    /**
     * 检索指定时间范围内的录音候选项。
     *
     * @param startTimeMillis 起始时间戳（毫秒）
     * @param endTimeMillis 结束时间戳（毫秒）
     * @return 录音候选列表
     */
    fun queryRecordings(startTimeMillis: Long, endTimeMillis: Long): List<RecordingCandidate>
}
