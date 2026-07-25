package com.labours.communicaterecording.normalizer

/**
 * 中国手机号码归一化工具。
 *
 * - 去除空格、连字符、圆点等标点
 * - 去除 +86 / 0086 国际前缀
 * - 短号码（如 110、10086）在去除标点后原样保留
 */
object PhoneNumberNormalizer {

    private val PUNCTUATION_REGEX = Regex("[\\s\\-.()+]+")

    /**
     * 归一化号码。返回去除标点和国际前缀后的纯数字字符串。
     * 空白或纯标点输入返回空字符串。
     */
    fun normalize(raw: String): String {
        // 1. 去除所有标点/空白
        val stripped = raw.replace(PUNCTUATION_REGEX, "")
        if (stripped.isEmpty()) return ""

        // 如果去除标点后不全是数字，原样返回（可能是特殊标识）
        if (!stripped.all { it.isDigit() }) return stripped

        // 2. 去除国际前缀
        val withoutPrefix = when {
            stripped.startsWith("0086") -> stripped.removePrefix("0086")
            stripped.startsWith("86") && stripped.length > 11 -> stripped.removePrefix("86")
            else -> stripped
        }

        // 防止前缀去除后变为空
        return withoutPrefix.ifEmpty { stripped }
    }
}
