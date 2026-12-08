package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaStreamFormatTest {
    @Test
    fun prefersExplicit48KhzStereoLpcmOverWavWhenBothAreAdvertised() {
        val selected = selectDlnaStreamFormat(
            listOf(
                DlnaProtocolInfo("http-get", "*", "audio/wav", "*"),
                DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000;channels=2", "DLNA.ORG_PN=LPCM")
            )
        )
        assertEquals(
            DlnaStreamFormat("audio/L16;rate=48000;channels=2", rawLpcm = true, additionalInfo = "DLNA.ORG_PN=LPCM"),
            selected
        )
    }

    @Test
    fun preservesAdvertisedXWavMimeInsteadOfSubstitutingWav() {
        val selected = selectDlnaStreamFormat(
            listOf(DlnaProtocolInfo("http-get", "*", "audio/x-wav", "DLNA.ORG_PN=WAV"))
        )
        assertEquals("audio/x-wav", selected!!.mimeType)
        assertFalse(selected.rawLpcm)
        assertEquals("DLNA.ORG_PN=WAV", selected.additionalInfo)
        assertTrue(isSupportedDlnaStreamMimeType(selected.mimeType))
    }

    @Test
    fun preservesLpcmParameterOrderAndCaseFromRenderer() {
        val advertised = "audio/L16;channels=2;rate=48000"
        val selected = selectDlnaStreamFormat(
            listOf(DlnaProtocolInfo("http-get", "*", advertised, "DLNA.ORG_PN=LPCM"))
        )
        assertEquals(advertised, selected!!.mimeType)
        assertTrue(selected.rawLpcm)
        assertTrue(isSupportedDlnaStreamMimeType(advertised))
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
        assertFalse(isSupportedDlnaStreamMimeType("audio/L16;rate=44100;channels=2"))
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
    fun wildcardSinkStillAllowsWavAsLastResort() {
        assertEquals(
            DlnaStreamFormat("audio/wav", rawLpcm = false),
            selectDlnaStreamFormat(listOf(DlnaProtocolInfo("http-get", "*", "*", "*")))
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
