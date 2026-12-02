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
    fun missingCapabilitiesAreExplicitlyUnknown() {
        val note = audioRouteEvidenceNote(hasMetadata = false)
        assertTrue(note.contains("did not expose"))
        assertTrue(note.contains("unknown"))
    }
}
