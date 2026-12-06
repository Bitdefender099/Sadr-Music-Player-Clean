package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayGainMetadataTest {
    @Test
    fun parsesStandardCommentsCaseInsensitively() {
        val result = ReplayGainMetadata.fromComments(
            listOf(
                "replaygain_track_gain" to "-7.25 dB",
                "REPLAYGAIN_TRACK_PEAK" to "0.987",
                "ReplayGain_Album_Gain" to "+1.50 dB",
                "REPLAYGAIN_ALBUM_PEAK" to "1.02"
            )
        )
        assertEquals(-7.25f, result.trackGainDb!!)
        assertEquals(0.987f, result.trackPeak!!)
        assertEquals(1.5f, result.albumGainDb!!)
        assertEquals(1.02f, result.albumPeak!!)
    }

    @Test
    fun fallsBackToAlbumValuesWhenTrackValuesAreMissing() {
        val result = ReplayGainMetadata.fromComments(
            listOf("REPLAYGAIN_ALBUM_GAIN" to "-4.0 dB")
        )
        assertEquals(-4f, result.gainDb()!!)
        assertEquals(-4f, result.gainDb(useAlbumGain = true)!!)
    }

    @Test
    fun missingOrMalformedTagsLeaveAudioAtUnityGain() {
        val result = ReplayGainMetadata.fromComments(
            listOf(
                "REPLAYGAIN_TRACK_GAIN" to "loud",
                "REPLAYGAIN_TRACK_PEAK" to "0"
            )
        )
        assertNull(result.trackGainDb)
        assertNull(result.trackPeak)
        assertEquals(1f, result.linearGain())
    }

    @Test
    fun selectsTrackOrAlbumGainAndFallsBackWhenSelectedTagIsMissing() {
        val metadata = ReplayGainMetadata(
            trackGainDb = -3f,
            trackPeak = 0.9f,
            albumGainDb = -8f,
            albumPeak = 0.8f
        )
        assertEquals(-3f, metadata.gainDb(useAlbumGain = false)!!)
        assertEquals(-8f, metadata.gainDb(useAlbumGain = true)!!)
        val trackOnly = ReplayGainMetadata(trackGainDb = -3f)
        assertEquals(-3f, trackOnly.gainDb(useAlbumGain = true)!!)
    }

    @Test
    fun peakPreventionLimitsPositiveGain() {
        val result = ReplayGainMetadata.fromComments(
            listOf(
                "REPLAYGAIN_TRACK_GAIN" to "+6.0 dB",
                "REPLAYGAIN_TRACK_PEAK" to "0.8"
            )
        )
        assertEquals(1.25f, result.linearGain(), 0.0001f)
        assertEquals(1.9952623f, result.linearGain(preventClipping = false), 0.0001f)
    }

    @Test
    fun rejectsNonFiniteAndImplausibleValues() {
        val result = ReplayGainMetadata.fromComments(
            listOf(
                "REPLAYGAIN_TRACK_GAIN" to "NaN",
                "REPLAYGAIN_ALBUM_GAIN" to "100 dB",
                "REPLAYGAIN_TRACK_PEAK" to "Infinity",
                "REPLAYGAIN_ALBUM_PEAK" to "-1"
            )
        )
        assertNull(result.trackGainDb)
        assertNull(result.albumGainDb)
        assertNull(result.trackPeak)
        assertNull(result.albumPeak)
    }
    @Test
    fun mediaIdRoundTripPreservesReplayGainTags() {
        val original = ReplayGainMetadata(-7.25f, 0.987f, 1.5f, 1.02f)
        assertEquals(original, ReplayGainMetadata.fromMediaId(original.toMediaId()))
    }

    @Test
    fun invalidMediaIdFallsBackToUnityGain() {
        assertEquals(1f, ReplayGainMetadata.fromMediaId("not-replaygain").linearGain())
        assertEquals(1f, ReplayGainMetadata.fromMediaId("sadr-replaygain:NaN,0,100,Infinity").linearGain())
    }

}
