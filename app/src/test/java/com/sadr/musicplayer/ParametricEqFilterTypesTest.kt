package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class ParametricEqFilterTypesTest {
    private fun configured() = ParametricEqAudioProcessor().apply {
        configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        flush()
    }

    @Test
    fun supportsAllSixIndependentBiquadFilterTypes() {
        val processor = configured()
        val defaults = (0 until processor.bandCount).map(processor::bandSettings).toMutableList()

        defaults[0] = defaults[0].copy(
            frequencyHz = 1_000f, gainDb = 6f, q = 1f,
            filterType = EqFilterType.PEAKING, enabled = true
        )
        defaults[1] = defaults[1].copy(
            frequencyHz = 1_000f, gainDb = 6f, q = 0.707f,
            filterType = EqFilterType.LOW_SHELF, enabled = true
        )
        defaults[2] = defaults[2].copy(
            frequencyHz = 5_000f, gainDb = 6f, q = 0.707f,
            filterType = EqFilterType.HIGH_SHELF, enabled = true
        )
        defaults[3] = defaults[3].copy(
            frequencyHz = 2_000f, gainDb = 0f, q = 0.707f,
            filterType = EqFilterType.LOW_PASS, enabled = true
        )
        defaults[4] = defaults[4].copy(
            frequencyHz = 2_000f, gainDb = 0f, q = 0.707f,
            filterType = EqFilterType.HIGH_PASS, enabled = true
        )
        defaults[5] = defaults[5].copy(
            frequencyHz = 1_000f, gainDb = 0f, q = 5f,
            filterType = EqFilterType.NOTCH, enabled = true
        )
        processor.setBands(defaults)

        assertTrue(processor.frequencyResponseDb(1_000f) > 5.5f)
        assertTrue(processor.frequencyResponseDb(20f) > 5.5f)
        assertTrue(processor.frequencyResponseDb(20_000f) > 5.5f)
        assertTrue(processor.frequencyResponseDb(10_000f) < -20f)
        assertTrue(processor.frequencyResponseDb(100f) < -20f)
        assertTrue(processor.frequencyResponseDb(1_000f).isFinite())
        assertEquals(64, processor.bandCount)
    }

    @Test
    fun disabledFilterIsRemovedFromTheCombinedResponse() {
        val processor = configured()
        val bands = (0 until processor.bandCount).map(processor::bandSettings).toMutableList()
        bands[12] = bands[12].copy(
            frequencyHz = 1_200f,
            gainDb = 9f,
            filterType = EqFilterType.PEAKING,
            enabled = false
        )
        processor.setBands(bands)
        assertTrue(kotlin.math.abs(processor.frequencyResponseDb(1_200f)) < 0.01f)
    }

    @Test
    fun allFilterModesProcessFinitePcmWithoutUnstableCoefficients() {
        val processor = configured().apply { enabled = true }
        val bands = (0 until processor.bandCount).map { index ->
            val old = processor.bandSettings(index)
            old.copy(
                gainDb = if (index % 2 == 0) 6f else -6f,
                q = 0.5f + (index % 8),
                filterType = EqFilterType.values()[index % EqFilterType.values().size],
                enabled = true
            )
        }
        processor.setBands(bands)

        val input = ByteBuffer.allocateDirect(4_096 * 2 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        repeat(4_096 * 2) { index ->
            input.putFloat(if (index % 2 == 0) 0.25f else -0.25f)
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.getOutput().duplicate().order(ByteOrder.nativeOrder())
        var count = 0
        while (output.remaining() >= Float.SIZE_BYTES) {
            assertTrue("Every output sample must remain finite", output.float.isFinite())
            count++
        }
        assertEquals(4_096 * 2, count)
    }

    @Test
    fun resetAllRestoresTheDefaultEnabledPeakingBank() {
        val processor = configured()
        processor.setBand(0, 500f, 8f, 3f, EqFilterType.NOTCH, false)
        processor.resetAllBands()
        val first = processor.bandSettings(0)
        assertEquals(EqFilterType.PEAKING, first.filterType)
        assertTrue(first.enabled)
        assertEquals(0f, first.gainDb, 0.0001f)
        assertEquals(1f, first.q, 0.0001f)
    }
}
