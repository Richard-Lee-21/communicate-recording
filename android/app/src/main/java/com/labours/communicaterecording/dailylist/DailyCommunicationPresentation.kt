package com.labours.communicaterecording.dailylist

data class DailyContactPresentation(
    val actionLabel: String,
    val statusLabel: String,
    val enabled: Boolean,
    val isMuted: Boolean
)

fun presentDailyContact(
    item: DailyContactItem,
    status: DailyContactStatus
): DailyContactPresentation = when (status) {
    DailyContactStatus.PENDING -> DailyContactPresentation(
        actionLabel = "开始沟通",
        statusLabel = "待沟通",
        enabled = true,
        isMuted = false
    )

    DailyContactStatus.ACTIVE -> DailyContactPresentation(
        actionLabel = "正在沟通",
        statusLabel = "正在沟通",
        enabled = false,
        isMuted = false
    )

    DailyContactStatus.COMMUNICATED -> DailyContactPresentation(
        actionLabel = "再次沟通",
        statusLabel = "已沟通 ${item.completedRoundCount} 次",
        enabled = true,
        isMuted = true
    )
}

fun presentSummary(state: DailyCommunicationUiState): String =
    "已沟通 ${state.communicatedContactCount} / ${state.items.size} 人 · " +
        "共 ${state.completedRoundCount} 轮"
