package com.labours.communicaterecording.network

class UploadApiException(
    message: String,
    val statusCode: Int? = null,
    val expectedOffset: Long? = null,
    val isRetryable: Boolean = computeRetryable(statusCode),
    cause: Throwable? = null,
) : Exception(message, cause) {

    val isOffsetMismatch: Boolean
        get() = statusCode == 409 && expectedOffset != null

    companion object {
        fun computeRetryable(statusCode: Int?): Boolean {
            if (statusCode == null) return true
            return when (statusCode) {
                408, 429 -> true
                in 500..599 -> true
                else -> false
            }
        }
    }
}
