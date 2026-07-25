package com.labours.communicaterecording.network

import com.google.gson.annotations.SerializedName

data class CreateOrResumeRequest(
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("idempotency_key") val idempotencyKey: String,
    @SerializedName("content_sha256") val contentSha256: String,
    @SerializedName("total_size") val totalSize: Long,
    @SerializedName("original_filename") val originalFilename: String,
    @SerializedName("content_type") val contentType: String,
)
