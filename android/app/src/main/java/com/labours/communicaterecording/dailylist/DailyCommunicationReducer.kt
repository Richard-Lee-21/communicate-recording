package com.labours.communicaterecording.dailylist

fun reduceDailyCommunication(
    state: DailyCommunicationUiState,
    action: DailyCommunicationAction
): DailyCommunicationUiState = when (action) {
    is DailyCommunicationAction.StartContact -> {
        if (
            state.activeContactId != null ||
            state.items.none { item -> item.id == action.contactId }
        ) {
            state
        } else {
            state.copy(
                activeContactId = action.contactId,
                isListOpen = false
            )
        }
    }

    DailyCommunicationAction.EndCurrentRound -> {
        val activeContactId = state.activeContactId ?: return state
        state.copy(
            items = state.items.map { item ->
                if (item.id == activeContactId) {
                    item.copy(completedRoundCount = item.completedRoundCount + 1)
                } else {
                    item
                }
            },
            activeContactId = null,
            activeRoundId = null,
            lastEndedContactId = activeContactId,
            isListOpen = true
        )
    }
}
