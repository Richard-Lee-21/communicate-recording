package com.labours.communicaterecording.uploadqueue

import java.io.Closeable
import java.io.IOException

interface UploadContentStream : Closeable {
    @Throws(IOException::class)
    suspend fun readChunk(maxBytes: Int): ByteArray
}

interface UploadContentSource {
    @Throws(IOException::class)
    suspend fun openStream(contentUri: String, startOffset: Long): UploadContentStream

    @Throws(IOException::class)
    suspend fun readChunk(contentUri: String, offset: Long, maxBytes: Int): ByteArray
}
