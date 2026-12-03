package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.math.PI

class RoomCalibrationCaptureQualityTest {
    @Test
    fun rejectsEmptyAndDigitalSilence() {
        assertEquals(
            RoomCalibrationCaptureQuality.Failure.EMPTY,
            RoomCalibrationCaptureQuality.assess(shortArrayOf()).failure
        )
        val silence = ShortArray(48_000)
        val assessment = RoomCalibrationCaptureQuality.assess(silence)
        assertFalse(assessment.isUsable)
        assertEquals(RoomCalibrationCaptureQuality.Failure.TOO_QUIET, assessment.failure)
    }

    @Test
    fun rejectsVeryWeakCapture() {
        val weak = ShortArray(48_000) { index ->
            (sin(2.0 * PI * 997.0 * index / 48_000) * 8.0).toInt().toShort()
        }
        assertEquals(
            RoomCalibrationCaptureQuality.Failure.TOO_QUIET,
            RoomCalibrationCaptureQuality.assess(weak).failure
        )
    }

    @Test
    fun acceptsNormalCaptureWithSmallDcOffset() {
        val normal = ShortArray(48_000) { index ->
            (1_200.0 + sin(2.0 * PI * 997.0 * index / 48_000) * 2_500.0)
                .toInt().toShort()
        }
        val assessment = RoomCalibrationCaptureQuality.assess(normal)
        assertTrue(assessment.isUsable)
        assertTrue(assessment.rmsDbfs > -30.0)
        assertEquals(0, assessment.clippedSamples)
    }

    @Test
    fun rejectsSustainedDigitalClipping() {
        val clipped = ShortArray(48_000) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val assessment = RoomCalibrationCaptureQuality.assess(clipped)
        assertEquals(RoomCalibrationCaptureQuality.Failure.CLIPPING, assessment.failure)
        assertTrue(assessment.clippedRatio > 0.99)
    }

    @Test
    fun reportsPositionWhenCaptureIsUnusable() {
        val failure = try {
            RoomCalibrationCaptureQuality.requireUsable(ShortArray(48_000), position = 3)
            null
        } catch (caught: RoomCalibrationCaptureException) {
            caught
        }
        assertEquals(3, failure?.position)
        assertTrue(failure?.message?.contains("موقعیت 3") == true)
    }
}
