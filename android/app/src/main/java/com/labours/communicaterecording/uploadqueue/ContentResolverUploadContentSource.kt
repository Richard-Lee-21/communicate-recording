package com.labours.communicaterecording.uploadqueue

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

class ContentResolverUploadContentSource(
    private val context: Context,
) : UploadContentSource {

    override suspend fun openStream(
        contentUri: String,
        startOffset: Long,
    ): UploadContentStream = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        val inputStream: InputStream = try {
            context.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to open content URI input stream")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is IOException) throw e
            throw IOException("Unable to open content URI input stream", e)
        }

        try {
            skipExact(inputStream, startOffset)
        } catch (e: Exception) {
            try {
                inputStream.close()
            } catch (_: Exception) {
            }
            if (e is CancellationException) throw e
            throw e
        }

        object : UploadContentStream {
            override suspend fun readChunk(maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
                try {
                    readBounded(inputStream, maxBytes)
                } catch (e: CancellationException) {
                    throw e
                }
            }

            override fun close() {
                try {
                    inputStream.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    override suspend fun readChunk(
        contentUri: String,
        offset: Long,
        maxBytes: Int,
    ): ByteArray = withContext(Dispatchers.IO) {
        openStream(contentUri, offset).use { stream ->
            stream.readChunk(maxBytes)
        }
    }

    private fun skipExact(stream: InputStream, offset: Long) {
        var remaining = offset
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val b = stream.read()
                if (b == -1) {
                    break
                }
                remaining -= 1
            }
        }
        if (remaining != 0L) {
            throw IOException("Failed to skip exact requested offset $offset (remaining $remaining)")
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        var totalRead = 0
        while (totalRead < maxBytes) {
            val bytesRead = stream.read(buffer, totalRead, maxBytes - totalRead)
            if (bytesRead == -1) break
            totalRead += bytesRead
        }
        return if (totalRead == maxBytes) {
            buffer
        } else {
            buffer.copyOf(totalRead)
        }
    }
}
