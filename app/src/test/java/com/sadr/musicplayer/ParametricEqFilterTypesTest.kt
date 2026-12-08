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
        val defaults = (0 until processor.bandCount).map(processor::bandSettings)

        fun responseFor(type: EqFilterType, frequency: Float, gain: Float, q: Float): (Float) -> Float {
            val filters = defaults.map { it.copy(gainDb = 0f, enabled = false) }.toMutableList()
            filters[0] = filters[0].copy(
                frequencyHz = frequency,
                gainDb = gain,
                q = q,
                filterType = type,
                enabled = true
            )
            processor.setBands(filters)
            return processor::frequencyResponseDb
        }

        assertTrue(responseFor(EqFilterType.PEAKING, 1_000f, 6f, 1f)(1_000f) > 5.5f)
        val lowShelf = responseFor(EqFilterType.LOW_SHELF, 1_000f, 6f, 0.707f)
        assertTrue(lowShelf(20f) > 5.5f)
        assertTrue(kotlin.math.abs(lowShelf(20_000f)) < 0.5f)

        val highShelf = responseFor(EqFilterType.HIGH_SHELF, 5_000f, 6f, 0.707f)
        assertTrue(highShelf(20_000f) > 5.5f)
        assertTrue(kotlin.math.abs(highShelf(20f)) < 0.5f)

        val lowPass = responseFor(EqFilterType.LOW_PASS, 2_000f, 0f, 0.707f)
        assertTrue(lowPass(100f) > -0.5f)
        assertTrue(lowPass(2_000f) in -3.5f..-2.5f)
        assertTrue(lowPass(10_000f) < -20f)

        val highPass = responseFor(EqFilterType.HIGH_PASS, 2_000f, 0f, 0.707f)
        assertTrue(highPass(100f) < -20f)
        assertTrue(highPass(2_000f) in -3.5f..-2.5f)
        assertTrue(highPass(10_000f) > -0.5f)

        val notch = responseFor(EqFilterType.NOTCH, 1_000f, 0f, 5f)
        assertTrue(notch(1_000f) < -20f)
        assertTrue(notch(100f) > -0.5f)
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
