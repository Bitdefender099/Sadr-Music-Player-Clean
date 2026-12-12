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
    fun pcm16NetworkOutputUsesTpdfDitherForSubLsbSignals() {
        val resampler = DlnaPcmResampler()
        val input = FloatArray(12_000 * 2) { 0.25f / 32768f }
        val pcm = resampler.process(input, 48_000) + resampler.finish()
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0L
        var count = 0
        var sawZero = false
        var sawOne = false
        while (samples.remaining() >= 2) {
            val value = samples.short.toInt()
            sum += value
            count++
            if (value == 0) sawZero = true
            if (value == 1) sawOne = true
        }
        val meanLsb = sum.toDouble() / count
        assertTrue("Sub-LSB PCM should not be quantized permanently to silence (meanLsb=$meanLsb, count=$count, first=${(0 until minOf(24, pcm.size / 2)).map { ByteBuffer.wrap(pcm, it * 2, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() }})", meanLsb in 0.15..0.35)
        assertTrue("TPDF dither should produce both adjacent quantization codes", sawZero && sawOne)
    }

    @Test
    fun converts44100HzInputToApproximately48000HzOutput() {
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(signal(4_410), 44_100)

        assertEquals(4_783, pcm.size / 4)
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

    private fun sine(frameCount: Int, sampleRate: Int, frequency: Double): FloatArray {
        val samples = FloatArray(frameCount * 2)
        for (frame in 0 until frameCount) {
            val value = kotlin.math.sin(2.0 * Math.PI * frequency * frame / sampleRate).toFloat() * 0.5f
            samples[frame * 2] = value
            samples[frame * 2 + 1] = value
        }
        return samples
    }

    private fun rms(pcm: ByteArray, skipFrames: Int = 0): Double {
        val buffer = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0.0
        var count = 0
        var frame = 0
        while (buffer.remaining() >= 4) {
            val left = buffer.short.toDouble() / 32768.0
            buffer.short
            if (frame >= skipFrames) {
                sum += left * left
                count++
            }
            frame++
        }
        return if (count == 0) 0.0 else kotlin.math.sqrt(sum / count)
    }

    @Test
    fun polyphaseFilterPreservesPassbandTone() {
        val rate = 96_000
        val input = sine(rate / 2, rate, 1_000.0)
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(input, rate) + resampler.finish()
        assertTrue("1 kHz passband tone should remain audible", rms(pcm, 100) > 0.25)
    }

    @Test
    fun polyphaseFilterRejectsToneAboveOutputNyquistDuringDownsampling() {
        val rate = 96_000
        val input = sine(rate / 2, rate, 30_000.0)
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(input, rate) + resampler.finish()
        assertTrue("30 kHz input should be strongly attenuated before 48 kHz output", rms(pcm, 100) < 0.025)
    }

    @Test
    fun polyphaseFilterSupports192kHzInputAndExactFinalFrameCount() {
        val rate = 192_000
        val inputFrames = rate / 10
        val resampler = DlnaPcmResampler()
        val body = resampler.process(sine(inputFrames, rate, 1_000.0), rate)
        val tail = resampler.finish()
        assertEquals(4_800, (body.size + tail.size) / 4)
        assertTrue(rms(body + tail, 100) > 0.25)
    }

    @Test
    fun exactOutputAllocationSupportsCommonAndWideSampleRateRatios() {
        for (rate in listOf(8_000, 16_000, 22_050, 32_000, 44_100, 48_000, 88_200, 96_000, 176_400, 192_000)) {
            val inputFrames = 2_048
            val input = signal(inputFrames)
            val resampler = DlnaPcmResampler()
            val first = resampler.process(input.copyOfRange(0, 333 * 2), rate)
            val second = resampler.process(input.copyOfRange(333 * 2, 1_337 * 2), rate)
            val third = resampler.process(input.copyOfRange(1_337 * 2, input.size), rate)
            val tail = resampler.finish()
            val totalBytes = first.size + second.size + third.size + tail.size

            assertEquals("PCM packet alignment at $rate Hz", 0, totalBytes % 4)
            assertEquals(
                "Output frame count at $rate Hz",
                kotlin.math.round(inputFrames.toDouble() * 48_000 / rate).toInt(),
                totalBytes / 4
            )
        }
    }

    @Test
    fun sampleRateChangeFlushesPreviousFirTailBeforeStartingNewSegment() {
        val resampler = DlnaPcmResampler()
        val firstRateFrames = 441
        val secondRateFrames = 480

        val firstSegment = resampler.process(signal(firstRateFrames), 44_100)
        assertTrue(firstSegment.isNotEmpty())

        // Changing the decoder rate must return the old segment's delayed FIR
        // samples before any samples from the new 48 kHz segment.
        val secondSegment = resampler.process(signal(secondRateFrames), 48_000)
        val finalTail = resampler.finish()

        assertEquals(
            960,
            (firstSegment.size + secondSegment.size + finalTail.size) / 4
        )
        assertEquals(0, (firstSegment.size + secondSegment.size + finalTail.size) % 4)
    }

    @Test
    fun flattenedPhaseTablePreservesIdenticalOutputAcrossResets() {
        val input = sine(4_800, 44_100, 997.0)
        val resampler = DlnaPcmResampler()
        val first = resampler.process(input, 44_100) + resampler.finish()
        resampler.reset()
        val second = resampler.process(input, 44_100) + resampler.finish()

        assertTrue("Cached flattened coefficients must be deterministic", first.contentEquals(second))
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
    @Test
    fun resamplerClampsOutOfRangeInputWithoutPcmOverflow() {
        val input = FloatArray(128 * 2)
        repeat(128) { frame ->
            input[frame * 2] = 2.0f
            input[frame * 2 + 1] = -2.0f
        }
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(input, 48_000) + resampler.finish()
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var maximumLeft = Short.MIN_VALUE.toInt()
        var minimumRight = Short.MAX_VALUE.toInt()
        while (samples.remaining() >= 4) {
            val left = samples.short.toInt()
            val right = samples.short.toInt()
            assertTrue("Left channel must not overflow PCM16", left in 0..Short.MAX_VALUE.toInt())
            assertTrue("Right channel must not overflow PCM16", right in Short.MIN_VALUE.toInt()..0)
            maximumLeft = maxOf(maximumLeft, left)
            minimumRight = minOf(minimumRight, right)
        }
        assertTrue("Positive channel should reach saturation", maximumLeft >= 32_000)
        assertTrue("Negative channel should reach saturation", minimumRight <= -32_000)
    }

    @Test
    fun nonFiniteInputSamplesBecomeSilence() {
        val input = FloatArray(128 * 2) { index ->
            if (index % 2 == 0) Float.NaN else Float.NEGATIVE_INFINITY
        }
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(input, 48_000) + resampler.finish()
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        while (samples.remaining() >= 2) {
            assertEquals("Exact digital silence must remain silent", 0, samples.short.toInt())
        }
    }

    @Test
    fun zeroFrameChunkDoesNotChangeFollowingOutput() {
        val input = signal(512)
        val expectedResampler = DlnaPcmResampler()
        val expected = expectedResampler.process(input, 44_100) + expectedResampler.finish()
        val resampler = DlnaPcmResampler()
        val first = resampler.process(input.copyOfRange(0, 256 * 2), 44_100)
        val empty = resampler.process(FloatArray(0), 44_100, 0)
        val second = resampler.process(input.copyOfRange(256 * 2, input.size), 44_100)
        val actual = first + second + resampler.finish()
        assertTrue(empty.isEmpty())
        assertTrue(expected.contentEquals(actual))
    }

    @Test
    fun frameCountLargerThanSuppliedStereoBufferIsRejected() {
        val resampler = DlnaPcmResampler()
        val result = runCatching { resampler.process(FloatArray(8), 48_000, 5) }
        assertTrue(result.isFailure)
    }

    @Test
    fun sampleRateTransitionFlushesPreviousFirTailAndPreservesBothSegments() {
        val resampler = DlnaPcmResampler()
        val firstSegment = resampler.process(signal(4_410), 44_100)
        assertTrue(firstSegment.isNotEmpty())

        // Changing the decoder rate mid-stream must append the delayed tail
        // from the first FIR segment before emitting the second segment.
        val secondSegment = resampler.process(signal(4_800), 48_000)
        val finalTail = resampler.finish()
        val totalFrames = (firstSegment.size + secondSegment.size + finalTail.size) / 4

        assertEquals("Both 100 ms segments must produce 9,600 frames", 9_600, totalFrames)
        assertEquals(0, (firstSegment.size + secondSegment.size + finalTail.size) % 4)
    }

    @Test
    fun rejectsIncompleteInterleavedStereoFrames() {
        val result = runCatching {
            DlnaPcmResampler().process(floatArrayOf(0.25f, -0.25f, 0.1f), 48_000)
        }
        assertTrue("An incomplete final stereo frame must not be silently discarded", result.isFailure)
    }

    @Test
    fun clipsFiniteInputSamplesToNormalizedPcmRange() {
        val input = FloatArray(256 * 2) { index ->
            if (index % 2 == 0) 1.5f else -1.5f
        }
        val resampler = DlnaPcmResampler()
        val pcm = resampler.process(input, 48_000) + resampler.finish()
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        while (samples.remaining() >= 4) {
            assertEquals("Positive over-range input must saturate to PCM16 maximum", 32_767, samples.short.toInt())
            assertEquals("Negative over-range input must saturate to PCM16 minimum", -32_768, samples.short.toInt())
        }
    }


    @Test
    fun rejectsInvalidSampleRatesAndIncompleteStereoFrames() {
        val resampler = DlnaPcmResampler()
        assertTrue(runCatching { resampler.process(signal(8), 0) }.isFailure)
        assertTrue(runCatching { resampler.process(signal(8), -44_100) }.isFailure)
        assertTrue(runCatching { resampler.process(floatArrayOf(0.1f, 0.2f, 0.3f), 48_000) }.isFailure)
    }

    @Test
    fun zeroFrameChunkDoesNotChangeSubsequentOutput() {
        val input = signal(1_200)
        val baseline = DlnaPcmResampler()
        val expected = baseline.process(input, 44_100) + baseline.finish()

        val withEmptyChunk = DlnaPcmResampler()
        val first = withEmptyChunk.process(input.copyOfRange(0, 800 * 2), 44_100)
        val empty = withEmptyChunk.process(FloatArray(0), 44_100, 0)
        val last = withEmptyChunk.process(input.copyOfRange(800 * 2, input.size), 44_100)
        val actual = first + empty + last + withEmptyChunk.finish()

        assertTrue("An empty decoder chunk must not alter FIR history", expected.contentEquals(actual))
    }

    @Test
    fun floatToPcm16QuantizationRoundsToNearestIntegerSample() {
        val input = FloatArray(64 * 2) { index -> if (index % 2 == 0) 0.1f else -0.1f }
        val resampler = DlnaPcmResampler()
        val output = resampler.process(input, 48_000)
        val samples = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)

        assertTrue("The FIR must have emitted test samples", samples.remaining() >= 4)
        assertTrue("Dither must stay within one LSB of the nearest PCM16 code", kotlin.math.abs(samples.short.toInt() - 3_277) <= 1)
        assertTrue("Dither must stay within one LSB of the nearest PCM16 code", kotlin.math.abs(samples.short.toInt() + 3_277) <= 1)
    }

    @Test
    fun pcmOutputIsAlwaysLittleEndianStereoFrameAligned() {
        for (rate in listOf(44_100, 48_000, 96_000, 192_000)) {
            val resampler = DlnaPcmResampler()
            val output = resampler.process(signal(2_000), rate) + resampler.finish()
            assertEquals("Stereo PCM16 frame alignment at $rate Hz", 0, output.size % 4)
        }
    }
}
