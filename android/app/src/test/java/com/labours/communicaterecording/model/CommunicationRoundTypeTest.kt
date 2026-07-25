package com.labours.communicaterecording.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunicationRoundTypeTest {

    @Test
    fun `PHONE is remote`() {
        assertTrue(CommunicationRoundType.PHONE.isRemote)
    }

    @Test
    fun `SMS is remote`() {
        assertTrue(CommunicationRoundType.SMS.isRemote)
    }

    @Test
    fun `ONSITE is not remote`() {
        assertFalse(CommunicationRoundType.ONSITE.isRemote)
    }

    @Test
    fun `PHONE and SMS are independent from ONSITE`() {
        assertNotEquals(CommunicationRoundType.PHONE, CommunicationRoundType.ONSITE)
        assertNotEquals(CommunicationRoundType.SMS, CommunicationRoundType.ONSITE)
    }

    @Test
    fun `PHONE and SMS are independent from each other`() {
        assertNotEquals(CommunicationRoundType.PHONE, CommunicationRoundType.SMS)
    }

    @Test
    fun `enum has exactly three values`() {
        assertEquals(3, CommunicationRoundType.entries.size)
    }

    @Test
    fun `remote types are PHONE and SMS only`() {
        val remoteTypes = CommunicationRoundType.entries.filter { it.isRemote }
        assertEquals(
            setOf(CommunicationRoundType.PHONE, CommunicationRoundType.SMS),
            remoteTypes.toSet(),
        )
    }

    @Test
    fun `valueOf round-trip for each variant`() {
        for (type in CommunicationRoundType.entries) {
            assertEquals(type, CommunicationRoundType.valueOf(type.name))
        }
    }

    // ---- AudioCaptureOrigin 不变量 ----

    @Test
    fun `PHONE audio origin is OEM_SYSTEM`() {
        assertEquals(AudioCaptureOrigin.OEM_SYSTEM, CommunicationRoundType.PHONE.audioCaptureOrigin)
    }

    @Test
    fun `ONSITE audio origin is APP_MICROPHONE`() {
        assertEquals(AudioCaptureOrigin.APP_MICROPHONE, CommunicationRoundType.ONSITE.audioCaptureOrigin)
    }

    @Test
    fun `SMS audio origin is NONE`() {
        assertEquals(AudioCaptureOrigin.NONE, CommunicationRoundType.SMS.audioCaptureOrigin)
    }

    @Test
    fun `PHONE has audio but app must not record`() {
        val phone = CommunicationRoundType.PHONE
        assertTrue(phone.hasAudio)
        assertTrue(phone.appMustNotRecord)
        assertFalse(phone.appMustRecord)
    }

    @Test
    fun `ONSITE has audio and app must record`() {
        val onsite = CommunicationRoundType.ONSITE
        assertTrue(onsite.hasAudio)
        assertTrue(onsite.appMustRecord)
        assertFalse(onsite.appMustNotRecord)
    }

    @Test
    fun `SMS has no audio`() {
        val sms = CommunicationRoundType.SMS
        assertFalse(sms.hasAudio)
        assertFalse(sms.appMustRecord)
        assertFalse(sms.appMustNotRecord)
    }

    // ---- ONSITE 上下文不变量 ----

    @Test
    fun `PHONE cannot mutate onsite context`() {
        assertFalse(CommunicationRoundType.PHONE.canMutateOnsiteContext)
    }

    @Test
    fun `SMS cannot mutate onsite context`() {
        assertFalse(CommunicationRoundType.SMS.canMutateOnsiteContext)
    }

    @Test
    fun `only ONSITE can mutate onsite context`() {
        assertTrue(CommunicationRoundType.ONSITE.canMutateOnsiteContext)
        val mutators = CommunicationRoundType.entries.filter { it.canMutateOnsiteContext }
        assertEquals(listOf(CommunicationRoundType.ONSITE), mutators)
    }

    // ---- AudioCaptureOrigin 枚举 ----

    @Test
    fun `AudioCaptureOrigin has exactly three values`() {
        assertEquals(3, AudioCaptureOrigin.entries.size)
    }
}
