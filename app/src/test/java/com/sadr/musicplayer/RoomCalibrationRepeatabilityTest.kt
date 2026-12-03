package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomCalibrationRepeatabilityTest {
    @Test
    fun acceptsIdenticalIndependentSpectra() {
        val base = DoubleArray(22) { index -> index * 0.25 - 4.0 }
        val result = RoomCalibrationRepeatability.assess(listOf(base, base.copyOf()))
        assertTrue(result.consistent)
        assertEquals(0.0, result.rmsDeviationDb, 1e-9)
    }

    @Test
    fun ignoresUniformCaptureGainDifferenceAfterReferenceNormalization() {
        val base = DoubleArray(22) { index -> index * 0.4 - 3.0 }
        val louder = DoubleArray(22) { base[it] + 8.0 }
        val result = RoomCalibrationRepeatability.assess(listOf(base, louder))
        assertTrue(result.consistent)
        assertEquals(0.0, result.rmsDeviationDb, 1e-9)
    }

    @Test
    fun averagedResponseIsIndependentOfUniformCaptureGain() {
        val base = DoubleArray(22) { index -> index * 0.4 - 3.0 }
        val louder = DoubleArray(22) { base[it] + 8.0 }
        val result = RoomCalibrationRepeatability.assess(listOf(base, louder))
        val expected = RoomCalibrationAnalyzer.averageMeasurements(
            listOf(
                DoubleArray(22) { base[it] - (9..15).map { band -> base[band] }.average() },
                DoubleArray(22) { louder[it] - (9..15).map { band -> louder[band] }.average() }
            )
        )
        expected.indices.forEach { band ->
            assertEquals(expected[band], result.averagedResponseDb[band], 1e-9)
        }
        assertEquals(0.0, (9..15).map { result.averagedResponseDb[it] }.average(), 1e-9)
    }

    @Test
    fun rejectsInconsistentFrequencyResponse() {
        val first = DoubleArray(22)
        // A broad, repeatable spectral mismatch outside the 500 Hz–2 kHz
        // normalization band should exceed the configured RMS guardrail.
        val second = DoubleArray(22).also { spectrum ->
            (0..4).forEach { spectrum[it] = 20.0 }
            (17..21).forEach { spectrum[it] = -20.0 }
        }
        val result = RoomCalibrationRepeatability.assess(listOf(first, second))
        assertFalse(result.consistent)
        assertTrue(result.rmsDeviationDb > RoomCalibrationRepeatability.DEFAULT_MAX_RMS_DEVIATION_DB)
    }

    @Test
    fun rejectsInvalidInput() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            RoomCalibrationRepeatability.assess(listOf(DoubleArray(22)))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            RoomCalibrationRepeatability.assess(listOf(DoubleArray(21), DoubleArray(21)))
        }
    }
}
