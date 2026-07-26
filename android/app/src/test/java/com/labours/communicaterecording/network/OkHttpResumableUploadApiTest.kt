package com.labours.communicaterecording.network

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OkHttpResumableUploadApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: OkHttpResumableUploadApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = OkHttpResumableUploadApi()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `rejects invalid base URL with user info, query, fragment, or non-root path without echoing inputs`() = runBlocking {
        val invalidUrls = listOf(
            "https://user:pass@example.com/",
            "https://example.com/?query=1",
            "https://example.com/#fragment",
            "https://example.com/api",
            "https://example.com/api/",
        )

        for (url in invalidUrls) {
            try {
                api.getStatus(baseUrl = url, uploadId = "test-id")
                fail("Expected IllegalArgumentException for URL: $url")
            } catch (e: IllegalArgumentException) {
                val msg = e.message ?: ""
                assertFalse("Exposed full URL: $msg", msg.contains(url))
                assertFalse("Exposed path or query: $msg", msg.contains("/api"))
            } catch (e: Exception) {
                fail("Expected IllegalArgumentException but got ${e.javaClass.simpleName}")
            }
        }
    }

    @Test
    fun `resumable calls use expected paths methods headers and bodies`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = sessionJson(receivedBytes = 0L)))
        server.enqueue(MockResponse(code = 200, body = sessionJson(receivedBytes = 0L)))
        server.enqueue(MockResponse(code = 200, body = sessionJson(receivedBytes = 3L)))
        server.enqueue(MockResponse(code = 200, body = sessionJson(receivedBytes = 3L, status = "COMPLETED")))
        val baseUrl = server.url("/").toString()
        val request = CreateOrResumeRequest(
            deviceId = DEVICE_ID,
            idempotencyKey = IDEMPOTENCY_KEY,
            contentSha256 = CONTENT_SHA256,
            totalSize = 3L,
            originalFilename = "recording.mp3",
            contentType = "audio/mpeg",
        )
        val chunk = byteArrayOf(0x01, 0x23, 0x45)

        api.createOrResume(baseUrl, request)
        api.getStatus(baseUrl, UPLOAD_ID)
        api.uploadChunk(baseUrl, UPLOAD_ID, offset = 0L, chunkData = chunk)
        api.complete(baseUrl, UPLOAD_ID)

        val createRequest = server.takeRequest()
        assertEquals("POST", createRequest.method)
        assertEquals("/api/uploads/create-or-resume", createRequest.target)
        assertTrue(createRequest.headers["Content-Type"]!!.startsWith("application/json"))
        val createJson = JsonParser.parseString(createRequest.body!!.utf8()).asJsonObject
        assertEquals(DEVICE_ID, createJson["device_id"].asString)
        assertEquals(IDEMPOTENCY_KEY, createJson["idempotency_key"].asString)
        assertEquals(CONTENT_SHA256, createJson["content_sha256"].asString)
        assertEquals(3L, createJson["total_size"].asLong)
        assertEquals("recording.mp3", createJson["original_filename"].asString)
        assertEquals("audio/mpeg", createJson["content_type"].asString)

        val statusRequest = server.takeRequest()
        assertEquals("GET", statusRequest.method)
        assertEquals("/api/uploads/$UPLOAD_ID", statusRequest.target)
        assertEquals(0L, statusRequest.bodySize)

        val chunkRequest = server.takeRequest()
        assertEquals("PUT", chunkRequest.method)
        assertEquals("/api/uploads/$UPLOAD_ID/chunks", chunkRequest.target)
        assertEquals("0", chunkRequest.headers["Upload-Offset"])
        assertArrayEquals(chunk, chunkRequest.body!!.toByteArray())

        val completeRequest = server.takeRequest()
        assertEquals("POST", completeRequest.method)
        assertEquals("/api/uploads/$UPLOAD_ID/complete", completeRequest.target)
        assertEquals(0L, completeRequest.bodySize)
    }

    @Test
    fun `HTTP status retryability matches upload policy`() = runBlocking {
        for (statusCode in listOf(408, 429, 500, 503)) {
            assertHttpRetryability(statusCode, expected = true)
        }
        for (statusCode in listOf(400, 404)) {
            assertHttpRetryability(statusCode, expected = false)
        }
    }

    @Test
    fun `missing HTTP status is retryable`() {
        assertTrue(UploadApiException.computeRetryable(null))
    }

    private suspend fun assertHttpRetryability(statusCode: Int, expected: Boolean) {
        server.enqueue(
            MockResponse(
                code = statusCode,
                headers = headersOf("Retry-After", "1"),
                body = """{"detail":"error"}""",
            ),
        )
        try {
            api.getStatus(server.url("/").toString(), UPLOAD_ID)
            fail("Expected UploadApiException for HTTP $statusCode")
        } catch (exception: UploadApiException) {
            assertEquals(statusCode, exception.statusCode)
            assertEquals(expected, exception.isRetryable)
        }
        server.takeRequest()
    }

    private fun sessionJson(receivedBytes: Long, status: String = "PENDING"): String {
        return """
            {
              "id": "$UPLOAD_ID",
              "device_id": "$DEVICE_ID",
              "idempotency_key": "$IDEMPOTENCY_KEY",
              "content_sha256": "$CONTENT_SHA256",
              "total_size": 3,
              "received_bytes": $receivedBytes,
              "original_filename": "recording.mp3",
              "content_type": "audio/mpeg",
              "status": "$status",
              "created_at": "2026-07-26T00:00:00Z",
              "updated_at": "2026-07-26T00:00:00Z",
              "completed_at": null
            }
        """.trimIndent()
    }

    companion object {
        private const val UPLOAD_ID = "upload-1"
        private const val DEVICE_ID = "123e4567-e89b-12d3-a456-426614174000"
        private const val IDEMPOTENCY_KEY =
            "0000000000000000000000000000000000000000000000000000000000000001"
        private const val CONTENT_SHA256 =
            "1111111111111111111111111111111111111111111111111111111111111111"
    }
}
