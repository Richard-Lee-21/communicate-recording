package com.labours.communicaterecording.dailylist

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DailyCommunicationApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: DailyCommunicationApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = DailyCommunicationApi()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun parsesOrderedListAndRepeatCounts() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = dailyListJson()))

        val state = api.getDailyList(
            baseUrl = server.url("/").toString(),
            teacherId = "teacher-1",
            businessDate = "2026-07-31"
        )

        assertEquals("list-1", state.listId)
        assertEquals(listOf("王五", "周姐"), state.items.map { it.name })
        assertEquals(listOf(1, 2), state.items.map { it.position })
        assertEquals(1, state.items.first().completedRoundCount)
        assertEquals("item-2", state.activeContactId)
        assertEquals("round-active", state.activeRoundId)
        assertEquals(1, state.communicatedContactCount)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals(
            "/api/teachers/teacher-1/daily-lists/2026-07-31",
            request.target
        )
    }

    @Test
    fun sendsExplicitStartAndEndRequests() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = roundJson(status = "ACTIVE")))
        server.enqueue(
            MockResponse(
                code = 200,
                body = roundJson(status = "COMPLETED", endedAt = "2026-07-31T10:30:00Z")
            )
        )

        val started = api.startRound(
            baseUrl = server.url("/").toString(),
            listId = "list-1",
            itemId = "item-1"
        )
        assertEquals("round-1", started.id)
        assertEquals("ACTIVE", started.status)
        assertNull(started.endedAt)

        val ended = api.endRound(
            baseUrl = server.url("/").toString(),
            roundId = started.id,
            result = "CONNECTED"
        )
        assertEquals("COMPLETED", ended.status)
        assertEquals("2026-07-31T10:30:00Z", ended.endedAt)

        val startRequest = server.takeRequest()
        assertEquals(
            "/api/daily-lists/list-1/items/item-1/rounds",
            startRequest.target
        )
        val startJson = JsonParser.parseString(startRequest.body!!.utf8()).asJsonObject
        assertEquals("ONSITE", startJson["round_type"].asString)

        val endRequest = server.takeRequest()
        assertEquals("/api/communication-rounds/round-1/end", endRequest.target)
        val endJson = JsonParser.parseString(endRequest.body!!.utf8()).asJsonObject
        assertEquals("CONNECTED", endJson["result"].asString)
    }

    @Test
    fun mapsConflictToTypedNonRetryableException() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 409,
                body = """{"detail":"Teacher already has an active communication round"}"""
            )
        )

        try {
            api.startRound(
                baseUrl = server.url("/").toString(),
                listId = "list-1",
                itemId = "item-2"
            )
            throw AssertionError("Expected DailyCommunicationApiException")
        } catch (exception: DailyCommunicationApiException) {
            assertEquals(409, exception.statusCode)
            assertTrue(exception.message!!.contains("active communication round"))
            assertEquals(false, exception.isRetryable)
        }
    }

    private fun dailyListJson(): String = """
        {
          "id": "list-1",
          "project_id": "project-1",
          "teacher_id": "teacher-1",
          "business_date": "2026-07-31",
          "created_by": "项目经理王",
          "created_at": "2026-07-31T08:00:00Z",
          "items": [
            {
              "id": "item-1",
              "position": 1,
              "contact": {
                "id": "contact-1",
                "name": "王五",
                "phone_number": "13800138000"
              },
              "status": "COMMUNICATED",
              "completed_round_count": 1,
              "active_round_id": null
            },
            {
              "id": "item-2",
              "position": 2,
              "contact": {
                "id": "contact-2",
                "name": "周姐",
                "phone_number": "13800138001"
              },
              "status": "ACTIVE",
              "completed_round_count": 0,
              "active_round_id": "round-active"
            }
          ],
          "communicated_contact_count": 1,
          "completed_round_count": 1
        }
    """.trimIndent()

    private fun roundJson(status: String, endedAt: String? = null): String = """
        {
          "id": "round-1",
          "daily_list_id": "list-1",
          "daily_item_id": "item-1",
          "project_id": "project-1",
          "contact_id": "contact-1",
          "teacher_id": "teacher-1",
          "round_type": "ONSITE",
          "status": "$status",
          "started_at": "2026-07-31T10:00:00Z",
          "ended_at": ${endedAt?.let { "\"$it\"" } ?: "null"},
          "result": ${if (status == "COMPLETED") "\"CONNECTED\"" else "null"}
        }
    """.trimIndent()
}
