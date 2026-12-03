package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DlnaRoomCalibrationSessionTest {
    @Test
    fun acceptsHealthyCaptureAndReportsLevel() {
        val samples = ShortArray(16_384) { index ->
            (sin(2.0 * PI * 1000.0 * index / 48_000.0) * 8_000.0).toInt().toShort()
        }
        val quality = DlnaRoomCalibrationSession.assessCapture(samples)
        assertTrue(quality.rmsDbfs in -20.0..-10.0)
        assertEquals(0.0, quality.clippedPercent, 0.0)
    }

    @Test
    fun rejectsSilenceAndClippedCaptureBeforeGeneratingEq() {
        assertThrows(IllegalArgumentException::class.java) {
            DlnaRoomCalibrationSession.assessCapture(ShortArray(16_384))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DlnaRoomCalibrationSession.assessCapture(ShortArray(16_384) { Short.MAX_VALUE })
        }
    }

    @Test
    fun rejectsTooShortCapture() {
        assertThrows(IllegalArgumentException::class.java) {
            DlnaRoomCalibrationSession.assessCapture(ShortArray(4096) { 1000 })
        }
    }
}
