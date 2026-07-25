package com.labours.communicaterecording.source

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.labours.communicaterecording.discovery.AudioFileClassifier
import com.labours.communicaterecording.matcher.RecordingCandidate
import com.labours.communicaterecording.settings.OemRecordingSettingsStore
import java.util.ArrayDeque

/**
 * 通过 Android Storage Access Framework 读取用户明确选择的 OEM 录音目录。
 *
 * 此实现不假设任何 OPPO/ColorOS 固定路径或文件名规则。
 */
class SafOemRecordingSource(
    context: Context,
    private val settingsStore: OemRecordingSettingsStore,
) : OemRecordingSource {

    private val appContext = context.applicationContext

    override val name: String = "SAF OEM Recording Source"

    override val isConfigured: Boolean
        get() {
            val treeUri = settingsStore.getSavedTreeUri() ?: return false
            return runCatching {
                hasPersistedReadPermission(treeUri) &&
                    DocumentFile.fromTreeUri(appContext, treeUri)
                        ?.let { it.exists() && it.canRead() } == true
            }.getOrDefault(false)
        }

    override fun queryRecordings(
        startTimeMillis: Long,
        endTimeMillis: Long,
    ): List<RecordingCandidate> {
        if (startTimeMillis > endTimeMillis || !isConfigured) {
            return emptyList()
        }

        val treeUri = settingsStore.getSavedTreeUri() ?: return emptyList()
        return runCatching {
            val root = DocumentFile.fromTreeUri(appContext, treeUri)
                ?: return@runCatching emptyList()
            discoverAudioFiles(root, startTimeMillis, endTimeMillis)
        }.getOrDefault(emptyList())
    }

    private fun hasPersistedReadPermission(treeUri: Uri): Boolean =
        appContext.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isReadPermission
        }

    private fun discoverAudioFiles(
        root: DocumentFile,
        startTimeMillis: Long,
        endTimeMillis: Long,
    ): List<RecordingCandidate> {
        val results = mutableListOf<RecordingCandidate>()
        val pendingDirectories = ArrayDeque<DocumentFile>()
        val visitedUris = mutableSetOf<Uri>()

        pendingDirectories.add(root)
        visitedUris.add(root.uri)

        while (pendingDirectories.isNotEmpty()) {
            val directory = pendingDirectories.removeFirst()
            val children = runCatching { directory.listFiles() }.getOrDefault(emptyArray())

            for (document in children) {
                runCatching {
                    when {
                        document.isDirectory && visitedUris.add(document.uri) -> {
                            pendingDirectories.add(document)
                        }

                        document.isFile &&
                            AudioFileClassifier.isAudioFile(document.type, document.name) -> {
                            val modifiedAt = document.lastModified()
                            val isInRange = modifiedAt <= 0L ||
                                modifiedAt in startTimeMillis..endTimeMillis

                            if (isInRange) {
                                results += RecordingCandidate(
                                    filePath = document.uri.toString(),
                                    phoneNumber = null,
                                    endTimeMillis = modifiedAt.takeIf { it > 0L },
                                    durationSeconds = null,
                                    fileName = document.name
                                        ?: document.uri.lastPathSegment
                                        ?: "unknown",
                                )
                            }
                        }
                    }
                }
            }
        }

        return results
    }
}
