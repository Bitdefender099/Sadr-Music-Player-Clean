package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomCalibrationProfileTest {
    private fun validProfile() = RoomCalibrationProfile(
        name = "Living room",
        rendererName = "Sony BDV-E880",
        sampleRate = 48_000,
        positionsMeasured = 2,
        measuredByPositionDb = List(2) {
            DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size) { -20.0 }
        },
        averagedResponseDb = DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size) { -20.0 },
        correctionDb = DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size) { 0.5 },
        eqFrequenciesHz = listOf(100f, 1000f),
        calibratedEqGainsDb = listOf(1f, -1f)
    )

    @Test
    fun acceptsCompleteFiniteProfile() {
        assertTrue(validProfile().validate())
    }

    @Test
    fun rejectsNonFiniteMeasurement() {
        val profile = validProfile().copy(
            averagedResponseDb = DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size) { Double.NaN }
        )
        assertFalse(profile.validate())
    }

    @Test
    fun rejectsPositionCountMismatch() {
        assertFalse(validProfile().copy(positionsMeasured = 3).validate())
    }

    @Test
    fun rejectsUnsupportedSampleRateAndOversizedName() {
        assertFalse(validProfile().copy(sampleRate = 96_000).validate())
        assertFalse(validProfile().copy(name = "x".repeat(41)).validate())
    }
}
