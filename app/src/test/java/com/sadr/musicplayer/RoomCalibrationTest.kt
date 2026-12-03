package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue\nimport org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class RoomCalibrationTest {
    @Test
    fun pinkNoiseIsBoundedAndStereoPcmIsFrameAligned() {
        val generator = PinkNoiseGenerator(seed = 7L)
        repeat(20_000) {
            val sample = generator.nextSample()
            assertTrue(sample.isFinite())
            assertTrue(sample in -1.0..1.0)
        }
        val pcm = generator.nextStereoPcm16(frameCount = 257)
        assertEquals(257 * 4, pcm.size)
    }

    @Test
    fun fftAnalysisFindsEnergyInOneThirdOctaveToneBand() {
        val sampleRate = 48_000
        val toneHz = 1_000.0
        val samples = ShortArray(16_384) { index ->
            (sin(2.0 * PI * toneHz * index / sampleRate) * 12_000.0).toInt().toShort()
        }
        val result = RoomCalibrationAnalyzer.analyze(samples, sampleRate)
        val toneBand = RoomCalibrationAnalyzer.octaveBandCentersHz.indexOfFirst { it == 1000.0 }
        val peak = result.indices.maxBy { result[it] }
        assertEquals(toneBand, peak)
        assertTrue(result[toneBand] > result[toneBand - 1] + 8.0)
    }

    @Test
    fun correctionsAreBoundedSmoothedAndBassIsCutOnly() {
        val measured = DoubleArray(22) { 0.0 }
        measured[0] = 20.0
        measured[1] = 15.0
        measured[10] = -8.0
        val corrections = RoomCalibrationAnalyzer.corrections(measured)
        assertTrue(corrections.all { it in -6.0..3.0 })
        assertTrue(corrections[0] <= 0.0)
        assertTrue(corrections[1] <= 0.0)
        for (i in 1 until corrections.lastIndex) {
            assertTrue(kotlin.math.abs(corrections[i] - corrections[i - 1]) <= 4.0)
        }
    }

    @Test
    fun multiPositionAverageUsesLinearPowerAndEqMappingPreservesOutOfRangeBands() {
        val first = DoubleArray(22) { 0.0 }
        val second = DoubleArray(22) { 0.0 }
        first[6] = 20.0
        second[6] = -20.0
        val averaged = RoomCalibrationAnalyzer.averageMeasurements(listOf(first, second))
        assertTrue(averaged[6] in 16.9..17.1)

        val bands = listOf(
            EqBandSettings(40f, 1f, 1f),
            EqBandSettings(1000f, 0f, 1f),
            EqBandSettings(12_000f, 2f, 1f)
        )
        val corrections = DoubleArray(22) { if (it == 12) -3.0 else 0.0 }
        val result = RoomCalibrationAnalyzer.correctedEqGains(bands, corrections)
        assertEquals(1f, result[0], 0.0001f)
        assertEquals(-3f, result[1], 0.001f)
        assertEquals(2f, result[2], 0.0001f)
    }

    @Test
    fun targetCurvesHaveExpectedShape() {
        assertTrue(RoomCalibrationAnalyzer.flatTarget().all { it == 0.0 })
        val vocal = RoomCalibrationAnalyzer.vocalClarityTarget()
        assertEquals(1.5, vocal[17], 0.0)
        assertEquals(1.5, vocal[16], 0.0)
    }
}
