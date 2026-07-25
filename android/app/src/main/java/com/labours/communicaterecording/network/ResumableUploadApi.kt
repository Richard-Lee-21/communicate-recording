package com.labours.communicaterecording.network

interface ResumableUploadApi {
    @Throws(UploadApiException::class)
    suspend fun createOrResume(baseUrl: String, request: CreateOrResumeRequest): ServerUploadSession

    @Throws(UploadApiException::class)
    suspend fun getStatus(baseUrl: String, uploadId: String): ServerUploadSession

    @Throws(UploadApiException::class)
    suspend fun uploadChunk(
        baseUrl: String,
        uploadId: String,
        offset: Long,
        chunkData: ByteArray,
    ): ServerUploadSession

    @Throws(UploadApiException::class)
    suspend fun complete(baseUrl: String, uploadId: String): ServerUploadSession
}
