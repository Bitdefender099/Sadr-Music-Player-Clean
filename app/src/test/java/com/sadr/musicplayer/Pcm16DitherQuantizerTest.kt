package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Pcm16DitherQuantizerTest {
    @Test
    fun tpdfDitherPreservesSubLsbAverageWithoutStickingToOneCode() {
        val quantizer = Pcm16DitherQuantizer(noiseShapingEnabled = false)
        quantizer.configure(1)
        val input = 0.25 / 32768.0
        val output = ShortArray(20_000) { quantizer.quantize(input, 0).toShort() }
        val meanLsb = output.map { it.toInt() }.average()
        assertTrue("Sub-LSB signal should not be biased to silence", meanLsb in 0.15..0.35)
        assertTrue("Dither should decorrelate quantization from a constant input", output.any { it == 0.toShort() } &&
            output.any { it == 1.toShort() })
    }

    @Test
    fun noiseShapingRemainsBoundedForLowLevelStereoSignal() {
        val quantizer = Pcm16DitherQuantizer(noiseShapingEnabled = true)
        quantizer.configure(2)
        val left = ShortArray(12_000)
        val right = ShortArray(12_000)
        repeat(left.size) { frame ->
            val sample = if (frame % 2 == 0) 0.3 / 32768.0 else -0.3 / 32768.0
            left[frame] = quantizer.quantize(sample, 0)
            right[frame] = quantizer.quantize(sample, 1)
        }
        assertTrue(left.all { kotlin.math.abs(it.toInt()) <= 2 })
        assertTrue(right.all { kotlin.math.abs(it.toInt()) <= 2 })
        assertTrue(left.any { it != 0.toShort() })
        assertTrue(right.any { it != 0.toShort() })
    }

    @Test
    fun identicalStereoInputsUseIndependentDitherSequences() {
        val quantizer = Pcm16DitherQuantizer(noiseShapingEnabled = false)
        quantizer.configure(2)
        val left = ShortArray(4_096)
        val right = ShortArray(4_096)

        repeat(left.size) { frame ->
            val sample = 0.25 / 32768.0
            left[frame] = quantizer.quantize(sample, 0)
            right[frame] = quantizer.quantize(sample, 1)
        }

        assertTrue(
            "Identical channel input must not receive the same correlated dither sequence",
            left.indices.any { left[it] != right[it] }
        )
        assertTrue(left.map { it.toInt() }.average() in 0.15..0.35)
        assertTrue(right.map { it.toInt() }.average() in 0.15..0.35)
    }

    @Test
    fun resetRestoresIndependentDeterministicChannelSequences() {
        val quantizer = Pcm16DitherQuantizer(noiseShapingEnabled = true)
        quantizer.configure(2)
        repeat(128) {
            quantizer.quantize(0.4 / 32768.0, 0)
            quantizer.quantize(0.4 / 32768.0, 1)
        }

        quantizer.reset()
        val resetLeft = ShortArray(256) { quantizer.quantize(0.4 / 32768.0, 0) }
        val resetRight = ShortArray(256) { quantizer.quantize(0.4 / 32768.0, 1) }

        val fresh = Pcm16DitherQuantizer(noiseShapingEnabled = true).apply { configure(2) }
        val freshLeft = ShortArray(256) { fresh.quantize(0.4 / 32768.0, 0) }
        val freshRight = ShortArray(256) { fresh.quantize(0.4 / 32768.0, 1) }

        assertArrayEquals(freshLeft, resetLeft)
        assertArrayEquals(freshRight, resetRight)
        assertTrue(resetLeft.indices.any { resetLeft[it] != resetRight[it] })
    }

    @Test
    fun nonFiniteAndClippedSamplesCannotWrapAround() {
        val quantizer = Pcm16DitherQuantizer()
        quantizer.configure(1)
        assertEquals(0.toShort(), quantizer.quantize(Double.NaN, 0))
        assertEquals(0.toShort(), quantizer.quantize(Double.POSITIVE_INFINITY, 0))
        assertEquals(Short.MAX_VALUE, quantizer.quantize(1.2, 0))
        assertEquals(Short.MIN_VALUE, quantizer.quantize(-1.2, 0))
    }

    @Test
    fun resetClearsNoiseShapingHistory() {
        val quantizer = Pcm16DitherQuantizer()
        quantizer.configure(1)
        repeat(100) { quantizer.quantize(0.4 / 32768.0, 0) }
        quantizer.reset()
        val afterReset = quantizer.quantize(0.4 / 32768.0, 0)
        val fresh = Pcm16DitherQuantizer().apply { configure(1) }
            .quantize(0.4 / 32768.0, 0)
        assertEquals(fresh, afterReset)
    }
}
