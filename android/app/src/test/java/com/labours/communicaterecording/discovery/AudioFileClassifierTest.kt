package com.labours.communicaterecording.discovery

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFileClassifierTest {

    @Test
    fun `recognizes audio mime types regardless of extension`() {
        assertTrue(AudioFileClassifier.isAudioFile("audio/mp3", null))
        assertTrue(AudioFileClassifier.isAudioFile("audio/aac", "file.unknown"))
        assertTrue(AudioFileClassifier.isAudioFile("audio/wav", "file.txt"))
        assertTrue(AudioFileClassifier.isAudioFile("audio/x-m4a", null))
        assertTrue(AudioFileClassifier.isAudioFile("audio/3gpp", null))
        assertTrue(AudioFileClassifier.isAudioFile("audio/amr", null))
        assertTrue(AudioFileClassifier.isAudioFile("audio/flac", null))
        assertTrue(AudioFileClassifier.isAudioFile("audio/ogg", null))
    }

    @Test
    fun `handles mime type case insensitively`() {
        assertTrue(AudioFileClassifier.isAudioFile("AUDIO/MP3", null))
        assertTrue(AudioFileClassifier.isAudioFile("Audio/Aac", null))
        assertTrue(AudioFileClassifier.isAudioFile("AuDiO/wAv", null))
    }

    @Test
    fun `recognizes audio files by extension allowlist`() {
        val extensions = listOf(
            "mp3", "m4a", "wav", "aac", "amr",
            "3gp", "3gpp", "ogg", "flac", "opus",
            "wma", "caf", "awb"
        )
        for (ext in extensions) {
            assertTrue("Expected extension .$ext to be recognized", AudioFileClassifier.isAudioFile(null, "recording.$ext"))
            assertTrue("Expected extension .$ext to be recognized with generic mime", AudioFileClassifier.isAudioFile("application/octet-stream", "recording.$ext"))
        }
    }

    @Test
    fun `handles extension case insensitively`() {
        assertTrue(AudioFileClassifier.isAudioFile(null, "REC_001.MP3"))
        assertTrue(AudioFileClassifier.isAudioFile(null, "REC_002.M4a"))
        assertTrue(AudioFileClassifier.isAudioFile(null, "REC_003.WAV"))
        assertTrue(AudioFileClassifier.isAudioFile(null, "REC_004.Aac"))
        assertTrue(AudioFileClassifier.isAudioFile(null, "REC_005.AmR"))
    }

    @Test
    fun `recognizes files with multiple dots in filename`() {
        assertTrue(AudioFileClassifier.isAudioFile(null, "call.13800138000.20260725.mp3"))
        assertTrue(AudioFileClassifier.isAudioFile(null, "backup.audio.file.M4A"))
    }

    @Test
    fun `rejects non-audio files and extensions`() {
        assertFalse(AudioFileClassifier.isAudioFile("image/jpeg", "photo.jpg"))
        assertFalse(AudioFileClassifier.isAudioFile("video/mp4", "movie.mp4"))
        assertFalse(AudioFileClassifier.isAudioFile("text/plain", "notes.txt"))
        assertFalse(AudioFileClassifier.isAudioFile("application/pdf", "document.pdf"))
        assertFalse(AudioFileClassifier.isAudioFile(null, "image.png"))
        assertFalse(AudioFileClassifier.isAudioFile(null, "archive.zip"))
        assertFalse(AudioFileClassifier.isAudioFile(null, "script.py"))
        assertFalse(AudioFileClassifier.isAudioFile(null, "data.bin"))
    }

    @Test
    fun `rejects empty null or missing extensions`() {
        assertFalse(AudioFileClassifier.isAudioFile(null, null))
        assertFalse(AudioFileClassifier.isAudioFile("", ""))
        assertFalse(AudioFileClassifier.isAudioFile(null, "no_extension"))
        assertFalse(AudioFileClassifier.isAudioFile(null, "trailing_dot."))
        assertFalse(AudioFileClassifier.isAudioFile(null, ".gitignore"))
    }
}
