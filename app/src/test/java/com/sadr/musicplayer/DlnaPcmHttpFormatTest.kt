package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
    fun selectsL16OnlyWhenAdvertisedRateAndChannelsMatch() {
        val supported = listOf(DlnaProtocolInfo(
            "http-get", "*", "audio/L16;rate=48000;channels=2", "*"
        ))
        assertEquals(DlnaPcmHttpFormat.L16, selectDlnaPcmHttpFormat(supported))
    }

    @Test
    fun rejectsL16WhenRateOrChannelsDoNotMatch() {
        val wrongRate = listOf(DlnaProtocolInfo(
            "http-get", "*", "audio/L16;rate=44100;channels=2", "*"
        ))
        val wrongChannels = listOf(DlnaProtocolInfo(
            "http-get", "*", "audio/L16;rate=48000;channels=1", "*"
        ))
        assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(wrongRate)
        }
        assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(wrongChannels)
        }
    }

    @Test
    fun rejectsBareLpcmProfileAndExplainsMissingRateAndDefaultMonoChannels() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(listOf(
                DlnaProtocolInfo("http-get", "*", "audio/L16", "DLNA.ORG_PN=LPCM")
            ))
        }
        assertTrue(failure.message.orEmpty().contains("sample rate is not advertised"))
        assertTrue(failure.message.orEmpty().contains("default is mono/1"))
        assertTrue(failure.message.orEmpty().contains("DLNA.ORG_PN=LPCM"))
    }

    @Test
    fun selectsL16WhenParametersAreExplicitEvenIfTheirOrderDiffers() {
        val supported = listOf(DlnaProtocolInfo(
            "http-get", "*", "audio/L16;channels=2;rate=48000", "DLNA.ORG_PN=LPCM"
        ))
        assertEquals(DlnaPcmHttpFormat.L16, selectDlnaPcmHttpFormat(supported))
    }

    @Test
    fun selectsWavOnlyWhenRendererExplicitlyAdvertisesIt() {
        val supported = listOf(DlnaProtocolInfo("http-get", "*", "audio/wav", "*"))
        assertEquals(DlnaPcmHttpFormat.WAV, selectDlnaPcmHttpFormat(supported))
    }

    @Test
    fun unsupportedFormatErrorIncludesParsedSinkCapabilities() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(listOf(
                DlnaProtocolInfo("http-get", "*", "audio/mpeg", "*")
            ))
        }
        assertTrue(failure.message.orEmpty().contains("audio/mpeg"))
    }

    @Test
    fun refusesUnknownOrEmptyRendererCapabilitiesInsteadOfGuessing() {
        assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(listOf(DlnaProtocolInfo("http-get", "*", "audio/mpeg", "*")))
        }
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
