package com.sadr.musicplayer

import java.io.ByteArrayInputStream
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaDiscoverySafetyTest {
    @Test
    fun acceptsOnlyHttpOrHttpsRendererDescriptionUrls() {
        assertTrue(isValidRendererLocation("http://192.168.1.20:1400/device.xml"))
        assertTrue(isValidRendererLocation("https://speaker.local/device.xml"))
        assertFalse(isValidRendererLocation("ftp://192.168.1.20/device.xml"))
        assertFalse(isValidRendererLocation("file:///etc/passwd"))
        assertFalse(isValidRendererLocation("http:///device.xml"))
    }

    @Test
    fun rejectsRendererUrlsWithCredentialsOrInvalidPorts() {
        assertFalse(isValidRendererLocation("http://user:pass@192.168.1.20/device.xml"))
        assertFalse(isValidRendererLocation("http://192.168.1.20:70000/device.xml"))
        assertFalse(isValidRendererLocation("http://192.168.1.20:abc/device.xml"))
    }

    @Test
    fun acceptsBoundedUtf8AtExactByteLimit() {
        val content = "سونی"
        val bytes = content.toByteArray(Charsets.UTF_8)
        assertEquals(content, readBoundedUtf8(ByteArrayInputStream(bytes), bytes.size))
    }

    @Test
    fun rejectsUtf8ResponseThatExceedsByteLimit() {
        val bytes = "سونی".toByteArray(Charsets.UTF_8)
        val rejected = runCatching {
            readBoundedUtf8(ByteArrayInputStream(bytes), bytes.size - 1)
        }.isFailure
        assertTrue(rejected)
    }

    @Test
    fun rejectsNonPositiveDescriptionSizeLimit() {
        val rejected = runCatching {
            readBoundedUtf8(ByteArrayInputStream(byteArrayOf(1)), 0)
        }.isFailure
        assertTrue(rejected)
    }
}
