package com.labours.communicaterecording.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class OkHttpResumableUploadApiTest {

    private val api = OkHttpResumableUploadApi()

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
}
