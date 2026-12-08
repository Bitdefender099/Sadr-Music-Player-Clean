package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Renderer-mock tests for the protocolInfo negotiation that UPnP error 714 (Illegal MIME-type) depends on. */
class DlnaSonyCompatibilityTest {
    private val sonyLikeSink = listOf(
        DlnaProtocolInfo("http-get", "*", "audio/mpeg", "DLNA.ORG_PN=MP3"),
        DlnaProtocolInfo("http-get", "*", "audio/wav", "*"),
        DlnaProtocolInfo("http-get", "*", "audio/L16;rate=44100;channels=2", "DLNA.ORG_PN=LPCM"),
        DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000;channels=2", "DLNA.ORG_PN=LPCM")
    )

    @Test
    fun carriesRendererAdvertisedAdditionalInfoIntoSelection() {
        val selected = selectDlnaStreamFormat(sonyLikeSink)
        assertEquals("audio/L16;rate=48000;channels=2", selected!!.mimeType)
        assertEquals("DLNA.ORG_PN=LPCM", selected.additionalInfo)
    }

    @Test
    fun didlProtocolInfoMatchesSinkEntryExactly() {
        val format = selectDlnaStreamFormat(sonyLikeSink)!!
        val didl = buildDlnaDidlMetadata(
            mediaUrl = "http://192.168.1.20:8080/t",
            mimeType = format.mimeType,
            title = "Song",
            additionalInfo = format.additionalInfo
        )
        assertTrue(didl.contains("protocolInfo=\"http-get:*:audio/L16;rate=48000;channels=2:DLNA.ORG_PN=LPCM\""))
    }

    @Test
    fun blankAdditionalInfoFallsBackToWildcard() {
        val didl = buildDlnaDidlMetadata("http://h/a", "audio/wav", "S", additionalInfo = " ")
        assertTrue(didl.contains("http-get:*:audio/wav:*\""))
    }

    @Test
    fun additionalInfoIsEscapedInsideAttribute() {
        val didl = buildDlnaDidlMetadata("http://h/a", "audio/wav", "S", additionalInfo = "A\"B&C")
        assertTrue(didl.contains("A&quot;B&amp;C"))
    }

    @Test
    fun explicitFormatsOutrankWildcardSink() {
        val selected = selectDlnaStreamFormat(
            listOf(
                DlnaProtocolInfo("http-get", "*", "*", "*"),
                DlnaProtocolInfo("http-get", "*", "audio/L16;rate=48000;channels=2", "DLNA.ORG_PN=LPCM")
            )
        )
        assertTrue(selected!!.rawLpcm)
        assertEquals("DLNA.ORG_PN=LPCM", selected.additionalInfo)
    }

    @Test
    fun wildcardSinkStillAllowsWavAsLastResort() {
        val selected = selectDlnaStreamFormat(listOf(DlnaProtocolInfo("http-get", "*", "*", "*")))
        assertEquals(DlnaStreamFormat("audio/wav", rawLpcm = false), selected)
    }

    @Test
    fun noCommonFormatYieldsNull() {
        assertNull(selectDlnaStreamFormat(sonyLikeSink.filterNot { it.contentFormat == "audio/wav" }.take(2)))
    }

    @Test
    fun additionalInfoLookupOnlyAppliesToTheSelectedMime() {
        assertEquals("DLNA.ORG_PN=LPCM", dlnaAdditionalInfoFor(sonyLikeSink, "audio/L16;rate=48000;channels=2"))
        assertEquals("*", dlnaAdditionalInfoFor(sonyLikeSink, "audio/wav"))
    }

    @Test
    fun explainsError714AsIllegalMimeType() {
        val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault>
            <faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring>
            <detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>714</errorCode>
            <errorDescription>No such object</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
        assertEquals(714, upnpErrorCodeOf(xml))
        assertTrue(describeUpnpErrorCode(714)!!.contains("Illegal MIME-type"))
        assertNull(upnpErrorCodeOf("<x/>"))
        assertNull(describeUpnpErrorCode(999))
    }

    @Test
    fun soapArgumentsEscapeUrlAndMetadata() {
        val args = buildAvTransportUriArguments("http://h/a?x=1&y=2", "<DIDL-Lite a=\"b\"/>", next = false)
        assertEquals(
            "<InstanceID>0</InstanceID><CurrentURI>http://h/a?x=1&amp;y=2</CurrentURI>" +
                "<CurrentURIMetaData>&lt;DIDL-Lite a=&quot;b&quot;/&gt;</CurrentURIMetaData>",
            args
        )
    }

    @Test
    fun resolvesRelativeControlUrlAgainstUrlBase() {
        assertEquals(
            "http://192.168.1.50:52323/upnp/control/AVTransport",
            resolveRendererEndpoint("http://192.168.1.50:52323/dmr.xml", "/upnp/control/AVTransport")
        )
        assertEquals(
            "http://192.168.1.50:52323/upnp/control/AVTransport",
            resolveRendererEndpoint("http://192.168.1.50:52323/", "upnp/control/AVTransport")
        )
    }
}
