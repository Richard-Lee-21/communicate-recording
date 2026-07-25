package com.labours.communicaterecording.uploadqueue

enum class UploadTaskStatus {
    PENDING,
    UPLOADING,
    RETRY_WAIT,
    COMPLETED,
    FAILED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED

    val isClaimable: Boolean
        get() = this == PENDING || this == RETRY_WAIT
}
