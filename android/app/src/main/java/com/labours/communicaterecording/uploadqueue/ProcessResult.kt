package com.labours.communicaterecording.uploadqueue

enum class ProcessResult {
    COMPLETED,
    RETRY_SCHEDULED,
    FAILED,
}
