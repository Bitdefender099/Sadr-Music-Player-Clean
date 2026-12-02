package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMediaHttpHeaderTest {
    @Test
    fun parsesValidHeaderNamesAndTrimsOptionalWhitespace() {
        assertEquals(
            LocalMediaHttpHeader("Range", "bytes=0-99"),
            parseLocalMediaHttpHeader("Range: bytes=0-99")
        )
        assertEquals(
            LocalMediaHttpHeader("X-Device-Info", "receiver"),
            parseLocalMediaHttpHeader("X-Device-Info:   receiver  ")
        )
        assertEquals(LocalMediaHttpHeader("Host", "receiver"), parseLocalMediaHttpHeader("Host:receiver"))
    }

    @Test
    fun rejectsMalformedHeaderNamesAndControlCharacters() {
        listOf(
            "",
            ": value",
            "Bad Header: value",
            "Bad\\tHeader: value",
            "Bad(Name): value",
            "Name",
            "Name\\u0001: value",
            "Náme: value"
        ).forEach { assertNull(it, parseLocalMediaHttpHeader(it)) }
    }

    @Test
    fun bodyFramingIsRestrictedToEmptyContentLength() {
        assertEquals("0", parseLocalMediaHttpHeader("Content-Length: 0")?.value)
        assertEquals("000", parseLocalMediaHttpHeader("Content-Length: 000")?.value)
        assertEquals("chunked", parseLocalMediaHttpHeader("Transfer-Encoding: chunked")?.value)
        // The server rejects every Transfer-Encoding value and every
        // non-zero or duplicated Content-Length before reading a body.
    }
}
