package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMediaHttpRangeTest {
    @Test
    fun parsesClosedOpenEndedAndSuffixRanges() {
        assertEquals(0L..9L, parseSingleByteRange("bytes=0-9", 100L))
        assertEquals(5L..99L, parseSingleByteRange("bytes=5-", 100L))
        assertEquals(90L..99L, parseSingleByteRange("bytes=-10", 100L))
    }

    @Test
    fun clampsRequestedEndToResourceLength() {
        assertEquals(95L..99L, parseSingleByteRange("bytes=95-120", 100L))
        assertEquals(0L..9L, parseSingleByteRange("bytes=-1000", 10L))
    }

    @Test
    fun rejectsMalformedMultipleAndUnsatisfiableRanges() {
        listOf(
            "items=0-1",
            "bytes=abc-def",
            "bytes=+1-2",
            "bytes=1-+2",
            "bytes=-+2",
            "bytes=10-5",
            "bytes=100-",
            "bytes=-0",
            "bytes=0-1,4-5"
        ).forEach { header ->
            assertNull(header, parseSingleByteRange(header, 100L))
        }
        assertNull(parseSingleByteRange("bytes=0-1", 0L))
        assertNull(parseSingleByteRange(null, 100L))
        assertNull(parseSingleByteRange("bytes=9223372036854775808-", 100L))
        assertNull(parseSingleByteRange("bytes=-9223372036854775808", 100L))
        assertNull(parseSingleByteRange("bytes=9223372036854775807-", 100L))
        assertEquals(0L..99L, parseSingleByteRange("bytes=-9223372036854775807", 100L))
    }
    @Test
    fun acceptsValidMimeTypesAndRejectsHeaderInjection() {
        assertEquals("audio/mpeg", sanitizeMediaMimeType("audio/mpeg"))
        assertEquals("audio/flac", sanitizeMediaMimeType(" audio/flac "))
        assertEquals("audio/vnd.wave", sanitizeMediaMimeType("audio/vnd.wave"))
        assertEquals("application/octet-stream", sanitizeMediaMimeType(null))
        assertEquals("application/octet-stream", sanitizeMediaMimeType(""))
        assertEquals("application/octet-stream", sanitizeMediaMimeType("audio/mpeg\r\nX-Evil: yes"))
        assertEquals("application/octet-stream", sanitizeMediaMimeType("audio/mpeg; charset=utf-8"))
        assertEquals("application/octet-stream", sanitizeMediaMimeType("audio/mpeg\r\nContent-Length: 0"))
        assertEquals("application/octet-stream", sanitizeMediaMimeType("audio/\u0000mpeg"))
        assertEquals("application/octet-stream", sanitizeMediaMimeType("a".repeat(128) + "/mpeg"))
    }

}
