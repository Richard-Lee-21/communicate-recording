package com.labours.communicaterecording.scan

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

class ContentResolverCandidateInspector(
    private val context: Context,
) : CandidateInspector {

    override fun inspectCandidate(
        contentUri: String,
        fallbackFileName: String?,
    ): CandidateInspectionResult? {
        val uri = try {
            Uri.parse(contentUri)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }

        val safeFilename = getSafeFilename(uri, fallbackFileName)
        val contentType = getContentType(uri, safeFilename)

        val (sha256Hex, totalSize) = readAndHashStream(uri) ?: return null
        if (totalSize <= 0L) {
            return null
        }

        return CandidateInspectionResult(
            safeFilename = safeFilename,
            contentType = contentType,
            totalSize = totalSize,
            contentSha256 = sha256Hex,
        )
    }

    private fun getSafeFilename(uri: Uri, fallback: String?): String {
        var name: String? = null
        try {
            val cursor = context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )
            try {
                if (cursor != null && cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        name = cursor.getString(idx)
                    }
                }
            } finally {
                cursor?.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ignore query failures
        }

        if (name.isNullOrBlank()) {
            name = fallback?.takeIf { it.isNotBlank() }
        }
        if (name.isNullOrBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\')
        }
        if (name.isNullOrBlank()) {
            name = "recording.m4a"
        }

        return sanitizeFilename(name)
    }

    private fun sanitizeFilename(input: String): String {
        val cleaned = input.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t\\u0000]"), "_")
        return cleaned.ifBlank { "recording.m4a" }.take(MAX_FILENAME_LENGTH)
    }

    private fun getContentType(uri: Uri, filename: String): String {
        val resolvedType = try {
            context.contentResolver.getType(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (!resolvedType.isNullOrBlank() && resolvedType != "application/octet-stream") {
            return resolvedType
        }

        val ext = filename.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "m4a", "mp4", "aac" -> "audio/mp4"
            "amr" -> "audio/amr"
            "3gp", "3gpp" -> "audio/3gpp"
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "opus" -> "audio/opus"
            else -> resolvedType ?: "audio/mp4"
        }
    }

    private fun readAndHashStream(uri: Uri): Pair<String, Long>? {
        val inputStream: InputStream = try {
            context.contentResolver.openInputStream(uri) ?: return null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }

        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            var totalBytes = 0L
            var bytesRead: Int
            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                if (bytesRead > 0) {
                    digest.update(buffer, 0, bytesRead)
                    totalBytes += bytesRead
                }
            }
            val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
            Pair(sha256Hex, totalBytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            try {
                inputStream.close()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val MAX_FILENAME_LENGTH = 255
    }
}
