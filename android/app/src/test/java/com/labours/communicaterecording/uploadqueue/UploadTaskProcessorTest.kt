package com.labours.communicaterecording.uploadqueue

import android.content.SharedPreferences
import com.labours.communicaterecording.network.CreateOrResumeRequest
import com.labours.communicaterecording.network.ResumableUploadApi
import com.labours.communicaterecording.network.ServerUploadSession
import com.labours.communicaterecording.network.UploadApiException
import com.labours.communicaterecording.settings.UploadConnectionSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.UUID

class UploadTaskProcessorTest {

    private lateinit var dao: FakeUploadTaskDao
    private lateinit var repository: UploadTaskRepository
    private lateinit var fakeSharedPreferences: FakeSharedPreferences
    private lateinit var settingsStore: UploadConnectionSettingsStore
    private lateinit var fakeApi: FakeResumableUploadApi
    private lateinit var fakeContentSource: FakeUploadContentSource
    private lateinit var processor: UploadTaskProcessor

    private val idempotencyKey = "0000000000000000000000000000000000000000000000000000000000000001"
    private val contentSha256 = "1111111111111111111111111111111111111111111111111111111111111111"
    private val deviceUuid = "123e4567-e89b-12d3-a456-426614174000"
    private val baseUrl = "http://192.168.1.100:8000/"

    @Before
    fun setUp() {
        dao = FakeUploadTaskDao()
        repository = UploadTaskRepositoryImpl(dao)
        fakeSharedPreferences = FakeSharedPreferences()
        settingsStore = UploadConnectionSettingsStore(fakeSharedPreferences)
        settingsStore.setBaseUrl(baseUrl)
        settingsStore.setDeviceUuid(deviceUuid)

        fakeApi = FakeResumableUploadApi()
        fakeContentSource = FakeUploadContentSource()

        processor = UploadTaskProcessor(
            repository = repository,
            api = fakeApi,
            contentSource = fakeContentSource,
            connectionSettingsStore = settingsStore,
            retryPolicy = UploadRetryPolicy(),
            timeProvider = { 1000L },
        )
    }

    private fun createUploadingTask(
        totalSize: Long = 2_621_440L, // 2.5 MiB
        serverUploadId: String? = null,
        confirmedOffset: Long = 0L,
    ): UploadTaskEntity {
        return UploadTaskEntity(
            idempotencyKey = idempotencyKey,
            contentUri = "content://media/external/audio/media/1",
            originalFilename = "recording.mp3",
            contentType = "audio/mpeg",
            totalSize = totalSize,
            contentSha256 = contentSha256,
            serverUploadId = serverUploadId,
            confirmedOffset = confirmedOffset,
            status = UploadTaskStatus.UPLOADING,
            attemptCount = 0,
            nextAttemptAtEpochMs = 0L,
            createdAtEpochMs = 500L,
            updatedAtEpochMs = 500L,
        )
    }

    @Test
    fun `fresh upload creates session, uploads chunks with PENDING status, mandatorily calls complete and validates COMPLETED response`() = runBlocking {
        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.COMPLETED, result)
        assertTrue(fakeApi.completeCalled)
        assertNotNull(fakeApi.completeReturnedSession)
        assertEquals("COMPLETED", fakeApi.completeReturnedSession?.status)
        val updatedTask = repository.getTaskById(idempotencyKey)!!
        assertEquals(UploadTaskStatus.COMPLETED, updatedTask.status)
        assertEquals(2_621_440L, updatedTask.confirmedOffset)
    }

    @Test
    fun `resume from nonzero server offset starts chunk upload from confirmed offset`() = runBlocking {
        val serverUploadId = "sess-nonzero-123"
        fakeApi.presetSession(
            ServerUploadSession(
                id = serverUploadId,
                deviceId = deviceUuid,
                idempotencyKey = idempotencyKey,
                contentSha256 = contentSha256,
                totalSize = 2_621_440L,
                receivedBytes = 1_048_576L, // 1 MiB already on server
                originalFilename = "recording.mp3",
                contentType = "audio/mpeg",
                status = "PENDING",
                createdAt = "2026-01-01T00:00:00Z",
                updatedAt = "2026-01-01T00:00:00Z",
            ),
        )

        val task = createUploadingTask(
            totalSize = 2_621_440L,
            serverUploadId = serverUploadId,
            confirmedOffset = 0L,
        )
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.COMPLETED, result)
        assertTrue(fakeApi.completeCalled)
        val updatedTask = repository.getTaskById(idempotencyKey)!!
        assertEquals(UploadTaskStatus.COMPLETED, updatedTask.status)
        assertEquals(2_621_440L, updatedTask.confirmedOffset)
    }

    @Test
    fun `server already complete marks local task completed immediately`() = runBlocking {
        val serverUploadId = "sess-completed-999"
        fakeApi.presetSession(
            ServerUploadSession(
                id = serverUploadId,
                deviceId = deviceUuid,
                idempotencyKey = idempotencyKey,
                contentSha256 = contentSha256,
                totalSize = 2_621_440L,
                receivedBytes = 2_621_440L,
                originalFilename = "recording.mp3",
                contentType = "audio/mpeg",
                status = "COMPLETED",
                createdAt = "2026-01-01T00:00:00Z",
                updatedAt = "2026-01-01T00:00:00Z",
            ),
        )

        val task = createUploadingTask(totalSize = 2_621_440L, serverUploadId = serverUploadId)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.COMPLETED, result)
        val updatedTask = repository.getTaskById(idempotencyKey)!!
        assertEquals(UploadTaskStatus.COMPLETED, updatedTask.status)
    }

    @Test
    fun `session validation mismatch in createOrResume fails task permanently`() = runBlocking {
        fakeApi.customCreateOrResumeSession = ServerUploadSession(
            id = "sess-mismatch",
            deviceId = "WRONG_DEVICE_UUID",
            idempotencyKey = idempotencyKey,
            contentSha256 = contentSha256,
            totalSize = 2_621_440L,
            receivedBytes = 0L,
            originalFilename = "recording.mp3",
            contentType = "audio/mpeg",
            status = "PENDING",
            createdAt = "2026-01-01T00:00:00Z",
            updatedAt = "2026-01-01T00:00:00Z",
        )

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.FAILED, result)
        val updatedTask = repository.getTaskById(idempotencyKey)!!
        assertEquals(UploadTaskStatus.FAILED, updatedTask.status)
    }

    @Test
    fun `invalid status or offset range in session response fails task permanently`() = runBlocking {
        val serverUploadId = "sess-invalid-status"
        fakeApi.presetSession(
            ServerUploadSession(
                id = serverUploadId,
                deviceId = deviceUuid,
                idempotencyKey = idempotencyKey,
                contentSha256 = contentSha256,
                totalSize = 2_621_440L,
                receivedBytes = 0L,
                originalFilename = "recording.mp3",
                contentType = "audio/mpeg",
                status = "UNKNOWN_STATUS",
                createdAt = "2026-01-01T00:00:00Z",
                updatedAt = "2026-01-01T00:00:00Z",
            ),
        )

        val task = createUploadingTask(totalSize = 2_621_440L, serverUploadId = serverUploadId)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.FAILED, result)
    }

    @Test
    fun `complete endpoint returning non-completed status fails task permanently`() = runBlocking {
        fakeApi.customCompleteResponse = ServerUploadSession(
            id = "sess-complete-fail",
            deviceId = deviceUuid,
            idempotencyKey = idempotencyKey,
            contentSha256 = contentSha256,
            totalSize = 2_621_440L,
            receivedBytes = 2_621_440L,
            originalFilename = "recording.mp3",
            contentType = "audio/mpeg",
            status = "PENDING", // Invalid status after complete endpoint call
            createdAt = "2026-01-01T00:00:00Z",
            updatedAt = "2026-01-01T00:00:00Z",
        )

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertTrue(fakeApi.completeCalled)
        assertEquals(ProcessResult.FAILED, result)
    }

    @Test
    fun `rethrows CancellationException when thrown during openStream`() = runBlocking {
        fakeContentSource.shouldThrowCancellationOnOpen = true

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        try {
            processor.processTask(claimedTask)
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            // Expected
        }
    }

    @Test
    fun `rethrows CancellationException when thrown during readChunk`() = runBlocking {
        fakeContentSource.shouldThrowCancellationOnRead = true

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        try {
            processor.processTask(claimedTask)
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            // Expected
        }
    }

    @Test
    fun `rethrows CancellationException when thrown during uploadChunk`() = runBlocking {
        fakeApi.shouldThrowCancellationOnChunk = true

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        try {
            processor.processTask(claimedTask)
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            // Expected
        }
    }

    @Test
    fun `rethrows CancellationException when thrown during complete`() = runBlocking {
        fakeApi.shouldThrowCancellationOnComplete = true

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        try {
            processor.processTask(claimedTask)
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            // Expected
        }
    }

    @Test
    fun `offset reconciliation closes existing stream and reopens at new offset on 409 mismatch`() = runBlocking {
        fakeApi.simulateOffsetMismatchOnFirstChunk = true
        fakeApi.offsetMismatchExpectedOffset = 1_048_576L // Server actually has 1 MiB

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.COMPLETED, result)
        assertTrue("Streams opened should be >= 2 due to reopen after 409", fakeContentSource.streamsOpened >= 2)
        assertTrue("Streams closed should be >= 2", fakeContentSource.streamsClosed >= 2)
        val updatedTask = repository.getTaskById(idempotencyKey)!!
        assertEquals(UploadTaskStatus.COMPLETED, updatedTask.status)
        assertEquals(2_621_440L, updatedTask.confirmedOffset)
    }

    @Test
    fun `offset mismatch followed by transient status failure schedules retry`() = runBlocking {
        fakeApi.simulateOffsetMismatchOnFirstChunk = true
        fakeApi.offsetMismatchExpectedOffset = 1_048_576L
        fakeApi.statusExceptionAfterOffsetMismatch = UploadApiException(
            message = "Server error",
            statusCode = 503,
            isRetryable = true,
        )

        val task = createUploadingTask(totalSize = 2_621_440L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.RETRY_SCHEDULED, result)
        val stored = repository.getTaskById(idempotencyKey)!!
        assertEquals(UploadTaskStatus.RETRY_WAIT, stored.status)
        assertEquals("Server error", stored.lastError)
    }

    @Test
    fun `final short chunk uses remaining byte count`() = runBlocking {
        val task = createUploadingTask(totalSize = 1_048_576L + 17L)
        repository.enqueue(task.copy(status = UploadTaskStatus.PENDING))
        val claimedTask = repository.claimNextReady(nowEpochMs = 1000L)!!

        val result = processor.processTask(claimedTask)

        assertEquals(ProcessResult.COMPLETED, result)
        assertTrue(fakeApi.completeCalled)
        assertEquals(listOf(1_048_576, 17), fakeApi.uploadedChunkSizes)
    }

    // Fakes for tests

    private class FakeResumableUploadApi : ResumableUploadApi {
        private val sessions = mutableMapOf<String, ServerUploadSession>()
        var completeCalled = false
        var completeReturnedSession: ServerUploadSession? = null
        var shouldThrowRetryableExceptionOnChunk = false
        var shouldThrowPermanentExceptionOnCreate = false
        var shouldThrowCancellationOnChunk = false
        var shouldThrowCancellationOnComplete = false
        var simulateOffsetMismatchOnFirstChunk = false
        var offsetMismatchExpectedOffset: Long = 0L
        var statusExceptionAfterOffsetMismatch: Exception? = null
        val uploadedChunkSizes = mutableListOf<Int>()
        var customCreateOrResumeSession: ServerUploadSession? = null
        var customChunkResponse: ServerUploadSession? = null
        var customCompleteResponse: ServerUploadSession? = null
        private var chunkCount = 0

        fun presetSession(session: ServerUploadSession) {
            sessions[session.id] = session
        }

        override suspend fun createOrResume(
            baseUrl: String,
            request: CreateOrResumeRequest,
        ): ServerUploadSession {
            if (shouldThrowPermanentExceptionOnCreate) {
                throw UploadApiException("Bad request metadata", statusCode = 400, isRetryable = false)
            }
            if (customCreateOrResumeSession != null) {
                return customCreateOrResumeSession!!
            }
            val existing = sessions.values.firstOrNull { it.idempotencyKey == request.idempotencyKey }
            if (existing != null) return existing

            val newId = "sess-" + UUID.randomUUID().toString()
            val newSession = ServerUploadSession(
                id = newId,
                deviceId = request.deviceId,
                idempotencyKey = request.idempotencyKey,
                contentSha256 = request.contentSha256,
                totalSize = request.totalSize,
                receivedBytes = 0L,
                originalFilename = request.originalFilename,
                contentType = request.contentType,
                status = "PENDING",
                createdAt = "2026-01-01T00:00:00Z",
                updatedAt = "2026-01-01T00:00:00Z",
            )
            sessions[newId] = newSession
            return newSession
        }

        override suspend fun getStatus(baseUrl: String, uploadId: String): ServerUploadSession {
            statusExceptionAfterOffsetMismatch?.let { exception ->
                statusExceptionAfterOffsetMismatch = null
                throw exception
            }
            return sessions[uploadId] ?: throw UploadApiException("Not found", statusCode = 404, isRetryable = false)
        }

        override suspend fun uploadChunk(
            baseUrl: String,
            uploadId: String,
            offset: Long,
            chunkData: ByteArray,
        ): ServerUploadSession {
            if (shouldThrowCancellationOnChunk) {
                throw CancellationException("Simulated cancellation during uploadChunk")
            }
            chunkCount++
            if (shouldThrowRetryableExceptionOnChunk) {
                throw UploadApiException("Server error 503", statusCode = 503, isRetryable = true)
            }

            if (simulateOffsetMismatchOnFirstChunk && chunkCount == 1) {
                simulateOffsetMismatchOnFirstChunk = false
                val current = sessions[uploadId]!!
                val updated = current.copy(receivedBytes = offsetMismatchExpectedOffset)
                sessions[uploadId] = updated
                throw UploadApiException(
                    message = "Offset mismatch",
                    statusCode = 409,
                    expectedOffset = offsetMismatchExpectedOffset,
                    isRetryable = false,
                )
            }

            val current = sessions[uploadId] ?: throw UploadApiException("Not found", statusCode = 404, isRetryable = false)
            if (offset != current.receivedBytes) {
                throw UploadApiException(
                    message = "Offset mismatch",
                    statusCode = 409,
                    expectedOffset = current.receivedBytes,
                    isRetryable = false,
                )
            }

            if (customChunkResponse != null) {
                return customChunkResponse!!
            }

            uploadedChunkSizes += chunkData.size
            val newBytes = current.receivedBytes + chunkData.size
            val updated = current.copy(
                receivedBytes = newBytes,
                status = "PENDING",
            )
            sessions[uploadId] = updated
            return updated
        }

        override suspend fun complete(baseUrl: String, uploadId: String): ServerUploadSession {
            completeCalled = true
            if (shouldThrowCancellationOnComplete) {
                throw CancellationException("Simulated cancellation during complete")
            }
            if (customCompleteResponse != null) {
                completeReturnedSession = customCompleteResponse
                return customCompleteResponse!!
            }
            val current = sessions[uploadId] ?: throw UploadApiException("Not found", statusCode = 404, isRetryable = false)
            val updated = current.copy(status = "COMPLETED", receivedBytes = current.totalSize)
            sessions[uploadId] = updated
            completeReturnedSession = updated
            return updated
        }
    }

    private class FakeUploadContentSource : UploadContentSource {
        var maxAvailableBytes: Long = Long.MAX_VALUE
        var shouldThrowCancellationOnOpen = false
        var shouldThrowCancellationOnRead = false
        var streamsOpened = 0
        var streamsClosed = 0

        override suspend fun openStream(
            contentUri: String,
            startOffset: Long,
        ): UploadContentStream {
            if (shouldThrowCancellationOnOpen) {
                throw CancellationException("Simulated cancellation during openStream")
            }
            streamsOpened++
            return object : UploadContentStream {
                private var currentOffset = startOffset

                override suspend fun readChunk(maxBytes: Int): ByteArray {
                    if (shouldThrowCancellationOnRead) {
                        throw CancellationException("Simulated cancellation during readChunk")
                    }
                    if (currentOffset >= maxAvailableBytes) {
                        throw IOException("End of file reached prematurely")
                    }
                    val available = minOf(maxBytes.toLong(), maxAvailableBytes - currentOffset).toInt()
                    currentOffset += available
                    return ByteArray(available) { 0x42 }
                }

                override fun close() {
                    streamsClosed++
                }
            }
        }

        override suspend fun readChunk(
            contentUri: String,
            offset: Long,
            maxBytes: Int,
        ): ByteArray {
            return openStream(contentUri, offset).use { stream ->
                stream.readChunk(maxBytes)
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
