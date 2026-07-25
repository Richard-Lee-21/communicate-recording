package com.labours.communicaterecording.merger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualPatchMergerTest {

    @Test
    fun `all unlocked keys are applied`() {
        val result = ManualPatchMerger.apply(
            currentValues = mapOf("name" to "old", "phone" to "000"),
            lockedKeys = emptySet(),
            patch = mapOf("name" to "new", "phone" to "138"),
        )
        assertEquals(mapOf("name" to "new", "phone" to "138"), result.applied)
        assertTrue(result.conflicts.isEmpty())
    }

    @Test
    fun `locked key produces conflict with suggestion`() {
        val result = ManualPatchMerger.apply(
            currentValues = mapOf("name" to "locked_value"),
            lockedKeys = setOf("name"),
            patch = mapOf("name" to "ai_suggestion"),
        )
        assertTrue(result.applied.isEmpty())
        assertEquals(1, result.conflicts.size)
        val suggestion = result.conflicts["name"]!!
        assertEquals("locked_value", suggestion.currentValue)
        assertEquals("ai_suggestion", suggestion.suggestedValue)
    }

    @Test
    fun `mixed locked and unlocked keys`() {
        val result = ManualPatchMerger.apply(
            currentValues = mapOf("name" to "locked_name", "phone" to "000", "addr" to "old_addr"),
            lockedKeys = setOf("name"),
            patch = mapOf("name" to "new_name", "phone" to "138", "addr" to "new_addr"),
        )
        assertEquals(mapOf("phone" to "138", "addr" to "new_addr"), result.applied)
        assertEquals(1, result.conflicts.size)
        assertEquals("locked_name", result.conflicts["name"]!!.currentValue)
    }

    @Test
    fun `empty patch returns empty results`() {
        val result = ManualPatchMerger.apply(
            currentValues = mapOf("name" to "val"),
            lockedKeys = setOf("name"),
            patch = emptyMap(),
        )
        assertTrue(result.applied.isEmpty())
        assertTrue(result.conflicts.isEmpty())
    }

    @Test
    fun `patching key not in currentValues still applied if unlocked`() {
        val result = ManualPatchMerger.apply(
            currentValues = emptyMap(),
            lockedKeys = emptySet(),
            patch = mapOf("newField" to "value"),
        )
        assertEquals(mapOf("newField" to "value"), result.applied)
    }

    @Test
    fun `locked key not in currentValues records empty current value`() {
        val result = ManualPatchMerger.apply(
            currentValues = emptyMap(),
            lockedKeys = setOf("missing"),
            patch = mapOf("missing" to "suggested"),
        )
        assertEquals(1, result.conflicts.size)
        assertEquals("", result.conflicts["missing"]!!.currentValue)
        assertEquals("suggested", result.conflicts["missing"]!!.suggestedValue)
    }

    @Test
    fun `multiple locked keys all reported`() {
        val result = ManualPatchMerger.apply(
            currentValues = mapOf("a" to "va", "b" to "vb"),
            lockedKeys = setOf("a", "b"),
            patch = mapOf("a" to "na", "b" to "nb"),
        )
        assertTrue(result.applied.isEmpty())
        assertEquals(2, result.conflicts.size)
    }
}
