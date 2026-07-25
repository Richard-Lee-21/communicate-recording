package com.labours.communicaterecording.normalizer

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneNumberNormalizerTest {

    @Test
    fun `plain 11-digit mobile number unchanged`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("13800138000"))
    }

    @Test
    fun `strips spaces`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("138 0013 8000"))
    }

    @Test
    fun `strips hyphens`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("138-0013-8000"))
    }

    @Test
    fun `strips mixed punctuation`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("138 - 0013 - 8000"))
    }

    @Test
    fun `removes plus86 prefix`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("+86 138 0013 8000"))
    }

    @Test
    fun `removes 0086 prefix`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("008613800138000"))
    }

    @Test
    fun `removes plus86 with hyphens`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("+86-138-0013-8000"))
    }

    @Test
    fun `short number 110 preserved`() {
        assertEquals("110", PhoneNumberNormalizer.normalize("110"))
    }

    @Test
    fun `short number 10086 preserved`() {
        assertEquals("10086", PhoneNumberNormalizer.normalize("10086"))
    }

    @Test
    fun `short number with spaces`() {
        assertEquals("10086", PhoneNumberNormalizer.normalize("1 0 0 8 6"))
    }

    @Test
    fun `empty input returns empty`() {
        assertEquals("", PhoneNumberNormalizer.normalize(""))
    }

    @Test
    fun `whitespace only returns empty`() {
        assertEquals("", PhoneNumberNormalizer.normalize("   "))
    }

    @Test
    fun `dots stripped`() {
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("138.0013.8000"))
    }

    @Test
    fun `landline with area code`() {
        assertEquals("02112345678", PhoneNumberNormalizer.normalize("021-1234-5678"))
    }

    @Test
    fun `86 prefix not removed for 11 digit number`() {
        // "86" + 9 digits = 11 digits total, looks like a normal number starting with 86
        assertEquals("86123456789", PhoneNumberNormalizer.normalize("86123456789"))
    }

    @Test
    fun `86 prefix removed for 13 digit number`() {
        // "86" + 11 digits = 13 digits total, clearly has international prefix
        assertEquals("13800138000", PhoneNumberNormalizer.normalize("8613800138000"))
    }

    @Test
    fun `duplicate numbers normalize identically`() {
        val a = PhoneNumberNormalizer.normalize("+86-138-0013-8000")
        val b = PhoneNumberNormalizer.normalize("0086 138 0013 8000")
        val c = PhoneNumberNormalizer.normalize("13800138000")
        assertEquals(a, b)
        assertEquals(b, c)
    }
}
