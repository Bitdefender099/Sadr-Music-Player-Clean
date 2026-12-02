package com.sadr.musicplayer

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalMediaHttpProtocolTest {
    @Test
    fun acceptsOnlyWellFormedOriginFormRequestLines() {
        assertEquals(
            LocalMediaHttpRequestLine("GET", "/token", "HTTP/1.1"),
            parseLocalMediaHttpRequestLine("GET /token HTTP/1.1")
        )
        assertEquals(
            LocalMediaHttpRequestLine("HEAD", "/token", "HTTP/1.0"),
            parseLocalMediaHttpRequestLine("HEAD /token HTTP/1.0")
        )
    }

    @Test
    fun rejectsAmbiguousWhitespaceInvalidMethodsAndTargets() {
        listOf(
            " GET /token HTTP/1.1",
            "GET  /token HTTP/1.1",
            "GET /token  HTTP/1.1",
            "GET\t/token HTTP/1.1",
            "GET /token HTTP/2",
            "GE(T /token HTTP/1.1",
            "GET token HTTP/1.1",
            "GET http://host/token HTTP/1.1",
            "GET /token#fragment HTTP/1.1",
            "GET /to\u0000ken HTTP/1.1"
        ).forEach { assertNull(it, parseLocalMediaHttpRequestLine(it)) }
    }

    @Test
    fun acceptsEmptyLineOnlyWhenTerminatedByCrLf() {
        assertEquals("", readStrictAsciiHttpLine(ByteArrayInputStream(byteArrayOf(13, 10))))
        assertEquals("Host: receiver", readStrictAsciiHttpLine(
            ByteArrayInputStream("Host: receiver\r\n".toByteArray(Charsets.US_ASCII))
        ))
    }

    @Test
    fun rejectsBareLfBareCrAndTruncatedLines() {
        listOf(
            "Host: receiver\n",
            "Host: receiver\rX",
            "Host: receiver"
        ).forEach {
            assertNull(readStrictAsciiHttpLine(ByteArrayInputStream(it.toByteArray(Charsets.US_ASCII))))
        }
    }

    @Test
    fun rejectsControlsNonAsciiAndOversizedLines() {
        assertNull(readStrictAsciiHttpLine(ByteArrayInputStream(byteArrayOf(0x41, 0x01, 13, 10))))
        assertNull(readStrictAsciiHttpLine(ByteArrayInputStream(byteArrayOf(0x41, 0x80.toByte(), 13, 10))))
        assertNull(readStrictAsciiHttpLine(
            ByteArrayInputStream("12345\r\n".toByteArray(Charsets.US_ASCII)),
            maxBytes = 4
        ))
    }
}
