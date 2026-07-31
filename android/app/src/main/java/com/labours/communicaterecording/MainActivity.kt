package com.labours.communicaterecording

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.labours.communicaterecording.dailylist.DailyCommunicationApi
import com.labours.communicaterecording.dailylist.DailyCommunicationScreen
import com.labours.communicaterecording.dailylist.DailyCommunicationUiState
import com.labours.communicaterecording.settings.OemRecordingSettingsStore
import com.labours.communicaterecording.settings.UploadConnectionSettings
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import com.labours.communicaterecording.source.SafOemRecordingSource
import com.labours.communicaterecording.ui.theme.CommunicateRecordingTheme
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainActivity : ComponentActivity() {

    private lateinit var settingsStore: OemRecordingSettingsStore
    private lateinit var recordingSource: SafOemRecordingSource
    private lateinit var connectionSettingsStore: UploadConnectionSettingsStore
    private val dailyCommunicationApi = DailyCommunicationApi()

    private val isConfiguredState = mutableStateOf(false)
    private val configuredUriState = mutableStateOf<String?>(null)
    private val showAdminSettingsState = mutableStateOf(false)
    private val dailyState = mutableStateOf<DailyCommunicationUiState?>(null)
    private val dailyLoadingState = mutableStateOf(false)
    private val dailyErrorState = mutableStateOf<String?>(null)

    private val openDocumentTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val permissionPersisted = runCatching {
                contentResolver.takePersistableUriPermission(uri, flags)
                contentResolver.persistedUriPermissions.any { permission ->
                    permission.uri == uri && permission.isReadPermission
                }
            }.getOrDefault(false)
            if (permissionPersisted) {
                settingsStore.saveTreeUri(uri)
            }
            refreshState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = OemRecordingSettingsStore(applicationContext)
        recordingSource = SafOemRecordingSource(applicationContext, settingsStore)
        connectionSettingsStore = UploadConnectionSettingsStore(applicationContext)

        enableEdgeToEdge()
        setContent {
            CommunicateRecordingTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (showAdminSettingsState.value) {
                        RecordingFolderScreen(
                            isConfigured = isConfiguredState.value,
                            configuredUri = configuredUriState.value,
                            onSelectFolder = { openDocumentTreeLauncher.launch(null) },
                            onClearFolder = {
                                settingsStore.clearTreeUri()
                                refreshState()
                            },
                            onBackToList = {
                                showAdminSettingsState.value = false
                                refreshDailyList()
                            }
                        )
                    } else {
                        DailyCommunicationScreen(
                            state = dailyState.value,
                            isLoading = dailyLoadingState.value,
                            errorMessage = dailyErrorState.value,
                            onStartContact = ::startCommunication,
                            onEndCurrentRound = ::endCurrentCommunication,
                            onRefresh = ::refreshDailyList,
                            onOpenSettings = {
                                showAdminSettingsState.value = true
                            }
                        )
                    }
                }
            }
        }
        refreshDailyList()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun refreshState() {
        isConfiguredState.value = recordingSource.isConfigured
        configuredUriState.value = settingsStore.getSavedTreeUri()?.toString()
    }

    private fun refreshDailyList() {
        val connection = connectionSettingsStore.getSettings()
        if (connection == null) {
            dailyState.value = null
            dailyLoadingState.value = false
            dailyErrorState.value = "设备尚未完成绑定，请联系管理员"
            return
        }
        lifecycleScope.launch {
            loadDailyList(connection)
        }
    }

    private suspend fun loadDailyList(connection: UploadConnectionSettings) {
        dailyLoadingState.value = true
        dailyErrorState.value = null
        try {
            val previous = dailyState.value
            val loaded = dailyCommunicationApi.getDailyList(
                baseUrl = connection.baseUrl,
                deviceId = connection.deviceUuid,
                businessDate = LocalDate.now().toString()
            )
            dailyState.value = if (
                previous?.activeContactId != null &&
                loaded.activeContactId == null
            ) {
                loaded.copy(lastEndedContactId = previous.activeContactId)
            } else {
                loaded
            }
        } catch (exception: Exception) {
            dailyErrorState.value = exception.message ?: "当天沟通名单加载失败"
        } finally {
            dailyLoadingState.value = false
        }
    }

    private fun startCommunication(itemId: String) {
        val connection = connectionSettingsStore.getSettings() ?: return
        val listId = dailyState.value?.listId ?: return
        lifecycleScope.launch {
            dailyLoadingState.value = true
            try {
                dailyCommunicationApi.startRound(
                    baseUrl = connection.baseUrl,
                    listId = listId,
                    itemId = itemId
                )
                loadDailyList(connection)
            } catch (exception: Exception) {
                dailyErrorState.value = exception.message ?: "开始沟通失败"
                dailyLoadingState.value = false
            }
        }
    }

    private fun endCurrentCommunication() {
        val connection = connectionSettingsStore.getSettings() ?: return
        val roundId = dailyState.value?.activeRoundId ?: return
        lifecycleScope.launch {
            dailyLoadingState.value = true
            try {
                dailyCommunicationApi.endRound(
                    baseUrl = connection.baseUrl,
                    roundId = roundId,
                    result = "CONNECTED"
                )
                loadDailyList(connection)
            } catch (exception: Exception) {
                dailyErrorState.value = exception.message ?: "结束沟通失败"
                dailyLoadingState.value = false
            }
        }
    }
}

@Composable
fun RecordingFolderScreen(
    isConfigured: Boolean,
    configuredUri: String?,
    onSelectFolder: () -> Unit,
    onClearFolder: () -> Unit,
    onBackToList: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(id = R.string.app_name),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = if (isConfigured) {
                stringResource(id = R.string.oem_folder_configured)
            } else {
                stringResource(id = R.string.oem_folder_not_configured)
            },
            style = MaterialTheme.typography.bodyLarge
        )
        if (configuredUri != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = configuredUri,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onSelectFolder) {
            Text(
                text = if (isConfigured) {
                    stringResource(id = R.string.change_oem_folder)
                } else {
                    stringResource(id = R.string.select_oem_folder)
                }
            )
        }
        if (isConfigured) {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(onClick = onClearFolder) {
                Text(text = stringResource(id = R.string.clear_oem_folder))
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onBackToList) {
            Text(text = "返回当天名单")
        }
    }
}
