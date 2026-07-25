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
import com.labours.communicaterecording.settings.OemRecordingSettingsStore
import com.labours.communicaterecording.source.SafOemRecordingSource
import com.labours.communicaterecording.ui.theme.CommunicateRecordingTheme

class MainActivity : ComponentActivity() {

    private lateinit var settingsStore: OemRecordingSettingsStore
    private lateinit var recordingSource: SafOemRecordingSource

    private val isConfiguredState = mutableStateOf(false)
    private val configuredUriState = mutableStateOf<String?>(null)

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

        enableEdgeToEdge()
        setContent {
            CommunicateRecordingTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RecordingFolderScreen(
                        isConfigured = isConfiguredState.value,
                        configuredUri = configuredUriState.value,
                        onSelectFolder = { openDocumentTreeLauncher.launch(null) },
                        onClearFolder = {
                            settingsStore.clearTreeUri()
                            refreshState()
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun refreshState() {
        isConfiguredState.value = recordingSource.isConfigured
        configuredUriState.value = settingsStore.getSavedTreeUri()?.toString()
    }
}

@Composable
fun RecordingFolderScreen(
    isConfigured: Boolean,
    configuredUri: String?,
    onSelectFolder: () -> Unit,
    onClearFolder: () -> Unit,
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
    }
}
