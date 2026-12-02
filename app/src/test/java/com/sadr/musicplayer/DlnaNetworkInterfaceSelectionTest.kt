package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayInputStream

class DlnaNetworkInterfaceSelectionTest {
    @Test
    fun prefersWifiThenEthernetThenOtherLanInterfaces() {
        assertEquals(0, networkInterfacePriority("wlan0"))
        assertEquals(0, networkInterfacePriority("WiFi0"))
        assertEquals(1, networkInterfacePriority("eth0"))
        assertEquals(1, networkInterfacePriority("enp3s0"))
        assertEquals(2, networkInterfacePriority("ap0"))
        assertEquals(2, networkInterfacePriority("swlan0"))
        assertEquals(3, networkInterfacePriority("br0"))
    }

    @Test
    fun rejectsVpnAndCellularTunnelInterfaces() {
        listOf(
            "tun0", "tap0", "ppp0", "wg0", "wireguard0", "utun3",
            "vpn0", "tailscale0", "zt0", "ipsec0", "rmnet_data0",
            "ccmni0", "clat4", "dummy0"
        ).forEach { name ->
            assertNull("Expected $name to be excluded", networkInterfacePriority(name))
        }
    }
    @Test
    fun acceptsOnlyHttpRendererLocationsWithoutCredentials() {
        assertTrue(isValidRendererLocation("http://192.168.1.20:1400/device.xml"))
        assertTrue(isValidRendererLocation("https://speaker.local/description.xml"))
        listOf(
            "ftp://192.168.1.20/device.xml",
            "file:///etc/passwd",
            "http:///missing-host",
            "http://user:password@192.168.1.20/device.xml",
            "not a url"
        ).forEach { location ->
            assertFalse(location, isValidRendererLocation(location))
        }
    }

    @Test
    fun boundedXmlReaderAcceptsResponsesWithinLimit() {
        val xml = "<root>speaker</root>"
        assertEquals(
            xml,
            readBoundedUtf8(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), 128)
        )
    }

    @Test
    fun boundedXmlReaderRejectsOversizedResponses() {
        val payload = ByteArray(129) { 'x'.code.toByte() }
        val result = runCatching {
            readBoundedUtf8(ByteArrayInputStream(payload), 128)
        }
        assertTrue(result.isFailure)
    }

}
