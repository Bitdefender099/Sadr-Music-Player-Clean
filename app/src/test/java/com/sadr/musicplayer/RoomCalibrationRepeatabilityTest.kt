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
    fun rejectsInconsistentFrequencyResponse() {
        val first = DoubleArray(22)
        val second = DoubleArray(22).also { it[0] = 18.0; it[1] = -16.0; it[20] = 14.0 }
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
