package com.labours.communicaterecording.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.UUID

class UploadConnectionSettingsStoreTest {

    private lateinit var fakeSharedPreferences: FakeSharedPreferences
    private lateinit var store: UploadConnectionSettingsStore

    @Before
    fun setUp() {
        fakeSharedPreferences = FakeSharedPreferences()
        store = UploadConnectionSettingsStore(fakeSharedPreferences)
    }

    @Test
    fun getBaseUrl_returnsNormalizedUrlWithTrailingSlash() {
        store.setBaseUrl("http://192.168.1.100:8000")
        assertEquals("http://192.168.1.100:8000/", store.getBaseUrl())
    }

    @Test
    fun setBaseUrl_invalidScheme_throwsException() {
        try {
            store.setBaseUrl("ftp://192.168.1.100:8000/")
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun getDeviceUuid_returnsNormalizedLowercaseUuid() {
        val rawUuid = UUID.randomUUID().toString().uppercase()
        store.setDeviceUuid(rawUuid)
        assertEquals(rawUuid.lowercase(), store.getDeviceUuid())
    }

    @Test
    fun setDeviceUuid_invalidUuid_throwsException() {
        try {
            store.setDeviceUuid("invalid-uuid-string")
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun clearAll_removesSavedValues() {
        store.setBaseUrl("https://example.com/")
        store.setDeviceUuid(UUID.randomUUID().toString())
        store.clearAll()
        assertNull(store.getBaseUrl())
        assertNull(store.getDeviceUuid())
        assertNull(store.getSettings())
    }

    @Test
    fun setBaseUrl_rejectsUserInfo_query_fragment_nonRootPath_withoutEchoingInput() {
        val invalidUrls = listOf(
            "https://private-user:private-pass@example.com/",
            "https://example.com/?private-query-token=1",
            "https://example.com/#private-fragment-token",
            "https://example.com/private-api-token",
            "https://example.com/private-api-token/",
        )

        for (invalidUrl in invalidUrls) {
            try {
                store.setBaseUrl(invalidUrl)
                fail("Expected IllegalArgumentException for URL: $invalidUrl")
            } catch (e: IllegalArgumentException) {
                val message = e.message ?: ""
                assert(!message.contains(invalidUrl)) {
                    "Exception message exposed input URL: $message"
                }
                assert(!message.contains("private-user")) { "Exposed user info: $message" }
                assert(!message.contains("private-pass")) { "Exposed user info: $message" }
                assert(!message.contains("private-query-token")) { "Exposed query value: $message" }
                assert(!message.contains("private-fragment-token")) { "Exposed fragment value: $message" }
                assert(!message.contains("private-api-token")) { "Exposed path value: $message" }
            }
        }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): Map<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") (map[key] as? MutableSet<String> ?: defValues)
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        inner class Editor : SharedPreferences.Editor {
            private val tempMap = mutableMapOf<String, Any?>()
            private val removedKeys = mutableSetOf<String>()

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key != null) tempMap[key] = value
                return this
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                if (key != null) tempMap[key] = values
                return this
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                if (key != null) tempMap[key] = value
                return this
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                if (key != null) tempMap[key] = value
                return this
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                if (key != null) tempMap[key] = value
                return this
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                if (key != null) tempMap[key] = value
                return this
            }
            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) removedKeys.add(key)
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                map.clear()
                return this
            }
            override fun apply() { commit() }
            override fun commit(): Boolean {
                for (key in removedKeys) {
                    map.remove(key)
                }
                map.putAll(tempMap)
                return true
            }
        }
    }
}
