package com.labours.communicaterecording.settings

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 在应用私有配置中保存用户选择的 OEM 录音目录。
 */
class OemRecordingSettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun getSavedTreeUri(): Uri? {
        val value = preferences.getString(KEY_TREE_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return Uri.parse(value).takeIf { it.scheme == "content" }
    }

    fun saveTreeUri(uri: Uri) {
        require(uri.scheme == "content") { "Recording tree URI must use the content scheme" }
        preferences.edit()
            .putString(KEY_TREE_URI, uri.toString())
            .apply()
    }

    /**
     * 清除配置，并尽力释放此前持久化的只读 URI 权限。
     */
    fun clearTreeUri() {
        getSavedTreeUri()?.let { uri ->
            runCatching {
                appContext.contentResolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        preferences.edit()
            .remove(KEY_TREE_URI)
            .apply()
    }

    companion object {
        private const val PREFERENCES_NAME = "oem_recording_settings"
        private const val KEY_TREE_URI = "oem_recording_tree_uri"
    }
}
