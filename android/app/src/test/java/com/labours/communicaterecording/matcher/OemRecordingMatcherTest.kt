package com.labours.communicaterecording.matcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OemRecordingMatcherTest {

    private val matcher = OemRecordingMatcher(
        threshold = 50.0,
        margin = 10.0,
        endTimeDeltaMaxMs = 30_000L,
        durationDeltaMaxSec = 10,
    )

    private val baseCall = CallRecordCandidate(
        id = "call-1",
        phoneNumber = "13800138000",
        endTimeMillis = 1_000_000L,
        durationSeconds = 120,
    )

    // ---- Normal matching ----

    @Test
    fun `exact match returns Matched`() {
        val rec = RecordingCandidate(
            filePath = "recording_13800138000_1000000.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val result = matcher.match(baseCall, listOf(rec))
        assertTrue(result is MatchResult.Matched)
        assertEquals(100.0, (result as MatchResult.Matched).score, 0.001)
    }

    @Test
    fun `number with plus86 prefix still matches`() {
        val rec = RecordingCandidate(
            filePath = "call.amr",
            phoneNumber = "+86-138-0013-8000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val result = matcher.match(baseCall, listOf(rec))
        assertTrue(result is MatchResult.Matched)
    }

    @Test
    fun `close time and duration match`() {
        val rec = RecordingCandidate(
            filePath = "call.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_005_000L,   // 5s off
            durationSeconds = 118,         // 2s off
        )
        val result = matcher.match(baseCall, listOf(rec))
        assertTrue(result is MatchResult.Matched)
        val matched = result as MatchResult.Matched
        assertTrue(matched.score > 50.0)
    }

    // ---- Unmatched ----

    @Test
    fun `empty recording list returns Unmatched`() {
        val result = matcher.match(baseCall, emptyList())
        assertTrue(result is MatchResult.Unmatched)
    }

    @Test
    fun `completely different recording returns Unmatched`() {
        val rec = RecordingCandidate(
            filePath = "unknown.amr",
            phoneNumber = "15900000000",
            endTimeMillis = 2_000_000L,
            durationSeconds = 5,
        )
        val result = matcher.match(baseCall, listOf(rec))
        assertTrue(result is MatchResult.Unmatched)
    }

    @Test
    fun `recording with no metadata and no filename evidence returns Unmatched`() {
        val rec = RecordingCandidate(
            filePath = "random_file.amr",
        )
        val result = matcher.match(baseCall, listOf(rec))
        assertTrue(result is MatchResult.Unmatched)
    }

    // ---- Ambiguous ----

    @Test
    fun `two similar candidates returns Ambiguous`() {
        val rec1 = RecordingCandidate(
            filePath = "a.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val rec2 = RecordingCandidate(
            filePath = "b.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_001_000L,   // only 1s off
            durationSeconds = 121,         // only 1s off
        )
        val result = matcher.match(baseCall, listOf(rec1, rec2))
        assertTrue("Expected Ambiguous but got $result", result is MatchResult.Ambiguous)
    }

    @Test
    fun `two candidates with sufficient margin returns Matched`() {
        val rec1 = RecordingCandidate(
            filePath = "13800138000_good.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        // Completely different number and time — very low score
        val rec2 = RecordingCandidate(
            filePath = "other.amr",
            phoneNumber = "15999999999",
            endTimeMillis = 5_000_000L,
            durationSeconds = 300,
        )
        val result = matcher.match(baseCall, listOf(rec1, rec2))
        assertTrue("Expected Matched but got $result", result is MatchResult.Matched)
    }

    // ---- Scoring details ----

    @Test
    fun `filename evidence adds 10 points`() {
        val recWith = RecordingCandidate(
            filePath = "13800138000.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val recWithout = RecordingCandidate(
            filePath = "recording.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val scoreWith = matcher.score(baseCall, recWith)
        val scoreWithout = matcher.score(baseCall, recWithout)
        assertEquals(10.0, scoreWith - scoreWithout, 0.001)
    }

    @Test
    fun `time delta at max boundary scores zero`() {
        val rec = RecordingCandidate(
            filePath = "call.amr",
            phoneNumber = null,
            endTimeMillis = baseCall.endTimeMillis + 30_000L,
            durationSeconds = null,
        )
        val score = matcher.score(baseCall, rec)
        assertEquals(0.0, score, 0.001)
    }

    @Test
    fun `duration delta at max boundary scores zero`() {
        val rec = RecordingCandidate(
            filePath = "call.amr",
            phoneNumber = null,
            endTimeMillis = null,
            durationSeconds = baseCall.durationSeconds + 10,
        )
        val score = matcher.score(baseCall, rec)
        assertEquals(0.0, score, 0.001)
    }

    // ---- No hard-coded directory ----

    @Test
    fun `arbitrary file paths accepted`() {
        val rec = RecordingCandidate(
            filePath = "13800138000.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val result = matcher.match(baseCall, listOf(rec))
        assertTrue(result is MatchResult.Matched)
    }

    // ---- Issue #4: identical candidates → Ambiguous, low-confidence → never Matched ----

    @Test
    fun `identical duplicate candidates remain Ambiguous and low-confidence candidate never becomes Matched`() {
        // 两个完全相同的候选（仅 filePath 不同）→ 必须是 Ambiguous
        val perfectRec = RecordingCandidate(
            filePath = "dup_alpha.amr",
            phoneNumber = "13800138000",
            endTimeMillis = 1_000_000L,
            durationSeconds = 120,
        )
        val duplicate = perfectRec.copy(filePath = "dup_beta.amr")
        val resultAmbiguous = matcher.match(baseCall, listOf(perfectRec, duplicate))
        assertTrue(
            "Two identical recording candidates must produce Ambiguous, got $resultAmbiguous",
            resultAmbiguous is MatchResult.Ambiguous,
        )

        // 低置信度候选（无号码匹配、无时间匹配、无文件名证据）→ 不能变成 Matched
        val lowConfidenceRec = RecordingCandidate(
            filePath = "unrelated_file.opus",
            phoneNumber = "19999999999",
            endTimeMillis = 9_999_999L,
            durationSeconds = 999,
        )
        val resultLow = matcher.match(baseCall, listOf(lowConfidenceRec))
        assertTrue(
            "Low-confidence candidate must not become Matched, got $resultLow",
            resultLow is MatchResult.Unmatched,
        )
    }
}
