package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaServiceActionDiscoveryTest {
    @Test
    fun parsesNamespacedScpdActionNames() {
        val scpd = """
            <?xml version="1.0"?>
            <scpd xmlns="urn:schemas-upnp-org:service-1-0">
              <actionList>
                <action><name>SetAVTransportURI</name></action>
                <action><name>SetNextAVTransportURI</name></action>
                <action><name>Play</name></action>
              </actionList>
            </scpd>
        """.trimIndent()

        assertEquals(
            setOf("SetAVTransportURI", "SetNextAVTransportURI", "Play"),
            parseUpnpActionNames(scpd)
        )
    }

    @Test
    fun ignoresMalformedActionNamesAndActionsWithoutNames() {
        val scpd = """
            <scpd>
              <actionList>
                <action><name>Play</name></action>
                <action><name></name></action>
                <action><name>Bad Action</name></action>
                <action><argumentList><argument><name>InstanceID</name></argument></argumentList></action>
              </actionList>
            </scpd>
        """.trimIndent()

        assertEquals(setOf("Play"), parseUpnpActionNames(scpd))
    }

    @Test
    fun malformedOrUnsafeXmlProducesNoCapabilities() {
        assertTrue(parseUpnpActionNames("<scpd><action>").isEmpty())
        val externalEntity = """
            <!DOCTYPE scpd [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <scpd><actionList><action><name>&xxe;</name></action></actionList></scpd>
        """.trimIndent()
        assertTrue(parseUpnpActionNames(externalEntity).isEmpty())
    }

    @Test
    fun actionSupportCheckIsCaseInsensitive() {
        val renderer = DlnaRenderer(
            friendlyName = "Test renderer",
            location = "http://192.168.1.20/device.xml",
            controlUrl = null,
            sinkProtocols = emptyList(),
            avTransportActions = setOf("SetNextAVTransportURI", "Play")
        )

        assertTrue(renderer.supportsAvTransportAction("setnextavtransporturi"))
        assertTrue(renderer.supportsAvTransportAction("PLAY"))
        assertFalse(renderer.supportsAvTransportAction("Seek"))
    }
}
