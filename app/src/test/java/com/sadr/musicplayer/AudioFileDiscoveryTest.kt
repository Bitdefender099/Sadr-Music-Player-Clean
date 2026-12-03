package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFileDiscoveryTest {
    @Test
    fun recognizesCommonAndLessCommonAudioExtensionsCaseInsensitively() {
        listOf(
            "song.MP3", "album.FLAC", "track.m4a", "disc.DSF",
            "concert.DFF", "archive.WV", "voice.OPUS", "track.DTS"
        ).forEach { name ->
            assertTrue("$name should be discoverable", AudioFileDiscovery.isAudioCandidate(name, ""))
        }
    }

    @Test
    fun recognizesAudioMimeTypesEvenWithoutKnownExtension() {
        assertTrue(AudioFileDiscovery.isAudioCandidate("recording.unknown", "audio/x-custom"))
        assertTrue(AudioFileDiscovery.isAudioCandidate("recording.bin", " AUDIO/FLAC ; charset=binary "))
    }

    @Test
    fun doesNotTreatVideoOrArbitraryDocumentsAsAudioByExtensionAlone() {
        assertFalse(AudioFileDiscovery.isAudioCandidate("movie.mp4", "video/mp4"))
        assertFalse(AudioFileDiscovery.isAudioCandidate("cover.jpg", "image/jpeg"))
        assertFalse(AudioFileDiscovery.isAudioCandidate("notes.txt", "text/plain"))
        assertFalse(AudioFileDiscovery.isAudioCandidate("unknown", "application/octet-stream"))
    }

    @Test
    fun handlesMissingAndTrailingExtensionsSafely() {
        assertFalse(AudioFileDiscovery.isAudioCandidate("README", ""))
        assertFalse(AudioFileDiscovery.isAudioCandidate("track.", ""))
        assertTrue(AudioFileDiscovery.isAudioCandidate(".hidden.flac", ""))
    }
}
