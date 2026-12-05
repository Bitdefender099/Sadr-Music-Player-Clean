package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistEqPresetsTest {
    @Test
    fun generalReleaseDoesNotShipPersonalArtistPresetsAsUniversalDefaults() {
        assertFalse(BuiltInEqPresets.all.any { it.id.startsWith("artist_") })
        assertTrue(BuiltInEqPresets.find("flat") != null)
    }

    @Test
    fun userCanCreateSeparateArtistProfilesFromTheirOwnTaste() {
        val frequencies = (0 until 64).map { index ->
            20f * kotlin.math.exp(kotlin.math.ln(1000.0) * index / 63.0).toFloat()
        }
        val taste = ToneTaste(bass = 1.5f, warmth = 0.5f, vocalPresence = 1f, treble = 0.25f)
        val ebi = PersonalArtistEqGenerator.generate("Ebi", frequencies, taste)
        val moein = PersonalArtistEqGenerator.generate("Moein", frequencies, taste)

        assertTrue(ebi.name != moein.name)
        assertTrue(ebi.bands == moein.bands)
        assertTrue(ebi.bands.size == 64)
        assertTrue(ebi.bands.all { it.gainDb.isFinite() && it.gainDb in -3f..3f })
    }
}
