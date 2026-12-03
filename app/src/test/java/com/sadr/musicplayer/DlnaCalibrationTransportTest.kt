package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaCalibrationTransportTest {
    @Test
    fun acceptsAdvertisedWavAndWildcardHttpGet() {
        val wav = renderer(
            DlnaProtocolInfo("http-get", "*", "audio/wav", "*")
        )
        val wildcard = renderer(
            DlnaProtocolInfo("http-get", "*", "*", "*")
        )
        assertTrue(DlnaCalibrationTransport.supportsPcmWav(wav))
        assertTrue(DlnaCalibrationTransport.supportsPcmWav(wildcard))
    }

    @Test
    fun rejectsUnsupportedProtocolAndUnrelatedAudioFormat() {
        val wrongProtocol = renderer(
            DlnaProtocolInfo("rtsp-rtp-udp", "*", "audio/wav", "*")
        )
        val wrongFormat = renderer(
            DlnaProtocolInfo("http-get", "*", "audio/mpeg", "*")
        )
        assertFalse(DlnaCalibrationTransport.supportsPcmWav(wrongProtocol))
        assertFalse(DlnaCalibrationTransport.supportsPcmWav(wrongFormat))
    }

    @Test
    fun metadataEscapesUrlAndIdentifiesCalibrationTrack() {
        val metadata = DlnaCalibrationTransport.calibrationMetadata(
            "http://192.168.1.2:8080/noise?a=1&b=<x>"
        )
        assertTrue(metadata.contains("Nova AI Room Calibration"))
        assertTrue(metadata.contains("a=1&amp;b=&lt;x&gt;"))
        assertTrue(metadata.contains("http-get:*:audio/wav:*"))
    }

    private fun renderer(vararg protocols: DlnaProtocolInfo) = DlnaRenderer(
        friendlyName = "Test renderer",
        location = "http://192.168.1.10/device.xml",
        controlUrl = null,
        sinkProtocols = protocols.toList(),
        avTransportType = "urn:schemas-upnp-org:service:AVTransport:1",
        avTransportControlUrl = "http://192.168.1.10/AVTransport/control"
    )
}
