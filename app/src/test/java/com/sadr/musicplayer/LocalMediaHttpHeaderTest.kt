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
        val zeroLength = parseLocalMediaHttpHeader("Content-Length: 0")!!
        val paddedZeroLength = parseLocalMediaHttpHeader("Content-Length: 000")!!
        val nonZeroLength = parseLocalMediaHttpHeader("Content-Length: 12")!!
        val transferEncoding = parseLocalMediaHttpHeader("Transfer-Encoding: chunked")!!

        assertEquals("0", zeroLength.value)
        assertEquals("000", paddedZeroLength.value)
        assertEquals("chunked", transferEncoding.value)
        assertEquals(true, isSupportedLocalMediaRequestHeader(zeroLength))
        assertEquals(true, isSupportedLocalMediaRequestHeader(paddedZeroLength))
        assertEquals(false, isSupportedLocalMediaRequestHeader(nonZeroLength))
        assertEquals(false, isSupportedLocalMediaRequestHeader(transferEncoding))
    }
}
