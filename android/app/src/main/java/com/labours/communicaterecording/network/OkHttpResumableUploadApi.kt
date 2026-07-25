package com.labours.communicaterecording.network

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class OkHttpResumableUploadApi(
    private val client: OkHttpClient = OkHttpClient(),
    private val gson: Gson = Gson(),
) : ResumableUploadApi {

    override suspend fun createOrResume(
        baseUrl: String,
        request: CreateOrResumeRequest,
    ): ServerUploadSession = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "api/uploads/create-or-resume")
        val jsonBody = gson.toJson(request)
        val body = jsonBody.toRequestBody(MEDIA_TYPE_JSON)
        val httpRequest = Request.Builder()
            .url(url)
            .post(body)
            .build()

        executeRequest(httpRequest)
    }

    override suspend fun getStatus(
        baseUrl: String,
        uploadId: String,
    ): ServerUploadSession = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "api/uploads/$uploadId")
        val httpRequest = Request.Builder()
            .url(url)
            .get()
            .build()

        executeRequest(httpRequest)
    }

    override suspend fun uploadChunk(
        baseUrl: String,
        uploadId: String,
        offset: Long,
        chunkData: ByteArray,
    ): ServerUploadSession = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "api/uploads/$uploadId/chunks")
        val body = chunkData.toRequestBody(MEDIA_TYPE_OCTET_STREAM, 0, chunkData.size)
        val httpRequest = Request.Builder()
            .url(url)
            .header("Upload-Offset", offset.toString())
            .put(body)
            .build()

        executeRequest(httpRequest)
    }

    override suspend fun complete(
        baseUrl: String,
        uploadId: String,
    ): ServerUploadSession = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, "api/uploads/$uploadId/complete")
        val body = EMPTY_BYTE_ARRAY.toRequestBody(MEDIA_TYPE_JSON)
        val httpRequest = Request.Builder()
            .url(url)
            .post(body)
            .build()

        executeRequest(httpRequest)
    }

    private fun executeRequest(request: Request): ServerUploadSession {
        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val statusCode = response.code
                    val errorBody = readCappedErrorBody(response)
                    val expectedOffset = parseExpectedOffset(errorBody)
                    throw UploadApiException(
                        message = "HTTP call failed with code $statusCode",
                        statusCode = statusCode,
                        expectedOffset = expectedOffset,
                        isRetryable = UploadApiException.computeRetryable(statusCode),
                    )
                }

                val responseBodyStr = response.body?.string() ?: throw UploadApiException(
                    message = "Response body was null",
                    statusCode = response.code,
                    isRetryable = false,
                )

                return try {
                    gson.fromJson(responseBodyStr, ServerUploadSession::class.java)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    throw UploadApiException(
                        message = "Failed to parse response payload",
                        statusCode = response.code,
                        isRetryable = false,
                        cause = e,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UploadApiException) {
            throw e
        } catch (e: IOException) {
            throw UploadApiException(
                message = "Network I/O error during request",
                statusCode = null,
                isRetryable = true,
                cause = e,
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            throw UploadApiException(
                message = "Unexpected failure during HTTP execution",
                statusCode = null,
                isRetryable = false,
                cause = e,
            )
        }
    }

    private fun readCappedErrorBody(response: okhttp3.Response): String {
        return try {
            val source = response.body?.source() ?: return ""
            source.request(MAX_ERROR_BODY_BYTES.toLong())
            val buffer = source.buffer
            val byteCount = minOf(buffer.size, MAX_ERROR_BODY_BYTES.toLong())
            buffer.clone().readUtf8(byteCount)
        } catch (e: Exception) {
            ""
        }
    }

    private fun parseExpectedOffset(errorJson: String): Long? {
        if (errorJson.isBlank()) return null
        return try {
            val element = gson.fromJson(errorJson, JsonElement::class.java)
            if (element != null && element.isJsonObject) {
                val root = element.asJsonObject
                val detailObj = if (root.has("detail") && root.get("detail").isJsonObject) {
                    root.getAsJsonObject("detail")
                } else {
                    root
                }
                when {
                    detailObj.has("expected_offset") && detailObj.get("expected_offset").isJsonPrimitive -> {
                        detailObj.get("expected_offset").asLong
                    }
                    detailObj.has("expectedOffset") && detailObj.get("expectedOffset").isJsonPrimitive -> {
                        detailObj.get("expectedOffset").asLong
                    }
                    root.has("expected_offset") && root.get("expected_offset").isJsonPrimitive -> {
                        root.get("expected_offset").asLong
                    }
                    root.has("expectedOffset") && root.get("expectedOffset").isJsonPrimitive -> {
                        root.get("expectedOffset").asLong
                    }
                    else -> null
                }
            } else null
        } catch (e: Exception) {
            null
        }
    }

    private fun buildUrl(baseUrl: String, relativePath: String): String {
        val cleanBase = UploadConnectionSettingsStore.normalizeAndValidateBaseUrl(baseUrl).trimEnd('/')
        val cleanPath = relativePath.trimStart('/')
        return "$cleanBase/$cleanPath"
    }

    companion object {
        private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()
        private val MEDIA_TYPE_OCTET_STREAM = "application/octet-stream".toMediaType()
        private val EMPTY_BYTE_ARRAY = ByteArray(0)
        private const val MAX_ERROR_BODY_BYTES = 4096
    }
}
