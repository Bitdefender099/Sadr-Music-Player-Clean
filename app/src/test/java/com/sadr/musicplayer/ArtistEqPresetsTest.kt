package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistEqPresetsTest {
    @Test
    fun requestedPersianArtistPresetsAreAvailableAndHaveUniqueIds() {
        val expected = setOf(
            "artist_ebi",
            "artist_moein",
            "artist_hayedeh",
            "artist_ghomayshi",
            "artist_shadmehr",
            "artist_yas"
        )
        val presets = BuiltInEqPresets.all
        val artistPresets = presets.filter { it.id.startsWith("artist_") }

        assertEquals(expected, artistPresets.map { it.id }.toSet())
        assertEquals(presets.size, presets.map { it.id }.toSet().size)
    }

    @Test
    fun artistCurvesAreConservativeFiniteAndOrdered() {
        BuiltInEqPresets.all.filter { it.id.startsWith("artist_") }.forEach { preset ->
            assertTrue(preset.anchorsDb.zipWithNext().all { (left, right) ->
                left.first < right.first
            })
            preset.anchorsDb.forEach { (_, gain) ->
                assertTrue(gain.isFinite() && gain in -3f..3f)
            }
            for (step in 0..400) {
                val frequency = 20f * kotlin.math.exp(kotlin.math.ln(1000f) * step / 400f)
                val gain = preset.gainAt(frequency)
                assertTrue("${preset.id} at ${frequency}Hz", gain.isFinite() && gain in -3f..3f)
            }
        }
    }

    @Test
    fun artistPresetsProduceDistinctCurvesAcrossTheSixtyFourBands() {
        val processor = ParametricEqAudioProcessor()
        val signatures = BuiltInEqPresets.all
            .filter { it.id.startsWith("artist_") }
            .map { preset ->
                BuiltInEqPresets.apply(preset, processor)
                (0 until processor.bandCount).map { processor.bandSettings(it).gainDb }
            }

        assertEquals(6, signatures.size)
        for (left in signatures.indices) {
            for (right in left + 1 until signatures.size) {
                assertNotEquals(signatures[left], signatures[right])
            }
        }
        signatures.forEach { curve ->
            assertEquals(64, curve.size)
            assertTrue(curve.all { it.isFinite() && it in -12f..12f })
        }
        assertNotNull(BuiltInEqPresets.find("artist_ebi"))
    }
}
