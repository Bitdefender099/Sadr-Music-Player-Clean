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
            "GET\t/track HTTP/1.1",
            "GET /track HTTP/1.1 extra",
            "GET /track",
            "GET /track HTTP/2.0",
            "GET track HTTP/1.1",
            "GE(T /track HTTP/1.1",
            "GET /track\rHTTP/1.1"
        ).forEach { line -> assertNull("Expected rejection: $line", parseDlnaHttpRequestLine(line)) }
    }

    @Test
    fun preservesSyntacticallyValidUnsupportedMethodsFor405Handling() {
        assertEquals("POST", parseDlnaHttpRequestLine("POST /track HTTP/1.1")?.method)
    }
}
