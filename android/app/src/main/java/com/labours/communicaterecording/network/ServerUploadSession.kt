package com.labours.communicaterecording.network

import com.google.gson.annotations.SerializedName

data class ServerUploadSession(
    @SerializedName("id") val id: String,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("idempotency_key") val idempotencyKey: String,
    @SerializedName("content_sha256") val contentSha256: String,
    @SerializedName("total_size") val totalSize: Long,
    @SerializedName("received_bytes") val receivedBytes: Long,
    @SerializedName("original_filename") val originalFilename: String,
    @SerializedName("content_type") val contentType: String,
    @SerializedName("status") val status: String,
    @SerializedName("created_at") val createdAt: String,
    @SerializedName("updated_at") val updatedAt: String,
    @SerializedName("completed_at") val completedAt: String? = null,
) {
    val isCompleted: Boolean
        get() = status.equals("COMPLETED", ignoreCase = true)
}
