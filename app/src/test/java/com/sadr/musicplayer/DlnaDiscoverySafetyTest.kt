package com.sadr.musicplayer

import java.io.ByteArrayInputStream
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

    @Test
    fun resolvesRelativeAndAbsoluteHttpControlEndpoints() {
        assertEquals(
            "http://192.168.1.20:1400/ctl/AVTransport",
            resolveRendererEndpoint("http://192.168.1.20:1400/device.xml", "/ctl/AVTransport")
        )
        assertEquals(
            "http://192.168.1.20:1400/upnp/control",
            resolveRendererEndpoint("http://192.168.1.20:1400/description/device.xml", "../upnp/control")
        )
    }

    @Test
    fun rejectsUnsafeResolvedControlEndpoints() {
        assertTrue(runCatching {
            resolveRendererEndpoint("http://192.168.1.20/device.xml", "file:///etc/passwd")
        }.isFailure)
        assertTrue(runCatching {
            resolveRendererEndpoint("http://192.168.1.20/device.xml", "http://user:pass@192.168.1.20/control")
        }.isFailure)
    }

    @Test
    fun extractsUpnpSoapFaultDetails() {
        val xml = """<?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body><s:Fault>
                <faultcode>s:Client</faultcode>
                <faultstring>Invalid Action</faultstring>
                <detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
                  <errorCode>401</errorCode><errorDescription>Invalid Action</errorDescription>
                </UPnPError></detail>
              </s:Fault></s:Body>
            </s:Envelope>"""
        val detail = describeSoapFault(xml)
        assertTrue(detail.orEmpty().contains("Invalid Action"))
        assertTrue(detail.orEmpty().contains("401"))
        assertTrue(detail.orEmpty().contains("s:Client"))
    }

    @Test
    fun successfulSoapResponseHasNoFault() {
        val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
            <s:Body><u:PlayResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1"/></s:Body>
            </s:Envelope>"""
        assertEquals(null, describeSoapFault(xml))
    }

    @Test
    fun malformedSoapXmlDoesNotProduceFaultDetails() {
        assertEquals(null, describeSoapFault("<s:Envelope><s:Body><s:Fault>"))
    }

    @Test
    fun rejectsSoapXmlWithDoctypeDeclaration() {
        val xml = """<!DOCTYPE s:Envelope [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body><s:Fault><faultstring>&xxe;</faultstring></s:Fault></s:Body>
            </s:Envelope>"""
        assertEquals(null, describeSoapFault(xml))
    }

}
