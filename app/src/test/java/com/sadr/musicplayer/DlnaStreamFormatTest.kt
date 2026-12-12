package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaStreamFormatTest {
    @Test
    fun prefers48KhzStereoL16OverWavWhenBothAreAdvertised() {
        val selected = selectDlnaStreamFormat(
            listOf(
                DlnaProtocolInfo("http-get", "*", "audio/wav", "*"),
                DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000;channels=2", "*")
            )
        )
        assertEquals(
            DlnaStreamFormat("audio/L16;rate=48000;channels=2", rawLpcm = true),
            selected
        )
    }

    @Test
    fun fallsBackToWavWhenCompatibleL16IsNotAdvertised() {
        val selected = selectDlnaStreamFormat(
            listOf(DlnaProtocolInfo("http-get", "*", "audio/wav", "*"))
        )
        assertEquals(DlnaStreamFormat("audio/wav", rawLpcm = false), selected)
    }

    @Test
    fun selectsOnlyExplicitlySupported48KhzStereoL16() {
        val selected = selectDlnaStreamFormat(
            listOf(DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000;channels=2", "*"))
        )
        assertEquals(
            DlnaStreamFormat("audio/L16;rate=48000;channels=2", rawLpcm = true),
            selected
        )
        assertTrue(selected!!.rawLpcm)
    }

    @Test
    fun rejectsL16WithUnmatchedRateOrChannelCount() {
        assertNull(
            selectDlnaStreamFormat(
                listOf(DlnaProtocolInfo("http-get", "*", "audio/L16;rate=44100;channels=2", "*"))
            )
        )
        assertNull(
            selectDlnaStreamFormat(
                listOf(DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000;channels=1", "*"))
            )
        )
    }

    @Test
    fun rejectsFormatsNotAdvertisedForHttpGet() {
        assertNull(
            selectDlnaStreamFormat(
                listOf(DlnaProtocolInfo("rtsp-rtp-udp", "*", "audio/L16;rate=48000;channels=2", "*"))
            )
        )
    }

    @Test
    fun convertsPcmSamplesToBigEndianWithoutChangingSampleValues() {
        val littleEndian = byteArrayOf(0x34, 0x12, 0x00, 0x80.toByte())
        assertArrayEquals(
            byteArrayOf(0x12, 0x34, 0x80.toByte(), 0x00),
            pcm16LittleEndianToBigEndian(littleEndian)
        )
    }

    @Test
    fun rejectsIncompletePcm16Samples() {
        assertTrue(runCatching { pcm16LittleEndianToBigEndian(byteArrayOf(1)) }.isFailure)
    }
}
