package com.labours.communicaterecording.uploadqueue

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "upload_tasks",
    indices = [
        Index(value = ["contentUri"], unique = true),
        Index(value = ["status", "nextAttemptAtEpochMs", "createdAtEpochMs"]),
    ]
)
data class UploadTaskEntity(
    @PrimaryKey
    val idempotencyKey: String,
    val contentUri: String,
    val originalFilename: String,
    val contentType: String,
    val totalSize: Long,
    val contentSha256: String,
    val sourceModifiedAtEpochMs: Long? = null,
    val serverUploadId: String? = null,
    val confirmedOffset: Long = 0L,
    val status: UploadTaskStatus = UploadTaskStatus.PENDING,
    val attemptCount: Int = 0,
    val nextAttemptAtEpochMs: Long = 0L,
    val lastError: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
) {
    init {
        require(totalSize > 0) {
            "totalSize must be > 0, was $totalSize"
        }
        require(confirmedOffset in 0..totalSize) {
            "confirmedOffset ($confirmedOffset) must be between 0 and totalSize ($totalSize)"
        }
        require(HEX_64_REGEX.matches(idempotencyKey)) {
            "idempotencyKey must be 64 lowercase hex characters, was '$idempotencyKey'"
        }
        require(HEX_64_REGEX.matches(contentSha256)) {
            "contentSha256 must be 64 lowercase hex characters, was '$contentSha256'"
        }
    }

    companion object {
        private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
    }
}
