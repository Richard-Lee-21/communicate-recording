package com.labours.communicaterecording.dailylist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyCommunicationReducerTest {

    private fun initialState(): DailyCommunicationUiState = DailyCommunicationUiState(
        listId = "list-1",
        items = listOf(
            DailyContactItem(
                id = "contact-1",
                name = "王五",
                phoneNumber = "13800138000",
                position = 1
            ),
            DailyContactItem(
                id = "contact-2",
                name = "周姐",
                phoneNumber = "13800138001",
                position = 2
            )
        ),
        activeContactId = null,
        isListOpen = true
    )

    @Test
    fun endingCurrentRoundOpensListWithoutStartingNext() {
        val activeState = reduceDailyCommunication(
            initialState(),
            DailyCommunicationAction.StartContact("contact-1")
        )

        val endedState = reduceDailyCommunication(
            activeState,
            DailyCommunicationAction.EndCurrentRound
        )

        assertNull(endedState.activeContactId)
        assertEquals("contact-1", endedState.lastEndedContactId)
        assertTrue(endedState.isListOpen)
        assertEquals(1, endedState.items.first().completedRoundCount)
        assertEquals(
            DailyContactStatus.PENDING,
            endedState.statusOf("contact-2")
        )
    }

    @Test
    fun communicatedContactCanStartAgainWithoutReorderingOrIncreasingDistinctCount() {
        val firstEnd = reduceDailyCommunication(
            reduceDailyCommunication(
                initialState(),
                DailyCommunicationAction.StartContact("contact-1")
            ),
            DailyCommunicationAction.EndCurrentRound
        )
        assertEquals(DailyContactStatus.COMMUNICATED, firstEnd.statusOf("contact-1"))
        assertEquals(1, firstEnd.communicatedContactCount)

        val repeated = reduceDailyCommunication(
            firstEnd,
            DailyCommunicationAction.StartContact("contact-1")
        )
        val repeatedEnd = reduceDailyCommunication(
            repeated,
            DailyCommunicationAction.EndCurrentRound
        )

        assertEquals(
            listOf("contact-1", "contact-2"),
            repeatedEnd.items.map { it.id }
        )
        assertEquals(1, repeatedEnd.communicatedContactCount)
        assertEquals(2, repeatedEnd.completedRoundCount)
        assertEquals(2, repeatedEnd.items.first().completedRoundCount)
    }

    @Test
    fun startingAnotherContactWhileRoundIsActiveIsIgnored() {
        val activeState = reduceDailyCommunication(
            initialState(),
            DailyCommunicationAction.StartContact("contact-1")
        )

        val blockedState = reduceDailyCommunication(
            activeState,
            DailyCommunicationAction.StartContact("contact-2")
        )

        assertEquals("contact-1", blockedState.activeContactId)
        assertEquals(DailyContactStatus.ACTIVE, blockedState.statusOf("contact-1"))
        assertEquals(DailyContactStatus.PENDING, blockedState.statusOf("contact-2"))
    }

    @Test
    fun startingContactClosesListButDoesNotIncrementRoundCount() {
        val started = reduceDailyCommunication(
            initialState(),
            DailyCommunicationAction.StartContact("contact-1")
        )

        assertEquals("contact-1", started.activeContactId)
        assertFalse(started.isListOpen)
        assertEquals(0, started.completedRoundCount)
        assertEquals(0, started.communicatedContactCount)
    }
}
