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
    fun supportsLegacyLpcmProfileAs48KhzStereoCompatibilityFallback() {
        val advertised = listOf(
            DlnaProtocolInfo("http-get", "*", "audio/L16", "DLNA.ORG_PN=LPCM;DLNA.ORG_FLAGS=9d700000000000000000000000000000"),
            DlnaProtocolInfo("http-get", "*", "audio/wav", "*"),
            DlnaProtocolInfo("http-get", "*", "audio/mpeg", "DLNA.ORG_PN=MP3")
        )
        assertEquals(DlnaPcmHttpFormat.L16, selectDlnaPcmHttpFormat(advertised))
        assertEquals(
            "audio/L16;rate=48000;channels=2",
            dlnaPcmContentType(selectDlnaPcmHttpFormat(advertised))
        )
    }

    @Test
    fun samsungReportedBareLpcmAdvertisementUsesNarrowCompatibilityFallback() {
        // Captured Samsung Sink entry: audio/L16 with DLNA.ORG_PN=LPCM,
        // but without rate/channels. This remains a device-compatibility heuristic.
        val samsungSink = listOf(
            DlnaProtocolInfo("http-get", "*", "audio/L16", "DLNA.ORG_PN=LPCM")
        )
        assertEquals(DlnaPcmHttpFormat.L16, selectDlnaPcmHttpFormat(samsungSink))
        assertEquals("audio/L16;rate=48000;channels=2", dlnaPcmContentType(DlnaPcmHttpFormat.L16))
    }

    @Test
    fun l16WithAdvertisedRateButOmittedChannelsIsNotAssumedStereo() {
        val sink = listOf(
            DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000", "DLNA.ORG_PN=LPCM"),
            DlnaProtocolInfo("http-get", "*", "audio/wav", "*")
        )
        assertEquals(DlnaPcmHttpFormat.WAV, selectDlnaPcmHttpFormat(sink))
    }

    @Test
    fun doesNotApplyLegacyFallbackToBareL16WithoutLpcmProfile() {
        assertThrows(IllegalArgumentException::class.java) {
            selectDlnaPcmHttpFormat(listOf(
                DlnaProtocolInfo("http-get", "*", "audio/L16", "*")
            ))
        }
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
