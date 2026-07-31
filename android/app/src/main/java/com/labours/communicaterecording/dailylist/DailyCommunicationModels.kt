package com.labours.communicaterecording.dailylist

enum class DailyContactStatus {
    PENDING,
    ACTIVE,
    COMMUNICATED
}

data class DailyContactItem(
    val id: String,
    val name: String,
    val phoneNumber: String,
    val position: Int,
    val completedRoundCount: Int = 0
)

data class DailyCommunicationUiState(
    val listId: String,
    val items: List<DailyContactItem>,
    val activeContactId: String?,
    val activeRoundId: String? = null,
    val lastEndedContactId: String? = null,
    val isListOpen: Boolean
) {
    val communicatedContactCount: Int
        get() = items.count { it.completedRoundCount > 0 }

    val completedRoundCount: Int
        get() = items.sumOf { it.completedRoundCount }

    fun statusOf(contactId: String): DailyContactStatus {
        val item = requireNotNull(items.find { it.id == contactId }) {
            "Unknown daily contact: $contactId"
        }
        return when {
            activeContactId == contactId -> DailyContactStatus.ACTIVE
            item.completedRoundCount > 0 -> DailyContactStatus.COMMUNICATED
            else -> DailyContactStatus.PENDING
        }
    }
}

sealed interface DailyCommunicationAction {
    data class StartContact(val contactId: String) : DailyCommunicationAction
    data object EndCurrentRound : DailyCommunicationAction
}
