package com.sadr.musicplayer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaPcmResamplerTest {
    private fun signal(frameCount: Int): FloatArray {
        val samples = FloatArray(frameCount * 2)
        for (frame in 0 until frameCount) {
            val value = (frame % 100) / 100f
            samples[frame * 2] = value
            samples[frame * 2 + 1] = -value
        }
        return samples
    }

    @Test
    fun converts44100HzInputToApproximately48000HzOutput() {
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(signal(4_410), 44_100)

        assertEquals(4_799, pcm.size / 4)
        assertEquals(0, pcm.size % 4)
    }

    @Test
    fun outputIsIndependentOfDecoderBufferBoundaries() {
        val wholeInput = signal(4_410)
        val whole = DlnaPcmResampler().process(wholeInput, 44_100)

        val splitResampler = DlnaPcmResampler()
        val first = splitResampler.process(wholeInput.copyOfRange(0, 1_000 * 2), 44_100)
        val second = splitResampler.process(wholeInput.copyOfRange(1_000 * 2, 2_700 * 2), 44_100)
        val third = splitResampler.process(wholeInput.copyOfRange(2_700 * 2, wholeInput.size), 44_100)
        val split = first + second + third

        assertEquals(whole.size, split.size)
        val wholeSamples = ByteBuffer.wrap(whole).order(ByteOrder.LITTLE_ENDIAN)
        val splitSamples = ByteBuffer.wrap(split).order(ByteOrder.LITTLE_ENDIAN)
        while (wholeSamples.remaining() >= 2) {
            assertTrue(
                kotlin.math.abs(wholeSamples.short.toInt() - splitSamples.short.toInt()) <= 1
            )
        }
    }

    @Test
    fun monoAndNonFiniteSamplesCanBeSafelyMappedBeforeResampling() {
        val resampler = DlnaPcmResampler()
        val input = FloatArray(200 * 2)
        for (i in input.indices step 2) {
            input[i] = if (i == 0) Float.NaN else 0.25f
            input[i + 1] = if (i == 0) Float.POSITIVE_INFINITY else -0.25f
        }

        val pcm = resampler.process(input, 48_000)
        assertTrue(pcm.isNotEmpty())
        assertEquals(0, pcm.size % 4)
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        while (samples.remaining() >= 2) {
            val value = samples.short
            assertTrue(value.toInt() in Short.MIN_VALUE..Short.MAX_VALUE)
        }
    }

    @Test
    fun finishDrainsToRoundedOutputFrameCountForCommonRates() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val resampler = DlnaPcmResampler()
            val inputFrames = rate / 10
            val body = resampler.process(signal(inputFrames), rate)
            val tail = resampler.finish()
            assertEquals(4_800, (body.size + tail.size) / 4)
            assertEquals(0, (body.size + tail.size) % 4)
            assertTrue(resampler.finish().isEmpty())
        }
    }

    @Test
    fun finishHandlesSingleFrameInput() {
        val resampler = DlnaPcmResampler()
        val body = resampler.process(floatArrayOf(0.5f, -0.5f), 48_000)
        assertTrue(body.isEmpty())
        val tail = resampler.finish()
        assertEquals(4, tail.size)
    }

    @Test
    fun finishOutputIsIndependentOfDecoderBufferBoundaries() {
        val input = signal(4_410)
        val wholeResampler = DlnaPcmResampler()
        val whole = wholeResampler.process(input, 44_100) + wholeResampler.finish()

        val splitResampler = DlnaPcmResampler()
        val split = splitResampler.process(input.copyOfRange(0, 1_000 * 2), 44_100) +
            splitResampler.process(input.copyOfRange(1_000 * 2, input.size), 44_100) +
            splitResampler.finish()

        assertEquals(whole.size, split.size)
        val a = ByteBuffer.wrap(whole).order(ByteOrder.LITTLE_ENDIAN)
        val b = ByteBuffer.wrap(split).order(ByteOrder.LITTLE_ENDIAN)
        while (a.remaining() >= 2) {
            assertTrue(kotlin.math.abs(a.short.toInt() - b.short.toInt()) <= 1)
        }
    }

    @Test
    fun resetStartsANewInterpolationSegment() {
        val resampler = DlnaPcmResampler()
        val signal = signal(1_000)
        val first = resampler.process(signal, 48_000)
        resampler.reset()
        val afterReset = resampler.process(signal, 48_000)
        assertTrue(first.contentEquals(afterReset))
    }
}
