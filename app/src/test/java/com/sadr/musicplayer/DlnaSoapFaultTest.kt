package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaSoapFaultTest {
    @Test
    fun extractsNamespacedUpnpSoapFaultDetails() {
        val xml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body><s:Fault>
                <faultcode>s:Client</faultcode>
                <faultstring>Invalid Action</faultstring>
                <detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
                  <errorCode>401</errorCode><errorDescription>Invalid Action</errorDescription>
                </UPnPError></detail>
              </s:Fault></s:Body>
            </s:Envelope>
        """.trimIndent()
        assertEquals("Invalid Action | s:Client | 401", describeSoapFault(xml))
    }

    @Test
    fun ignoresFaultLikeFieldsOutsideFaultElement() {
        val xml = """<Envelope><faultstring>Unrelated text</faultstring><Body><Fault><faultcode>Client</faultcode><faultstring>Real fault</faultstring></Fault></Body></Envelope>"""
        assertEquals("Real fault | Client", describeSoapFault(xml))
    }

    @Test
    fun returnsNullForSuccessfulSoapResponse() {
        val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:PlayResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1"/></s:Body></s:Envelope>"""
        assertNull(describeSoapFault(xml))
    }

    @Test
    fun parsesCurrentTransportStateFromGetTransportInfo() {
        val xml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body><u:GetTransportInfoResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                <CurrentTransportState>TRANSITIONING</CurrentTransportState>
                <CurrentTransportStatus>OK</CurrentTransportStatus>
                <CurrentSpeed>1</CurrentSpeed>
              </u:GetTransportInfoResponse></s:Body>
            </s:Envelope>
        """.trimIndent()
        assertEquals("TRANSITIONING", parseCurrentTransportState(xml))
    }

    @Test
    fun rejectsDoctypeInTransportStateResponse() {
        val xml = """<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><Envelope><CurrentTransportState>&e;</CurrentTransportState></Envelope>"""
        assertNull(parseCurrentTransportState(xml))
    }

    @Test
    fun rejectsMalformedXmlAndDoctypeDeclarations() {
        assertNull(describeSoapFault("<Envelope><Fault>"))
        val withDoctype = """<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><Envelope><Fault><faultstring>&e;</faultstring></Fault></Envelope>"""
        assertNull(describeSoapFault(withDoctype))
    }

    @Test
    fun boundsFaultText() {
        val xml = "<Envelope><Fault><faultstring>${"x".repeat(2000)}</faultstring></Fault></Envelope>"
        val detail = describeSoapFault(xml)
        assertTrue(detail != null && detail.length <= 512)
    }
}
