package com.labours.communicaterecording.dailylist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyCommunicationPresentationTest {

    @Test
    fun communicatedItemUsesRepeatLabelButRemainsEnabled() {
        val presentation = presentDailyContact(
            item = DailyContactItem(
                id = "item-1",
                name = "王五",
                phoneNumber = "13800138000",
                position = 1,
                completedRoundCount = 2
            ),
            status = DailyContactStatus.COMMUNICATED
        )

        assertEquals("再次沟通", presentation.actionLabel)
        assertEquals("已沟通 2 次", presentation.statusLabel)
        assertTrue(presentation.enabled)
        assertTrue(presentation.isMuted)
    }

    @Test
    fun pendingAndActiveItemsHaveDistinctActions() {
        val item = DailyContactItem(
            id = "item-1",
            name = "王五",
            phoneNumber = "13800138000",
            position = 1
        )

        val pending = presentDailyContact(item, DailyContactStatus.PENDING)
        assertEquals("开始沟通", pending.actionLabel)
        assertTrue(pending.enabled)
        assertFalse(pending.isMuted)

        val active = presentDailyContact(item, DailyContactStatus.ACTIVE)
        assertEquals("正在沟通", active.actionLabel)
        assertFalse(active.enabled)
        assertFalse(active.isMuted)
    }

    @Test
    fun summarySeparatesDistinctPeopleFromCompletedRounds() {
        val state = DailyCommunicationUiState(
            listId = "list-1",
            items = listOf(
                DailyContactItem("item-1", "王五", "1", 1, completedRoundCount = 2),
                DailyContactItem("item-2", "周姐", "2", 2, completedRoundCount = 1),
                DailyContactItem("item-3", "赵六", "3", 3, completedRoundCount = 0)
            ),
            activeContactId = null,
            isListOpen = true
        )

        assertEquals("已沟通 2 / 3 人 · 共 3 轮", presentSummary(state))
    }
}
