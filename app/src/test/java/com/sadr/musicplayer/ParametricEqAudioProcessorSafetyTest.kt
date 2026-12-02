package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParametricEqAudioProcessorSafetyTest {
    @Test
    fun nonFiniteDynamicsSettingsFallBackToSafeDefaults() {
        val processor = ParametricEqAudioProcessor()

        processor.updatePreampDb(Float.NaN)
        processor.updateCompressor(Float.POSITIVE_INFINITY, Float.NaN, true)
        processor.updateLimiter(Float.NEGATIVE_INFINITY, true)

        assertEquals(0f, processor.preampDb, 0f)
        assertEquals(-18f, processor.compressorThresholdDb, 0f)
        assertEquals(2f, processor.compressorRatio, 0f)
        assertEquals(-1f, processor.limiterCeilingDb, 0f)
        assertTrue(processor.compressorEnabled)
        assertTrue(processor.limiterEnabled)
    }

    @Test
    fun nonFiniteEqBandValuesDoNotEnterTheCoefficientCurve() {
        val processor = ParametricEqAudioProcessor()
        val original = processor.bandSettings(0)

        processor.setBand(0, Float.NaN, Float.POSITIVE_INFINITY, Float.NaN)

        val updated = processor.bandSettings(0)
        assertEquals(original.frequencyHz, updated.frequencyHz, 0f)
        assertEquals(0f, updated.gainDb, 0f)
        assertEquals(original.q, updated.q, 0f)
        assertTrue(updated.frequencyHz.isFinite())
        assertTrue(updated.gainDb.isFinite())
        assertTrue(updated.q.isFinite())
    }

    @Test
    fun nonFiniteBulkGainValuesAreReplacedWithFlatGain() {
        val processor = ParametricEqAudioProcessor()

        processor.setBandGains(List(64) { if (it == 7) Float.NaN else 3f })

        assertEquals(0f, processor.bandSettings(7).gainDb, 0f)
        assertEquals(3f, processor.bandSettings(6).gainDb, 0f)
    }
}
