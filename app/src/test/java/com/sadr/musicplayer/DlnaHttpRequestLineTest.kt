package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DlnaHttpRequestLineTest {
    @Test
    fun acceptsExactGetAndHeadRequestLines() {
        assertEquals(
            DlnaHttpRequestLine("GET", "/0123456789abcdef", "HTTP/1.1"),
            parseDlnaHttpRequestLine("GET /0123456789abcdef HTTP/1.1")
        )
        assertEquals(
            DlnaHttpRequestLine("HEAD", "/probe", "HTTP/1.0"),
            parseDlnaHttpRequestLine("HEAD /probe HTTP/1.0")
        )
    }

    @Test
    fun rejectsWhitespaceAmbiguityAndMalformedRequestLines() {
        listOf(
            " GET /track HTTP/1.1",
            "GET  /track HTTP/1.1",
            "GET /track  HTTP/1.1",
            "GET\\t/track HTTP/1.1",
            "GET /track HTTP/1.1 extra",
            "GET /track",
            "GET /track HTTP/2.0",
            "GET track HTTP/1.1",
            "GE(T /track HTTP/1.1",
            "GET /track\\rHTTP/1.1"
        ).forEach { line -> assertNull("Expected rejection: $line", parseDlnaHttpRequestLine(line)) }
    }

    @Test
    fun preservesSyntacticallyValidUnsupportedMethodsFor405Handling() {
        assertEquals("POST", parseDlnaHttpRequestLine("POST /track HTTP/1.1")?.method)
    }

    @Test
    fun liveWavHeaderUsesPcm16StereoAndUnknownStreamingLength() {
        val header = java.nio.ByteBuffer.wrap(buildDlnaWavHeader(48_000, 2, -1L))
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val ascii = ByteArray(4)
        header.get(ascii)
        assertEquals("RIFF", String(ascii, Charsets.US_ASCII))
        assertEquals(Int.MAX_VALUE, header.int)
        header.position(8)
        header.get(ascii)
        assertEquals("WAVE", String(ascii, Charsets.US_ASCII))
        header.get(ascii)
        assertEquals("fmt ", String(ascii, Charsets.US_ASCII))
        assertEquals(16, header.int)
        assertEquals(1.toShort(), header.short)
        assertEquals(2.toShort(), header.short)
        assertEquals(48_000, header.int)
        assertEquals(192_000, header.int)
        assertEquals(4.toShort(), header.short)
        assertEquals(16.toShort(), header.short)
        header.get(ascii)
        assertEquals("data", String(ascii, Charsets.US_ASCII))
        assertEquals(Int.MAX_VALUE, header.int)
        assertEquals(44, header.position())
    }

    @Test
    fun finiteWavHeaderReportsExactPayloadAndRiffLengths() {
        val header = java.nio.ByteBuffer.wrap(buildDlnaWavHeader(48_000, 2, 4_096L))
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.position(4)
        assertEquals(4_132, header.int)
        header.position(40)
        assertEquals(4_096, header.int)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wavHeaderRejectsNonPositiveSampleRate() {
        buildDlnaWavHeader(0, 2, -1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wavHeaderRejectsUnsupportedChannelCount() {
        buildDlnaWavHeader(48_000, 3, -1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wavHeaderRejectsByteRateOverflow() {
        buildDlnaWavHeader(Int.MAX_VALUE, 2, -1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wavHeaderRejectsPayloadLengthThatOverflowsRiffFields() {
        buildDlnaWavHeader(48_000, 2, Int.MAX_VALUE.toLong())
    }

    @Test(expected = IllegalArgumentException::class)
    fun wavHeaderRejectsNegativeLengthOtherThanStreamingSentinel() {
        buildDlnaWavHeader(48_000, 2, -2L)
    }

}
