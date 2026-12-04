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

    @Test
    fun applyingPresetChangesOnlyEqBandGainsAndPreservesOtherDspSettings() {
        val processor = ParametricEqAudioProcessor()
        processor.enabled = false
        processor.preampDb = 2.5f
        processor.compressorEnabled = true
        processor.compressorThresholdDb = -22f
        processor.compressorRatio = 3.5f
        processor.limiterEnabled = false
        processor.limiterCeilingDb = -2.5f

        val frequenciesBefore = (0 until processor.bandCount)
            .map { processor.bandSettings(it).frequencyHz }

        BuiltInEqPresets.apply(BuiltInEqPresets.find("rock")!!, processor)

        assertEquals(false, processor.enabled)
        assertEquals(2.5f, processor.preampDb, 0f)
        assertEquals(true, processor.compressorEnabled)
        assertEquals(-22f, processor.compressorThresholdDb, 0f)
        assertEquals(3.5f, processor.compressorRatio, 0f)
        assertEquals(false, processor.limiterEnabled)
        assertEquals(-2.5f, processor.limiterCeilingDb, 0f)
        assertEquals(frequenciesBefore, (0 until processor.bandCount)
            .map { processor.bandSettings(it).frequencyHz })
        assertTrue((0 until processor.bandCount).any {
            processor.bandSettings(it).gainDb != 0f
        })
    }

    @Test
    fun everyBuiltInPresetMapsToAllSixtyFourBandsWithoutInvalidValues() {
        val processor = ParametricEqAudioProcessor()
        assertEquals(64, processor.bandCount)

        BuiltInEqPresets.all.forEach { preset ->
            BuiltInEqPresets.apply(preset, processor)
            for (index in 0 until processor.bandCount) {
                val band = processor.bandSettings(index)
                assertTrue("${preset.id} band $index frequency", band.frequencyHz.isFinite())
                assertTrue("${preset.id} band $index gain", band.gainDb.isFinite() && band.gainDb in -12f..12f)
                assertTrue("${preset.id} band $index Q", band.q.isFinite() && band.q in 0.1f..10f)
            }
        }
    }

    @Test
    fun applyingAnyPresetWithHeadroomKeepsItsLargestPositiveBoostAtOrBelowZeroDb() {
        BuiltInEqPresets.all.forEach { preset ->
            val processor = ParametricEqAudioProcessor()
            processor.preampDb = 3f

            val appliedPreamp = BuiltInEqPresets.applyWithHeadroom(preset, processor)
            val maximumBoost = (0 until processor.bandCount)
                .maxOf { processor.bandSettings(it).gainDb }
                .coerceAtLeast(0f)

            assertEquals("Returned preamp for ${preset.id}", appliedPreamp, processor.preampDb, 0f)
            assertTrue("Headroom for ${preset.id}", appliedPreamp in -18f..0f)
            assertTrue(
                "EQ boost plus automatic headroom for ${preset.id}",
                maximumBoost + appliedPreamp <= 0.0001f
            )
        }
    }

    @Test
    fun flatPresetDoesNotAddUnnecessaryPreampAttenuation() {
        val processor = ParametricEqAudioProcessor()
        val appliedPreamp = BuiltInEqPresets.applyWithHeadroom(
            BuiltInEqPresets.find("flat")!!,
            processor
        )
        assertEquals(0f, appliedPreamp, 0f)
        assertEquals(0f, processor.preampDb, 0f)
    }

}
