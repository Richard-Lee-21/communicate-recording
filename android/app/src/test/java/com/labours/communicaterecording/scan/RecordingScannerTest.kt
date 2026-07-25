package com.labours.communicaterecording.scan

import android.content.SharedPreferences
import com.labours.communicaterecording.idempotency.IdempotencyKeyFactory
import com.labours.communicaterecording.matcher.RecordingCandidate
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import com.labours.communicaterecording.source.OemRecordingSource
import com.labours.communicaterecording.uploadqueue.FakeUploadTaskDao
import com.labours.communicaterecording.uploadqueue.UploadTaskEntity
import com.labours.communicaterecording.uploadqueue.UploadTaskRepositoryImpl
import com.labours.communicaterecording.uploadqueue.UploadTaskStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

class RecordingScannerTest {

    private lateinit var dao: FakeUploadTaskDao
    private lateinit var repository: UploadTaskRepositoryImpl
    private lateinit var fakeSharedPreferences: FakeSharedPreferences
    private lateinit var connectionSettingsStore: UploadConnectionSettingsStore
    private lateinit var fakeSource: FakeOemSource
    private lateinit var fakeInspector: FakeCandidateInspector

    private val deviceUuid = UUID.randomUUID().toString()
    private val currentTimeMs = 1_000_000L

    @Before
    fun setUp() {
        dao = FakeUploadTaskDao()
        repository = UploadTaskRepositoryImpl(dao)
        fakeSharedPreferences = FakeSharedPreferences()
        connectionSettingsStore = UploadConnectionSettingsStore(fakeSharedPreferences)
        connectionSettingsStore.setBaseUrl("http://192.168.1.100:8000/")
        connectionSettingsStore.setDeviceUuid(deviceUuid)

        fakeSource = FakeOemSource()
        fakeInspector = FakeCandidateInspector()
    }

    @Test
    fun `scan when source not configured returns skipped`() = runBlocking {
        fakeSource.isConfigured = false
        val scanner = RecordingScanner(
            source = fakeSource,
            repository = repository,
            connectionSettingsStore = connectionSettingsStore,
            inspector = fakeInspector,
            timeProvider = { currentTimeMs },
        )

        val result = scanner.scan()
        assertTrue(result.skipped)
        assertEquals(0, result.newTasksEnqueued)
        assertFalse(result.shouldEnqueueUploadWorker)
    }

    @Test
    fun `scan when connection settings missing returns skipped`() = runBlocking {
        connectionSettingsStore.clearAll()
        val scanner = RecordingScanner(
            source = fakeSource,
            repository = repository,
            connectionSettingsStore = connectionSettingsStore,
            inspector = fakeInspector,
            timeProvider = { currentTimeMs },
        )

        val result = scanner.scan()
        assertTrue(result.skipped)
        assertEquals(0, result.newTasksEnqueued)
        assertFalse(result.shouldEnqueueUploadWorker)
    }

    @Test
    fun `dedupe-before-hash skips existing candidate without calling inspector`() = runBlocking {
        val existingUri = "content://recordings/existing_1"
        val existingTask = UploadTaskEntity(
            idempotencyKey = "0000000000000000000000000000000000000000000000000000000000000001",
            contentUri = existingUri,
            originalFilename = "rec1.m4a",
            contentType = "audio/mp4",
            totalSize = 1000L,
            contentSha256 = "1111111111111111111111111111111111111111111111111111111111111111",
            status = UploadTaskStatus.COMPLETED,
            createdAtEpochMs = currentTimeMs - 500,
            updatedAtEpochMs = currentTimeMs - 500,
        )
        repository.enqueue(existingTask)

        val newUri = "content://recordings/new_2"
        fakeSource.candidates = listOf(
            RecordingCandidate(filePath = existingUri, endTimeMillis = currentTimeMs - 300_000L),
            RecordingCandidate(filePath = newUri, endTimeMillis = currentTimeMs - 300_000L),
        )

        fakeInspector.inspectionMap[newUri] = CandidateInspectionResult(
            safeFilename = "new_2.m4a",
            contentType = "audio/mp4",
            totalSize = 2000L,
            contentSha256 = "2222222222222222222222222222222222222222222222222222222222222222",
        )

        val scanner = RecordingScanner(
            source = fakeSource,
            repository = repository,
            connectionSettingsStore = connectionSettingsStore,
            inspector = fakeInspector,
            timeProvider = { currentTimeMs },
        )

        val result = scanner.scan()
        assertFalse(result.skipped)
        assertEquals(1, result.newTasksEnqueued)
        assertTrue(result.shouldEnqueueUploadWorker)

        // Ensure inspector was NOT called for existingUri
        assertFalse(fakeInspector.inspectedUris.contains(existingUri))
        assertTrue(fakeInspector.inspectedUris.contains(newUri))
    }

    @Test
    fun `recent-file skip ignores files modified within last 2 minutes`() = runBlocking {
        val recentUri = "content://recordings/recent_1"
        val oldUri = "content://recordings/old_2"

        // currentTimeMs = 1,000,000ms. Recent = modified 30s ago (970,000ms), Old = modified 5min ago (700,000ms)
        fakeSource.candidates = listOf(
            RecordingCandidate(filePath = recentUri, endTimeMillis = currentTimeMs - 30_000L),
            RecordingCandidate(filePath = oldUri, endTimeMillis = currentTimeMs - 300_000L),
        )

        fakeInspector.inspectionMap[oldUri] = CandidateInspectionResult(
            safeFilename = "old_2.m4a",
            contentType = "audio/mp4",
            totalSize = 5000L,
            contentSha256 = "3333333333333333333333333333333333333333333333333333333333333333",
        )

        val scanner = RecordingScanner(
            source = fakeSource,
            repository = repository,
            connectionSettingsStore = connectionSettingsStore,
            inspector = fakeInspector,
            timeProvider = { currentTimeMs },
        )

        val result = scanner.scan()
        assertEquals(1, result.newTasksEnqueued)

        assertFalse(fakeInspector.inspectedUris.contains(recentUri))
        assertTrue(fakeInspector.inspectedUris.contains(oldUri))
    }

    @Test
    fun `one bad candidate failure does not block rest of candidates`() = runBlocking {
        val badUri = "content://recordings/bad_1"
        val goodUri = "content://recordings/good_2"

        fakeSource.candidates = listOf(
            RecordingCandidate(filePath = badUri, endTimeMillis = currentTimeMs - 300_000L),
            RecordingCandidate(filePath = goodUri, endTimeMillis = currentTimeMs - 300_000L),
        )

        // badUri returns null or throws exception
        fakeInspector.inspectionMap[goodUri] = CandidateInspectionResult(
            safeFilename = "good_2.m4a",
            contentType = "audio/mp4",
            totalSize = 4000L,
            contentSha256 = "4444444444444444444444444444444444444444444444444444444444444444",
        )

        val scanner = RecordingScanner(
            source = fakeSource,
            repository = repository,
            connectionSettingsStore = connectionSettingsStore,
            inspector = fakeInspector,
            timeProvider = { currentTimeMs },
        )

        val result = scanner.scan()
        assertEquals(1, result.newTasksEnqueued)

        val enqueuedTask = repository.getTaskByContentUri(goodUri)
        assertNotNull(enqueuedTask)
        assertEquals("good_2.m4a", enqueuedTask?.originalFilename)
    }

    @Test
    fun `valid task metadata and idempotency key enqueued with PENDING status`() = runBlocking {
        val uri = "content://recordings/valid_1"
        fakeSource.candidates = listOf(
            RecordingCandidate(filePath = uri, endTimeMillis = currentTimeMs - 300_000L),
        )

        val expectedSha = "5555555555555555555555555555555555555555555555555555555555555555"
        val expectedSize = 8192L

        fakeInspector.inspectionMap[uri] = CandidateInspectionResult(
            safeFilename = "valid_1.m4a",
            contentType = "audio/mp4",
            totalSize = expectedSize,
            contentSha256 = expectedSha,
        )

        val expectedIdempotencyKey = IdempotencyKeyFactory.create(
            deviceId = connectionSettingsStore.getSettings()!!.deviceUuid,
            sourceType = "oem_recording",
            metadata = mapOf(
                "content_sha256" to expectedSha,
                "content_uri" to uri,
                "modified_at" to (currentTimeMs - 300_000L).toString(),
                "total_size" to expectedSize.toString(),
            ),
        )

        val scanner = RecordingScanner(
            source = fakeSource,
            repository = repository,
            connectionSettingsStore = connectionSettingsStore,
            inspector = fakeInspector,
            timeProvider = { currentTimeMs },
        )

        val result = scanner.scan()
        assertEquals(1, result.newTasksEnqueued)

        val task = repository.getTaskById(expectedIdempotencyKey)
        assertNotNull(task)
        assertEquals(UploadTaskStatus.PENDING, task?.status)
        assertEquals(uri, task?.contentUri)
        assertEquals("valid_1.m4a", task?.originalFilename)
        assertEquals("audio/mp4", task?.contentType)
        assertEquals(expectedSize, task?.totalSize)
        assertEquals(expectedSha, task?.contentSha256)
    }

    private class FakeOemSource : OemRecordingSource {
        override val name: String = "Fake Source"
        override var isConfigured: Boolean = true
        var candidates: List<RecordingCandidate> = emptyList()

        override fun queryRecordings(
            startTimeMillis: Long,
            endTimeMillis: Long,
        ): List<RecordingCandidate> = candidates
    }

    private class FakeCandidateInspector : CandidateInspector {
        val inspectedUris = mutableListOf<String>()
        val inspectionMap = mutableMapOf<String, CandidateInspectionResult>()

        override fun inspectCandidate(
            contentUri: String,
            fallbackFileName: String?,
        ): CandidateInspectionResult? {
            inspectedUris.add(contentUri)
            return inspectionMap[contentUri]
        }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = map[key] as? MutableSet<String> ?: defValues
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
