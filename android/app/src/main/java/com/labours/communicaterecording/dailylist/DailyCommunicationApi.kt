package com.labours.communicaterecording.dailylist

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

data class CommunicationRoundRecord(
    val id: String,
    val status: String,
    val startedAt: String,
    val endedAt: String?,
    val result: String?
)

class DailyCommunicationApiException(
    message: String,
    val statusCode: Int?,
    val isRetryable: Boolean,
    cause: Throwable? = null
) : Exception(message, cause)

class DailyCommunicationApi(
    private val client: OkHttpClient = OkHttpClient(),
    private val gson: Gson = Gson()
) {
    suspend fun getDailyList(
        baseUrl: String,
        teacherId: String,
        businessDate: String
    ): DailyCommunicationUiState = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(buildUrl(baseUrl, "api/teachers/$teacherId/daily-lists/$businessDate"))
            .get()
            .build()
        val response = execute(request, DailyListDto::class.java)
        response.toUiState()
    }

    suspend fun startRound(
        baseUrl: String,
        listId: String,
        itemId: String
    ): CommunicationRoundRecord = withContext(Dispatchers.IO) {
        val body = gson.toJson(mapOf("round_type" to "ONSITE"))
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(buildUrl(baseUrl, "api/daily-lists/$listId/items/$itemId/rounds"))
            .post(body)
            .build()
        execute(request, RoundDto::class.java).toRecord()
    }

    suspend fun endRound(
        baseUrl: String,
        roundId: String,
        result: String
    ): CommunicationRoundRecord = withContext(Dispatchers.IO) {
        val body = gson.toJson(mapOf("result" to result))
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(buildUrl(baseUrl, "api/communication-rounds/$roundId/end"))
            .post(body)
            .build()
        execute(request, RoundDto::class.java).toRecord()
    }

    private fun <T> execute(request: Request, responseType: Class<T>): T {
        try {
            client.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = runCatching {
                        JsonParser.parseString(responseBody)
                            .asJsonObject["detail"]
                            ?.asString
                    }.getOrNull()
                    throw DailyCommunicationApiException(
                        message = detail ?: "HTTP call failed with code ${response.code}",
                        statusCode = response.code,
                        isRetryable = response.code == 408 ||
                            response.code == 429 ||
                            response.code in 500..599
                    )
                }
                if (responseBody.isBlank()) {
                    throw DailyCommunicationApiException(
                        message = "Response body was empty",
                        statusCode = response.code,
                        isRetryable = false
                    )
                }
                return try {
                    gson.fromJson(responseBody, responseType)
                } catch (exception: Exception) {
                    if (exception is CancellationException) throw exception
                    throw DailyCommunicationApiException(
                        message = "Failed to parse daily communication response",
                        statusCode = response.code,
                        isRetryable = false,
                        cause = exception
                    )
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: DailyCommunicationApiException) {
            throw exception
        } catch (exception: IOException) {
            throw DailyCommunicationApiException(
                message = "Network I/O error during daily communication request",
                statusCode = null,
                isRetryable = true,
                cause = exception
            )
        }
    }

    private fun buildUrl(baseUrl: String, path: String): String {
        val normalized = UploadConnectionSettingsStore
            .normalizeAndValidateBaseUrl(baseUrl)
            .trimEnd('/')
        return "$normalized/${path.trimStart('/')}"
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

private data class DailyListDto(
    val id: String,
    val items: List<DailyItemDto>
) {
    fun toUiState(): DailyCommunicationUiState {
        val activeItem = items.firstOrNull { it.status == "ACTIVE" }
        return DailyCommunicationUiState(
            listId = id,
            items = items
                .sortedBy { it.position }
                .map { item ->
                    DailyContactItem(
                        id = item.id,
                        name = item.contact.name,
                        phoneNumber = item.contact.phoneNumber,
                        position = item.position,
                        completedRoundCount = item.completedRoundCount
                    )
                },
            activeContactId = activeItem?.id,
            activeRoundId = activeItem?.activeRoundId,
            isListOpen = activeItem == null
        )
    }
}

private data class DailyItemDto(
    val id: String,
    val position: Int,
    val contact: ContactDto,
    val status: String,
    @SerializedName("completed_round_count")
    val completedRoundCount: Int,
    @SerializedName("active_round_id")
    val activeRoundId: String?
)

private data class ContactDto(
    val id: String,
    val name: String,
    @SerializedName("phone_number")
    val phoneNumber: String
)

private data class RoundDto(
    val id: String,
    val status: String,
    @SerializedName("started_at")
    val startedAt: String,
    @SerializedName("ended_at")
    val endedAt: String?,
    val result: String?
) {
    fun toRecord(): CommunicationRoundRecord = CommunicationRoundRecord(
        id = id,
        status = status,
        startedAt = startedAt,
        endedAt = endedAt,
        result = result
    )
}
