package com.labours.communicaterecording.matcher

import com.labours.communicaterecording.normalizer.PhoneNumberNormalizer
import kotlin.math.abs

/**
 * 通话记录候选项。
 */
data class CallRecordCandidate(
    val id: String,
    val phoneNumber: String,
    val endTimeMillis: Long,
    val durationSeconds: Int,
)

/**
 * 录音文件候选项。
 */
data class RecordingCandidate(
    val filePath: String,
    val phoneNumber: String? = null,
    val endTimeMillis: Long? = null,
    val durationSeconds: Int? = null,
    val fileName: String = filePath.substringAfterLast('/').substringAfterLast('\\'),
)

/**
 * 匹配结果密封类。
 */
sealed class MatchResult {
    /** 成功匹配 */
    data class Matched(
        val callRecord: CallRecordCandidate,
        val recording: RecordingCandidate,
        val score: Double,
    ) : MatchResult()

    /** 无候选满足阈值 */
    data class Unmatched(
        val callRecord: CallRecordCandidate,
        val reason: String,
    ) : MatchResult()

    /** 多个候选得分接近，无法确定 */
    data class Ambiguous(
        val callRecord: CallRecordCandidate,
        val topCandidates: List<Pair<RecordingCandidate, Double>>,
    ) : MatchResult()
}

/**
 * OEM 录音匹配器。
 *
 * 对每个通话记录，在录音候选列表中评分并选出最佳匹配。
 * 不硬编码任何录音目录路径。
 *
 * 评分维度：
 * 1. 号码一致性（归一化后完全相等）—— 40 分
 * 2. 结束时间差（越小越好）—— 最高 30 分
 * 3. 时长差（越小越好）—— 最高 20 分
 * 4. 文件名中包含号码证据 —— 10 分
 */
class OemRecordingMatcher(
    val threshold: Double = 50.0,
    val margin: Double = 10.0,
    val endTimeDeltaMaxMs: Long = 30_000L,
    val durationDeltaMaxSec: Int = 10,
) {

    /**
     * 为单条通话记录在录音候选列表中寻找匹配。
     */
    fun match(
        callRecord: CallRecordCandidate,
        recordings: List<RecordingCandidate>,
    ): MatchResult {
        if (recordings.isEmpty()) {
            return MatchResult.Unmatched(callRecord, "no recording candidates")
        }

        val scored = recordings.map { rec ->
            rec to score(callRecord, rec)
        }.sortedByDescending { it.second }

        val (bestRec, bestScore) = scored.first()

        if (bestScore < threshold) {
            return MatchResult.Unmatched(callRecord, "best score $bestScore < threshold $threshold")
        }

        if (scored.size >= 2) {
            val secondScore = scored[1].second
            if (bestScore - secondScore < margin) {
                return MatchResult.Ambiguous(callRecord, scored.take(2))
            }
        }

        return MatchResult.Matched(callRecord, bestRec, bestScore)
    }

    internal fun score(call: CallRecordCandidate, rec: RecordingCandidate): Double {
        var s = 0.0
        val normalizedCallNumber = PhoneNumberNormalizer.normalize(call.phoneNumber)

        // 1. 号码一致性 (40 分)
        val normalizedRecNumber = rec.phoneNumber?.let { PhoneNumberNormalizer.normalize(it) }
        if (!normalizedRecNumber.isNullOrEmpty() && normalizedCallNumber == normalizedRecNumber) {
            s += 40.0
        }

        // 2. 结束时间差 (最高 30 分)
        if (rec.endTimeMillis != null) {
            val delta = abs(call.endTimeMillis - rec.endTimeMillis)
            if (delta <= endTimeDeltaMaxMs) {
                s += 30.0 * (1.0 - delta.toDouble() / endTimeDeltaMaxMs)
            }
        }

        // 3. 时长差 (最高 20 分)
        if (rec.durationSeconds != null) {
            val delta = abs(call.durationSeconds - rec.durationSeconds)
            if (delta <= durationDeltaMaxSec) {
                s += 20.0 * (1.0 - delta.toDouble() / durationDeltaMaxSec)
            }
        }

        // 4. 文件名中包含号码证据 (10 分)
        if (normalizedCallNumber.isNotEmpty() && rec.fileName.contains(normalizedCallNumber)) {
            s += 10.0
        }

        return s
    }
}
