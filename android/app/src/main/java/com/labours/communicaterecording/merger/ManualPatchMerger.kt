package com.labours.communicaterecording.merger

/**
 * AI 字段更新补丁合并器。
 *
 * 仅对"未锁定"的字段应用 AI 建议的更新值。
 * 对"已锁定"的字段，将更新值记录为冲突/建议，不覆盖原值。
 */
object ManualPatchMerger {

    /**
     * 合并结果。
     *
     * @property applied 成功应用的字段 → 新值
     * @property conflicts 被锁定而跳过的字段 → 建议值
     */
    data class MergeResult(
        val applied: Map<String, String>,
        val conflicts: Map<String, Suggestion>,
    )

    /**
     * 冲突建议。
     *
     * @property currentValue 当前值（已锁定）
     * @property suggestedValue AI 建议的新值
     */
    data class Suggestion(
        val currentValue: String,
        val suggestedValue: String,
    )

    /**
     * 应用补丁。
     *
     * @param currentValues 当前字段值
     * @param lockedKeys 已锁定的字段名集合
     * @param patch AI 建议的字段更新（key → newValue）
     * @return 合并结果
     */
    fun apply(
        currentValues: Map<String, String>,
        lockedKeys: Set<String>,
        patch: Map<String, String>,
    ): MergeResult {
        val applied = mutableMapOf<String, String>()
        val conflicts = mutableMapOf<String, Suggestion>()

        for ((key, newValue) in patch) {
            if (key in lockedKeys) {
                val currentValue = currentValues[key] ?: ""
                conflicts[key] = Suggestion(
                    currentValue = currentValue,
                    suggestedValue = newValue,
                )
            } else {
                applied[key] = newValue
            }
        }

        return MergeResult(applied = applied, conflicts = conflicts)
    }
}
