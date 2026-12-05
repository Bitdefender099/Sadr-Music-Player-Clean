package com.sadr.musicplayer

import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRouteEvidenceTest {
    @Test
    fun reportedCapabilitiesAreNotPresentedAsNegotiatedOrMeasuredQuality() {
        val note = audioRouteEvidenceNote(hasMetadata = true)
        assertTrue(note.contains("Android-reported capabilities only"))
        assertTrue(note.contains("Active negotiated format"))
        assertTrue(note.contains("measured sound quality"))
    }

    @Test
    fun routeTypesAreLocalizedAndUnknownTypesStayVisible() {
        assertTrue(localizedAudioRouteType("Bluetooth A2DP", "fa").contains("بلوتوث"))
        assertTrue(localizedAudioRouteType("Wired headphones", "ru").contains("наушники"))
        assertTrue(localizedAudioRouteType("HDMI", "ar") == "HDMI")
        assertTrue(localizedAudioRouteType("Future route", "fa") == "Future route")
    }

    @Test
    fun missingCapabilitiesAreExplicitlyUnknown() {
        val note = audioRouteEvidenceNote(hasMetadata = false)
        assertTrue(note.contains("did not expose"))
        assertTrue(note.contains("unknown"))
    }
}
