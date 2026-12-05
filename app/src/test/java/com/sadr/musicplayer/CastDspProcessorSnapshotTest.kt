package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CastDspProcessorSnapshotTest {
    @Test
    fun createsIndependentProcessorWithEveryCapturedDspSetting() {
        val snapshot = DspSettingsSnapshot(
            eqEnabled = true,
            preampDb = -4.25f,
            compressorEnabled = true,
            compressorThresholdDb = -23f,
            compressorRatio = 3.5f,
            limiterEnabled = false,
            limiterCeilingDb = -2f,
            selectedPreset = "artist_ebi",
            bands = List(64) { index ->
                EqBandSettings(
                    frequencyHz = 20f * Math.pow(1000.0, index / 63.0).toFloat(),
                    gainDb = (index % 9 - 4) * 0.6f,
                    q = 0.7f + (index % 5) * 0.2f
                )
            }
        )

        val first = snapshot.createAudioProcessor()
        val second = snapshot.createAudioProcessor()

        assertNotSame(first, second)
        assertTrue(first.enabled)
        assertEquals(64, first.bandCount)
        assertEquals(snapshot.bands, (0 until first.bandCount).map(first::bandSettings))
        assertEquals(snapshot.preampDb, first.preampDb)
        assertEquals(snapshot.compressorEnabled, first.compressorEnabled)
        assertEquals(snapshot.compressorThresholdDb, first.compressorThresholdDb)
        assertEquals(snapshot.compressorRatio, first.compressorRatio)
        assertEquals(snapshot.limiterEnabled, first.limiterEnabled)
        assertEquals(snapshot.limiterCeilingDb, first.limiterCeilingDb)
    }

    @Test
    fun disabledEqSwitchIsCopiedWithoutChangingOtherControls() {
        val snapshot = DspSettingsSnapshot(
            eqEnabled = false,
            preampDb = 1f,
            compressorEnabled = true,
            compressorThresholdDb = -12f,
            compressorRatio = 2f,
            limiterEnabled = true,
            limiterCeilingDb = -1f,
            selectedPreset = "flat",
            bands = List(64) { index ->
                EqBandSettings(20f * Math.pow(1000.0, index / 63.0).toFloat())
            }
        )

        val processor = snapshot.createAudioProcessor()

        assertTrue(!processor.enabled)
        assertTrue(processor.compressorEnabled)
        assertTrue(processor.limiterEnabled)
        assertEquals(1f, processor.preampDb)
    }
}
