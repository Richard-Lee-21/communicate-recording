package com.labours.communicaterecording.discovery

/**
 * 纯 Kotlin 音频文件分类器。
 *
 * 优先识别以 `audio/` 开头的 MIME 类型；当内容提供方只返回通用 MIME 类型时，
 * 再使用保守的扩展名白名单兜底。
 */
object AudioFileClassifier {

    private val audioExtensions = setOf(
        "mp3",
        "m4a",
        "wav",
        "aac",
        "amr",
        "3gp",
        "3gpp",
        "ogg",
        "flac",
        "opus",
        "wma",
        "caf",
        "awb",
    )

    fun isAudioFile(mimeType: String?, fileName: String?): Boolean {
        if (!mimeType.isNullOrBlank() && mimeType.startsWith("audio/", ignoreCase = true)) {
            return true
        }

        if (fileName.isNullOrBlank()) {
            return false
        }

        val extension = fileName.substringAfterLast('.', "").lowercase()
        return extension.isNotEmpty() && extension in audioExtensions
    }
}
