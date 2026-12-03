package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RoomCalibrationEqPreviewTest {
    @Test
    fun previewAppliesCorrectionAndCancelRestoresExactOriginalCurve() {
        val bands = listOf(
            EqBandSettings(100f, 1.25f),
            EqBandSettings(1000f, -0.5f),
            EqBandSettings(8000f, 2f)
        )
        var active = bands.map { it.gainDb }
        val preview = RoomCalibrationEqPreview(bands, setGains = { active = it }, readCurrentGains = { active })
        val correction = DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size) { -2.0 }

        preview.preview(correction, bands)
        assertEquals(RoomCalibrationEqPreview.State.PREVIEWING, preview.state)
        assertEquals(listOf(-0.75f, -2.5f, 0f), active)

        preview.cancel()
        assertEquals(bands.map { it.gainDb }, active)
        assertEquals(RoomCalibrationEqPreview.State.CANCELLED, preview.state)
    }

    @Test
    fun appliedPreviewCannotBeCancelledOrPreviewedAgain() {
        val bands = listOf(EqBandSettings(1000f, 0f))
        val preview = RoomCalibrationEqPreview(bands, setGains = { })
        preview.preview(
            DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size),
            bands
        )
        preview.apply()
        assertEquals(RoomCalibrationEqPreview.State.APPLIED, preview.state)
        assertThrows(IllegalStateException::class.java) { preview.cancel() }
        assertThrows(IllegalStateException::class.java) {
            preview.preview(DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size), bands)
        }
    }

    @Test
    fun refusesToPreviewIfEqWasChangedDuringMeasurement() {
        val original = listOf(EqBandSettings(1000f, 0f))
        val changed = listOf(EqBandSettings(1000f, 1f))
        val preview = RoomCalibrationEqPreview(original, setGains = { })
        assertThrows(IllegalArgumentException::class.java) {
            preview.preview(
                DoubleArray(RoomCalibrationAnalyzer.octaveBandCentersHz.size),
                changed
            )
        }
    }
    @Test
    fun absoluteProfilePreviewReplacesCurveAndCancelRestoresCurrentCurve() {
        val bands = listOf(EqBandSettings(100f, 1f), EqBandSettings(1000f, -2f))
        var active = bands.map { it.gainDb }
        val preview = RoomCalibrationEqPreview(bands, setGains = { active = it }, readCurrentGains = { active })
        preview.previewAbsolute(listOf(4f, -5f), bands)
        assertEquals(listOf(4f, -5f), active)
        preview.cancel()
        assertEquals(bands.map { it.gainDb }, active)
    }

}
