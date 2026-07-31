package com.labours.communicaterecording.dailylist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun DailyCommunicationScreen(
    state: DailyCommunicationUiState?,
    isLoading: Boolean,
    errorMessage: String?,
    onStartContact: (String) -> Unit,
    onEndCurrentRound: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val activeItem = state?.items?.firstOrNull { it.id == state.activeContactId }

    LaunchedEffect(state?.lastEndedContactId) {
        val current = state ?: return@LaunchedEffect
        val endedIndex = current.items.indexOfFirst { it.id == current.lastEndedContactId }
        val nextPendingIndex = current.items.indexOfFirst { item ->
            item.position > (current.items.getOrNull(endedIndex)?.position ?: 0) &&
                current.statusOf(item.id) == DailyContactStatus.PENDING
        }
        if (nextPendingIndex >= 0) {
            listState.animateScrollToItem(nextPendingIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "当天沟通名单",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                if (state != null) {
                    Text(
                        text = presentSummary(state),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            OutlinedButton(onClick = onOpenSettings) {
                Text("管理员")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (activeItem != null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("正在沟通", color = MaterialTheme.colorScheme.primary)
                    Text(
                        "${activeItem.position.toString().padStart(2, '0')} · ${activeItem.name}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onEndCurrentRound,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("结束沟通")
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        when {
            isLoading && state == null -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            }

            errorMessage != null && state == null -> {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onRefresh) {
                    Text("重新加载")
                }
            }

            state == null || state.items.isEmpty() -> {
                Text("今天暂无项目经理分配的沟通名单")
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = onRefresh) {
                    Text("刷新")
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = state.items,
                        key = { it.id }
                    ) { item ->
                        val status = state.statusOf(item.id)
                        val presentation = presentDailyContact(item, status)
                        DailyContactRow(
                            item = item,
                            presentation = presentation,
                            startEnabled = presentation.enabled &&
                                state.activeContactId == null,
                            onStart = { onStartContact(item.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyContactRow(
    item: DailyContactItem,
    presentation: DailyContactPresentation,
    startEnabled: Boolean,
    onStart: () -> Unit
) {
    val background = if (presentation.isMuted) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (presentation.isMuted) Color.Gray else Color.Unspecified

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.position.toString().padStart(2, '0'),
                    color = contentColor,
                    fontWeight = FontWeight.Bold
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        text = item.name,
                        color = contentColor,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = presentation.statusLabel,
                        color = contentColor,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            OutlinedButton(
                onClick = onStart,
                enabled = startEnabled
            ) {
                Text(presentation.actionLabel)
            }
        }
    }
}
