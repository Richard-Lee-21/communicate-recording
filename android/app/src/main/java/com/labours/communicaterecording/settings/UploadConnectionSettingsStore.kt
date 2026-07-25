package com.labours.communicaterecording.settings

import android.content.Context
import android.content.SharedPreferences
import java.net.URI
import java.util.UUID

data class UploadConnectionSettings(
    val baseUrl: String,
    val deviceUuid: String,
)

class UploadConnectionSettingsStore(
    private val preferences: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    )

    fun getBaseUrl(): String? {
        val raw = preferences.getString(KEY_BASE_URL, null)?.trim()
        return if (!raw.isNullOrEmpty()) {
            runCatching { normalizeAndValidateBaseUrl(raw) }.getOrNull()
        } else {
            null
        }
    }

    fun setBaseUrl(url: String) {
        val normalized = normalizeAndValidateBaseUrl(url)
        preferences.edit().putString(KEY_BASE_URL, normalized).apply()
    }

    fun clearBaseUrl() {
        preferences.edit().remove(KEY_BASE_URL).apply()
    }

    fun getDeviceUuid(): String? {
        val raw = preferences.getString(KEY_DEVICE_UUID, null)?.trim()
        return if (!raw.isNullOrEmpty()) {
            runCatching { normalizeAndValidateUuid(raw) }.getOrNull()
        } else {
            null
        }
    }

    fun setDeviceUuid(uuid: String) {
        val normalized = normalizeAndValidateUuid(uuid)
        preferences.edit().putString(KEY_DEVICE_UUID, normalized).apply()
    }

    fun clearDeviceUuid() {
        preferences.edit().remove(KEY_DEVICE_UUID).apply()
    }

    fun clearAll() {
        preferences.edit()
            .remove(KEY_BASE_URL)
            .remove(KEY_DEVICE_UUID)
            .apply()
    }

    fun getSettings(): UploadConnectionSettings? {
        val url = getBaseUrl() ?: return null
        val uuid = getDeviceUuid() ?: return null
        return UploadConnectionSettings(baseUrl = url, deviceUuid = uuid)
    }

    companion object {
        private const val PREFERENCES_NAME = "upload_connection_settings"
        private const val KEY_BASE_URL = "api_base_url"
        private const val KEY_DEVICE_UUID = "server_device_uuid"

        fun normalizeAndValidateBaseUrl(url: String): String {
            val trimmed = url.trim()
            require(trimmed.isNotEmpty()) { "Base URL cannot be empty" }
            val uri = try {
                URI.create(trimmed)
            } catch (e: Exception) {
                throw IllegalArgumentException("Invalid Base URL format", e)
            }
            val scheme = uri.scheme?.lowercase()
            require(scheme == "http" || scheme == "https") {
                "Base URL scheme must be http or https"
            }
            require(!uri.host.isNullOrBlank()) {
                "Base URL host cannot be empty"
            }
            require(uri.rawUserInfo == null && uri.userInfo == null) {
                "Base URL cannot contain user info"
            }
            require(uri.rawQuery == null && uri.query == null) {
                "Base URL cannot contain query parameters"
            }
            require(uri.rawFragment == null && uri.fragment == null) {
                "Base URL cannot contain a fragment"
            }
            val path = uri.path
            require(path.isNullOrEmpty() || path == "/") {
                "Base URL cannot contain a non-root path"
            }
            return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        }

        fun normalizeAndValidateUuid(uuidStr: String): String {
            val trimmed = uuidStr.trim()
            require(trimmed.isNotEmpty()) { "Device UUID cannot be empty" }
            val parsed = try {
                UUID.fromString(trimmed)
            } catch (e: Exception) {
                throw IllegalArgumentException("Invalid UUID format", e)
            }
            return parsed.toString().lowercase()
        }
    }
}
