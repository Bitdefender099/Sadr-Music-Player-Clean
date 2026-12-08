package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DlnaPcmHttpFormatTest {
    @Test
    fun l16ContentTypeMatchesTheActual48KhzStereoPcmStream() {
        assertEquals(
            "audio/L16;rate=48000;channels=2",
            dlnaPcmContentType(DlnaPcmHttpFormat.L16)
        )
    }

    @Test
    fun wavContentTypeRemainsStandard() {
        assertEquals("audio/wav", dlnaPcmContentType(DlnaPcmHttpFormat.WAV))
    }

    @Test
    fun l16PayloadUsesNetworkByteOrderForEveryPcm16Sample() {
        val littleEndian = byteArrayOf(0x34, 0x12, 0x78, 0x56, 0x00, 0x80.toByte(), 0xff.toByte(), 0x7f)
        val expectedBigEndian = byteArrayOf(0x12, 0x34, 0x56, 0x78, 0x80.toByte(), 0x00, 0x7f, 0xff.toByte())
        assertArrayEquals(expectedBigEndian, pcm16LittleEndianToBigEndian(littleEndian))
    }

    @Test
    fun l16ConversionRejectsIncompletePcm16Sample() {
        assertThrows(IllegalArgumentException::class.java) {
            pcm16LittleEndianToBigEndian(byteArrayOf(0x01))
        }
    }
}
