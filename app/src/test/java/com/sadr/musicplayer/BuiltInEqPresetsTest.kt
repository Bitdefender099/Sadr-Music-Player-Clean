package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInEqPresetsTest {
    @Test
    fun builtInPresetIdsAreUniqueAndEveryCurveIsOrdered() {
        val presets = BuiltInEqPresets.all
        assertEquals(presets.size, presets.map { it.id }.toSet().size)
        assertTrue(presets.isNotEmpty())
        presets.forEach { preset ->
            assertTrue(preset.anchorsDb.size >= 2)
            assertTrue(preset.anchorsDb.all { it.first.isFinite() && it.first > 0f && it.second.isFinite() })
            assertTrue(preset.anchorsDb.zipWithNext().all { (a, b) -> a.first < b.first })
        }
    }

    @Test
    fun everyBuiltInCurveReturnsFiniteBoundedGainsAcrossAudioRange() {
        BuiltInEqPresets.all.forEach { preset ->
            for (step in 0..400) {
                val frequency = 20f * kotlin.math.exp(kotlin.math.ln(1000f) * step / 400f)
                val gain = preset.gainAt(frequency)
                assertTrue("${preset.id} at ${frequency}Hz", gain.isFinite() && gain in -6f..6f)
            }
        }
    }

    @Test
    fun invalidLookupFrequencyReturnsNeutralGain() {
        val preset = BuiltInEqPresets.find("rock")!!
        assertEquals(0f, preset.gainAt(Float.NaN), 0f)
        assertEquals(0f, preset.gainAt(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, preset.gainAt(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test
    fun invalidPresetCurvesAreRejectedAtConstruction() {
        val duplicateAnchors = runCatching {
            EqPreset("bad", "Bad", "Invalid", listOf(20f to 0f, 20f to 1f))
        }
        val nonFiniteGain = runCatching {
            EqPreset("bad", "Bad", "Invalid", listOf(20f to 0f, 200f to Float.NaN))
        }
        val nonPositiveFrequency = runCatching {
            EqPreset("bad", "Bad", "Invalid", listOf(0f to 0f, 200f to 1f))
        }
        assertTrue(duplicateAnchors.isFailure)
        assertTrue(nonFiniteGain.isFailure)
        assertTrue(nonPositiveFrequency.isFailure)
    }
}
