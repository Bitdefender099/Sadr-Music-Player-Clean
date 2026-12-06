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
class ParametricEqAudioProcessorTest {

    private fun configuredProcessor(): ParametricEqAudioProcessor {
        return ParametricEqAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
        }
    }

    private fun pcm(vararg samples: Short): ByteBuffer {
        return ByteBuffer.allocateDirect(samples.size * 2)
            .order(ByteOrder.nativeOrder())
            .apply {
                samples.forEach(::putShort)
                flip()
            }
    }

    private fun readSamples(buffer: ByteBuffer): List<Short> {
        val result = mutableListOf<Short>()
        val data = buffer.duplicate().order(ByteOrder.nativeOrder())
        while (data.remaining() >= 2) result += data.short
        return result
    }

    @Test
    fun reusesDirectOutputBufferAfterPreviousOutputIsConsumed() {
        val processor = configuredProcessor().apply {
            // This test targets buffer ownership/reuse, not DSP quantization.
            enabled = false
        }

        processor.queueInput(pcm(1_000, -1_000, 2_000, -2_000))
        val firstOutput = processor.getOutput()
        val firstSamples = readSamples(firstOutput)
        firstOutput.position(firstOutput.limit())

        assertEquals(
            listOf(1_000.toShort(), (-1_000).toShort(), 2_000.toShort(), (-2_000).toShort()),
            firstSamples
        )
        processor.queueInput(pcm(500, -500, 1_500, -1_500))
        val secondOutput = processor.getOutput()

        assertTrue(
            "The DSP should reuse its direct output buffer after the previous output is consumed",
            firstOutput === secondOutput
        )
        assertEquals(
            listOf(500.toShort(), (-500).toShort(), 1_500.toShort(), (-1_500).toShort()),
            readSamples(secondOutput)
        )
    }

    @Test
    fun flushDropsReusableOutputBufferFromPreviousPlaybackSegment() {
        val processor = configuredProcessor()

        processor.queueInput(pcm(1_000, -1_000))
        val firstOutput = processor.getOutput()
        readSamples(firstOutput)
        firstOutput.position(firstOutput.limit())

        processor.flush()
        processor.queueInput(pcm(500, -500))
        val secondOutput = processor.getOutput()

        assertTrue("A new playback segment must not retain the old direct buffer", firstOutput !== secondOutput)
        val actual = readSamples(secondOutput)
        val expected = listOf(500, -500)
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (source, rendered) ->
            assertTrue("Dithered PCM16 output may differ by at most one LSB", kotlin.math.abs(source - rendered.toInt()) <= 1)
        }
    }

    @Test
    fun doesNotOverwriteOutputBufferThatHasNotBeenConsumed() {
        val processor = configuredProcessor()

        processor.queueInput(pcm(1_000, -1_000))
        val firstOutput = processor.getOutput()

        processor.queueInput(pcm(500, -500))
        val secondOutput = processor.getOutput()

        assertTrue("An unread output buffer must not be overwritten", firstOutput !== secondOutput)
        val firstSamples = readSamples(firstOutput)
        val secondSamples = readSamples(secondOutput)
        val expectedFirst = listOf(1_000, -1_000)
        val expectedSecond = listOf(500, -500)
        assertEquals(expectedFirst.size, firstSamples.size)
        assertEquals(expectedSecond.size, secondSamples.size)
        expectedFirst.zip(firstSamples).forEach { (source, rendered) ->
            assertTrue("Unread first PCM buffer must remain intact within one LSB", kotlin.math.abs(source - rendered.toInt()) <= 1)
        }
        expectedSecond.zip(secondSamples).forEach { (source, rendered) ->
            assertTrue("Second PCM buffer must contain its own samples within one LSB", kotlin.math.abs(source - rendered.toInt()) <= 1)
        }
    }

    @Test
    fun allSixtyFourActiveBandsKeepStableStereoProcessingAndCanReturnToFlat() {
        val processor = configuredProcessor()
        processor.setBandGains(List(64) { 0.1f })

        fun processTone(startFrame: Int): List<Short> {
            // Complete the 20 ms transition before changing the next curve.
            val frames = 2_048
            val input = ByteBuffer.allocateDirect(frames * 2 * 2)
                .order(ByteOrder.nativeOrder())
            repeat(frames) { offset ->
                val sample = (kotlin.math.sin(
                    2.0 * Math.PI * 750.0 * (startFrame + offset) / 48_000.0
                ) * 1_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            return readSamples(processor.getOutput())
        }

        val processed = processTone(0)
        assertEquals(4_096, processed.size)
        for (frame in 0 until 2_048) {
            assertEquals(
                "All active filters must preserve identical stereo channels",
                processed[frame * 2],
                processed[frame * 2 + 1]
            )
        }

        processor.setBandGains(List(64) { 0f })
        val flat = processTone(2_048)
        assertEquals(4_096, flat.size)
        assertTrue(flat.all { it.toInt() in -32_768..32_767 })
    }

    @Test
    fun disabledDspStagesPreserveOriginalPcmBits() {
        val processor = configuredProcessor().apply {
            compressorEnabled = false
            limiterEnabled = false
            preampDb = 0f
        }
        val samples = listOf(
            Short.MIN_VALUE, Short.MAX_VALUE, 0, 1, -1, 12_345, -23_456, 7
        )
        val input = ByteBuffer.allocateDirect(samples.size * 2)
            .order(ByteOrder.nativeOrder())
            .apply {
                samples.forEach(::putShort)
                flip()
            }

        processor.queueInput(input)

        assertEquals(samples, readSamples(processor.getOutput()))
    }

    @Test
    fun bypassPreservesPcmSamples() {
        val processor = configuredProcessor()
        processor.enabled = false
        val input = pcm(1_000, -1_000, 2_000, -2_000)

        processor.queueInput(input)

        assertEquals(
            listOf(1_000.toShort(), (-1_000).toShort(), 2_000.toShort(), (-2_000).toShort()),
            readSamples(processor.getOutput())
        )
    }

    @Test
    fun flatEqPreservesLowLevelPcmSamples() {
        val processor = configuredProcessor()
        val input = pcm(1_000, -1_000, 2_000, -2_000)

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(4, output.size)
        output.zip(listOf(1_000, -1_000, 2_000, -2_000)).forEach { (actual, expected) ->
            assertTrue(kotlin.math.abs(actual.toInt() - expected) <= 1)
        }
    }

    @Test
    fun preampChangesOutputLevelWithoutChangingChannelCount() {
        val processor = configuredProcessor()
        processor.updatePreampDb(6f)
        val frameCount = 12_000
        val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
            .order(ByteOrder.nativeOrder())
        repeat(frameCount) {
            input.putShort(4_000)
            input.putShort(-4_000)
        }
        input.flip()

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(frameCount * 2, output.size)
        assertTrue(output[output.lastIndex - 1].toInt() in 7_800..8_200)
        assertTrue(output.last().toInt() in -8_200..-7_800)
    }

    @Test
    fun livePreampChangeRampsInsteadOfJumpingOnFirstSample() {
        val processor = configuredProcessor()
        processor.updatePreampDb(6f)
        val frameCount = 12_000
        val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
            .order(ByteOrder.nativeOrder())
        repeat(frameCount * 2) { input.putShort(10_000) }
        input.flip()

        processor.queueInput(input)

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        val firstSample = output.short.toInt()
        var lastSample = firstSample
        while (output.remaining() >= 2) lastSample = output.short.toInt()

        // The first sample should remain close to the old 0 dB level, while
        // the end of this 250 ms buffer should be close to the new +6 dB level.
        assertTrue(firstSample in 10_000..10_050)
        assertTrue(lastSample in 19_800..20_000)
    }

    @Test
    fun pcm16PreampRampUsesIdenticalGainForBothStereoChannels() {
        val processor = configuredProcessor()
        processor.updatePreampDb(6f)
        val frameCount = 12_000
        val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
            .order(ByteOrder.nativeOrder())
        repeat(frameCount) {
            input.putShort(5_000)
            input.putShort(5_000)
        }
        input.flip()

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(frameCount * 2, output.size)
        for (frame in 0 until frameCount) {
            assertEquals(
                "Identical PCM16 inputs must retain identical stereo gain at frame $frame",
                output[frame * 2],
                output[frame * 2 + 1]
            )
        }
    }

    @Test
    fun floatPreampRampUsesIdenticalGainForBothStereoChannels() {
        val processor = ParametricEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()
        processor.updatePreampDb(6f)

        val input = ByteBuffer.allocateDirect(4 * 4 * 8)
            .order(ByteOrder.nativeOrder())
        repeat(8) {
            input.putFloat(0.1f)
            input.putFloat(0.2f)
        }
        input.flip()

        processor.queueInput(input)

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        repeat(8) {
            val left = output.float
            val right = output.float
            assertEquals("Stereo channels must share the same ramp gain", 2f, right / left, 0.00001f)
        }
    }

    @Test
    fun liveEqUpdateCrossfadesFromPreviousFilterStateWithoutBoundaryJump() {
        val processor = configuredProcessor()
        val frameCount = 256

        fun sineBlock(startFrame: Int): ByteBuffer {
            val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
                .order(ByteOrder.nativeOrder())
            repeat(frameCount) { offset ->
                val phase = 2.0 * Math.PI * 1_000.0 * (startFrame + offset) / 48_000.0
                val sample = (kotlin.math.sin(phase) * 8_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            return input
        }

        processor.queueInput(sineBlock(0))
        val beforeUpdate = readSamples(processor.getOutput())
        assertEquals(frameCount * 2, beforeUpdate.size)

        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = 12f, q = 1f)
        processor.queueInput(sineBlock(frameCount))
        val afterUpdate = readSamples(processor.getOutput())

        assertEquals(frameCount * 2, afterUpdate.size)
        val lastBefore = beforeUpdate.last().toInt()
        val firstAfter = afterUpdate.first().toInt()
        assertTrue(
            "EQ coefficient changes should not create a large block-boundary jump",
            kotlin.math.abs(firstAfter - lastBefore) < 2_000
        )
        assertTrue(afterUpdate.all { kotlin.math.abs(it.toInt()) <= 32_767 })
    }

    @Test
    fun disablingPreviouslyActiveBandReturnsToTransparentFlatResponse() {
        val processor = configuredProcessor()
        val frameCount = 256

        fun sineBlock(startFrame: Int): ByteBuffer {
            val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
                .order(ByteOrder.nativeOrder())
            repeat(frameCount) { offset ->
                val phase = 2.0 * Math.PI * 1_000.0 * (startFrame + offset) / 48_000.0
                val sample = (kotlin.math.sin(phase) * 5_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            return input
        }

        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = 9f, q = 1f)
        repeat(5) { block ->
            processor.queueInput(sineBlock(block * frameCount))
            processor.getOutput()
        }

        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = 0f, q = 1f)
        repeat(4) { block ->
            processor.queueInput(sineBlock((block + 5) * frameCount))
            processor.getOutput()
        }

        val input = sineBlock(frameCount * 9)
        val expected = readSamples(input.duplicate().order(ByteOrder.nativeOrder()))
        processor.queueInput(input)
        val actual = readSamples(processor.getOutput())

        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEachIndexed { index, (source, rendered) ->
            assertTrue(
                "A zero-gain band should become transparent after its crossfade (sample $index)",
                kotlin.math.abs(source.toInt() - rendered.toInt()) <= 1
            )
        }
    }

    @Test
    fun rapidEqChangesAreQueuedUntilCurrentCrossfadeFinishes() {
        val processor = configuredProcessor()
        val frameCount = 256

        fun sineBlock(startFrame: Int): ByteBuffer {
            val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
                .order(ByteOrder.nativeOrder())
            repeat(frameCount) { offset ->
                val phase = 2.0 * Math.PI * 1_000.0 * (startFrame + offset) / 48_000.0
                val sample = (kotlin.math.sin(phase) * 6_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            return input
        }

        fun processBlock(startFrame: Int): List<Short> {
            processor.queueInput(sineBlock(startFrame))
            return readSamples(processor.getOutput())
        }

        val first = processBlock(0)
        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = 9f, q = 1f)
        val second = processBlock(frameCount)

        // The first 20 ms transition is still active after this 5.3 ms block.
        processor.setBand(index = 33, frequencyHz = 2_000f, gainDb = -6f, q = 0.8f)
        val third = processBlock(frameCount * 2)
        val fourth = processBlock(frameCount * 3)
        val fifth = processBlock(frameCount * 4)
        // The first crossfade completes partway through block five. The queued
        // second curve must begin at the next audio-buffer boundary.
        val sixth = processBlock(frameCount * 5)

        assertEquals(frameCount * 2, first.size)
        assertEquals(frameCount * 2, second.size)
        assertEquals(frameCount * 2, third.size)
        assertEquals(frameCount * 2, fourth.size)
        assertEquals(frameCount * 2, fifth.size)
        assertEquals(frameCount * 2, sixth.size)

        val boundaryPairs = listOf(
            first.last() to second.first(),
            second.last() to third.first(),
            third.last() to fourth.first(),
            fourth.last() to fifth.first(),
            fifth.last() to sixth.first()
        )
        boundaryPairs.forEachIndexed { index, (before, after) ->
            assertTrue(
                "Rapid EQ updates must not cause a block-boundary discontinuity at $index",
                kotlin.math.abs(after.toInt() - before.toInt()) < 2_500
            )
        }
        assertTrue((second + third + fourth + fifth + sixth).all {
            kotlin.math.abs(it.toInt()) <= 32_767
        })
    }

    @Test
    fun compressorReducesSamplesAboveThreshold() {
        val processor = configuredProcessor().apply {
            limiterEnabled = false
            updateCompressor(thresholdDb = -18f, ratio = 2f, enabled = true)
        }
        val input = pcm(16_384, 16_384)

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(2, output.size)
        // 0.5 amplitude compressed from -6 dB toward the -18 dB threshold
        // at 2:1, yielding approximately 0.25 amplitude.
        assertTrue(output.all { it.toInt() in 8_100..8_300 })
    }

    @Test
    fun limiterKeepsPcmPeakAtOrBelowConfiguredCeiling() {
        val processor = configuredProcessor().apply {
            compressorEnabled = false
            updateLimiter(ceilingDb = -6f, enabled = true)
        }
        val input = pcm(29_491, -29_491) // approximately 0.9 full scale

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(2, output.size)
        assertTrue(output.all { kotlin.math.abs(it.toInt()) <= 16_425 })
        assertTrue(output.all { kotlin.math.abs(it.toInt()) >= 16_400 })
    }

    @Test
    fun limiterUsesSharedStereoGainAndPreservesChannelBalance() {
        val processor = configuredProcessor().apply {
            compressorEnabled = false
            updateLimiter(ceilingDb = -6f, enabled = true)
        }
        val input = pcm(29_491, 3_277) // 0.9 left, 0.1 right

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(2, output.size)
        assertTrue(output[0].toInt() in 16_400..16_425)
        assertTrue(output[1].toInt() in 1_820..1_850)
        val actualRatio = output[0].toDouble() / output[1].toDouble()
        assertEquals(9.0, actualRatio, 0.12)
    }

    @Test
    fun compressorUsesSharedStereoGainAndPreservesChannelBalance() {
        val processor = configuredProcessor().apply {
            limiterEnabled = false
            updateCompressor(thresholdDb = -18f, ratio = 2f, enabled = true)
        }
        val input = pcm(16_384, 3_277) // approximately 0.5 left, 0.1 right

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(2, output.size)
        val actualRatio = output[0].toDouble() / output[1].toDouble()
        assertEquals(5.0, actualRatio, 0.08)
    }

    @Test
    fun limiterCatchesTransientPeakAndReleasesGainReductionSmoothly() {
        val processor = configuredProcessor().apply {
            compressorEnabled = false
            updateLimiter(ceilingDb = -6f, enabled = true)
        }
        val frameCount = 2_400
        val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
            .order(ByteOrder.nativeOrder())
        input.putShort(29_491) // 0.9 transient
        input.putShort(29_491)
        repeat(frameCount - 1) {
            input.putShort(3_277) // steady 0.1 signal after the transient
            input.putShort(3_277)
        }
        input.flip()

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(frameCount * 2, output.size)
        val ceiling = 16_425
        for (frame in 0 until frameCount) {
            val left = output[frame * 2].toInt()
            val right = output[frame * 2 + 1].toInt()
            assertTrue("Transient limiter ceiling exceeded at frame $frame", kotlin.math.abs(left) <= ceiling)
            assertEquals("Linked limiter must preserve stereo equality", left, right)
        }
        assertTrue("Transient should be caught at the configured ceiling", output[0].toInt() in 16_400..16_425)
        assertTrue("Gain reduction should recover smoothly after the transient", output.last().toInt() > output[2].toInt())
        assertTrue("Release should recover toward the steady-state input", output.last().toInt() in 3_000..3_285)
    }

    @Test
    fun disabledLimiterDoesNotReuseStalePeakEnvelopeWhenReenabled() {
        val processor = configuredProcessor().apply {
            compressorEnabled = false
            updateLimiter(ceilingDb = -6f, enabled = true)
        }

        processor.queueInput(pcm(29_491, 29_491))
        processor.getOutput()

        processor.updateLimiter(ceilingDb = -6f, enabled = false)
        processor.queueInput(pcm(0, 0))
        processor.getOutput()

        processor.updateLimiter(ceilingDb = -6f, enabled = true)
        processor.queueInput(pcm(3_277, 3_277))
        val output = readSamples(processor.getOutput())

        assertEquals(2, output.size)
        assertTrue(
            "Re-enabled limiter should not attenuate quiet audio using a stale peak envelope",
            output.all { it.toInt() in 3_270..3_285 }
        )
    }

    @Test
    fun floatLimiterUsesSharedStereoGainAndRespectsCeiling() {
        val processor = ParametricEqAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            flush()
            compressorEnabled = false
            updateLimiter(ceilingDb = -6f, enabled = true)
        }
        val input = ByteBuffer.allocateDirect(2 * 4).order(ByteOrder.nativeOrder())
            .apply {
                putFloat(0.9f)
                putFloat(0.1f)
                flip()
            }

        processor.queueInput(input)

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        val left = output.float
        val right = output.float
        // -6 dBFS is approximately 0.5011872336 linear amplitude.
        assertTrue("Float limiter must cap the louder channel", left in 0.5010f..0.5014f)
        assertTrue("Float limiter must apply the same gain to the quieter channel", right in 0.0556f..0.0559f)
        assertEquals(9.0f, left / right, 0.02f)
    }

    @Test
    fun setBandsReplacesTheEntireCurveAndRejectsPartialOrNonFiniteInput() {
        val processor = configuredProcessor()
        val replacement = List(64) { index ->
            EqBandSettings(
                frequencyHz = 20f * Math.pow(1000.0, index / 63.0).toFloat(),
                gainDb = if (index == 32) 6f else 0f,
                q = 1.25f
            )
        }

        processor.setBands(replacement)

        assertEquals(replacement, (0 until 64).map(processor::bandSettings))
        val beforeInvalidUpdate = (0 until 64).map(processor::bandSettings)
        val invalid = replacement.toMutableList().apply {
            this[17] = this[17].copy(gainDb = Float.NaN)
        }
        kotlin.runCatching { processor.setBands(invalid) }
        assertEquals("Invalid bulk updates must not partially replace the active curve",
            beforeInvalidUpdate, (0 until 64).map(processor::bandSettings))
        kotlin.runCatching { processor.setBands(replacement.dropLast(1)) }
        assertEquals(beforeInvalidUpdate, (0 until 64).map(processor::bandSettings))
    }

    @Test
    fun bandValuesAreClampedToSafeSupportedRanges() {
        val processor = configuredProcessor()

        processor.setBand(0, 25_000f, 15f, 0.01f)

        val band = processor.bandSettings(0)
        assertEquals(23_520f, band.frequencyHz, 0.01f)
        assertEquals(12f, band.gainDb, 0.01f)
        assertEquals(0.1f, band.q, 0.001f)
    }

    private fun measureToneGainDb(
        processor: ParametricEqAudioProcessor,
        frequencyHz: Double
    ): Double {
        val frameCount = 9_600
        val input = ByteBuffer.allocateDirect(frameCount * 2 * 2)
            .order(ByteOrder.nativeOrder())
        val source = DoubleArray(frameCount)
        repeat(frameCount) { frame ->
            val sample = kotlin.math.sin(
                2.0 * Math.PI * frequencyHz * frame / 48_000.0
            ) * 5_000.0
            val pcmSample = sample.toInt().toShort()
            source[frame] = pcmSample.toDouble()
            input.putShort(pcmSample)
            input.putShort(pcmSample)
        }
        input.flip()

        processor.queueInput(input)
        val output = readSamples(processor.getOutput())
        assertEquals(frameCount * 2, output.size)

        // Ignore the initial filter settling and 20 ms coefficient crossfade.
        val start = frameCount - 4_800
        var inputEnergy = 0.0
        var outputEnergy = 0.0
        for (frame in start until frameCount) {
            inputEnergy += source[frame] * source[frame]
            val rendered = output[frame * 2].toDouble()
            outputEnergy += rendered * rendered
            assertEquals(
                "Identical stereo input must remain identical after EQ",
                output[frame * 2],
                output[frame * 2 + 1]
            )
        }
        val gain = kotlin.math.sqrt(outputEnergy / inputEnergy)
        return 20.0 * kotlin.math.log10(gain)
    }

    @Test
    fun parametricEqBoostsSelectedCenterFrequencyWithoutBoostingDistantBand() {
        val processor = configuredProcessor()
        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = 12f, q = 1f)

        val centerGainDb = measureToneGainDb(processor, 1_000.0)
        val distantGainDb = measureToneGainDb(processor, 8_000.0)

        assertTrue("A +12 dB peaking band should measurably boost its center", centerGainDb in 10.5..13.0)
        assertTrue("A distant frequency should remain close to unity gain", kotlin.math.abs(distantGainDb) < 1.0)
    }

    @Test
    fun parametricEqCutsSelectedCenterFrequency() {
        val processor = configuredProcessor()
        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = -12f, q = 1f)

        val centerGainDb = measureToneGainDb(processor, 1_000.0)

        assertTrue("A -12 dB peaking band should measurably cut its center", centerGainDb in -13.0..-10.5)
    }


    @Test
    fun rapidFrequencyGainAndQChangesEventuallyApplyNewestCurve() {
        val processor = configuredProcessor()
        val blockFrames = 256

        fun sineBlock(startFrame: Int): ByteBuffer {
            val input = ByteBuffer.allocateDirect(blockFrames * 2 * 2)
                .order(ByteOrder.nativeOrder())
            repeat(blockFrames) { offset ->
                val phase = 2.0 * Math.PI * 1_000.0 * (startFrame + offset) / 48_000.0
                val sample = (kotlin.math.sin(phase) * 4_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            return input
        }

        fun processBlock(startFrame: Int) {
            processor.queueInput(sineBlock(startFrame))
            val output = readSamples(processor.getOutput())
            assertEquals(blockFrames * 2, output.size)
            assertTrue(output.all { kotlin.math.abs(it.toInt()) <= 32_767 })
        }

        processBlock(0)
        processor.setBand(index = 32, frequencyHz = 1_000f, gainDb = 9f, q = 1f)
        processBlock(blockFrames)

        // Change all three parameters while the first 20 ms transition is active.
        processor.setBand(index = 32, frequencyHz = 1_500f, gainDb = -8f, q = 2.5f)
        for (block in 2..9) processBlock(block * blockFrames)

        val latest = processor.bandSettings(32)
        assertEquals(1_500f, latest.frequencyHz, 0.01f)
        assertEquals(-8f, latest.gainDb, 0.01f)
        assertEquals(2.5f, latest.q, 0.001f)

        // Once both queued transitions have completed, the newest curve must
        // produce the expected cut at its new center frequency.
        val measuredGainDb = measureToneGainDb(processor, 1_500.0)
        assertTrue(
            "The newest -8 dB curve should be active after queued transitions, got $measuredGainDb dB",
            measuredGainDb in -9.5..-6.5
        )
    }

    @Test
    fun nonFinitePublicControlsAreReplacedWithSafeDefaults() {
        val processor = configuredProcessor()
        val originalBand = processor.bandSettings(0)

        processor.setBand(
            index = 0,
            frequencyHz = Float.NaN,
            gainDb = Float.POSITIVE_INFINITY,
            q = Float.NEGATIVE_INFINITY
        )
        processor.preampDb = Float.NaN
        processor.compressorThresholdDb = Float.POSITIVE_INFINITY
        processor.compressorRatio = Float.NaN
        processor.limiterCeilingDb = Float.NEGATIVE_INFINITY

        val band = processor.bandSettings(0)
        assertEquals(originalBand.frequencyHz, band.frequencyHz, 0.001f)
        assertEquals(0f, band.gainDb, 0.001f)
        assertEquals(originalBand.q, band.q, 0.001f)
        assertEquals(0f, processor.preampDb, 0.001f)
        assertEquals(-18f, processor.compressorThresholdDb, 0.001f)
        assertEquals(2f, processor.compressorRatio, 0.001f)
        assertEquals(-1f, processor.limiterCeilingDb, 0.001f)
    }

    @Test
    fun floatPcmNonFiniteSamplesAreRenderedAsSilence() {
        val processor = ParametricEqAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            flush()
            compressorEnabled = false
            limiterEnabled = false
        }
        val input = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder()).apply {
            putFloat(Float.NaN)
            putFloat(Float.POSITIVE_INFINITY)
            putFloat(Float.NEGATIVE_INFINITY)
            putFloat(0.25f)
            flip()
        }

        processor.queueInput(input)

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(0f, output.float, 0f)
        assertEquals(0f, output.float, 0f)
        assertEquals(0f, output.float, 0f)
        assertEquals(0.25f, output.float, 0.0001f)
    }


    @Test
    fun cascadedEqualizerResponseIncludesOverlappingBands() {
        val processor = ParametricEqAudioProcessor()
        val bands = (0 until processor.bandCount).map { index ->
            processor.bandSettings(index).copy(
                frequencyHz = 1_000f,
                gainDb = if (index == 30 || index == 31) 6f else 0f,
                q = 1f
            )
        }
        processor.setBands(bands)

        val combinedPeak = processor.estimateMaximumEqBoostDb(48_000)

        assertTrue(
            "Two overlapping +6 dB peaking filters should produce approximately +12 dB",
            combinedPeak in 11.5f..12.5f
        )
    }

    @Test
    fun flatEqualizerHasNoEstimatedPositiveResponse() {
        val processor = ParametricEqAudioProcessor()
        assertEquals(0f, processor.estimateMaximumEqBoostDb(48_000), 0.0001f)
    }


    @Test
    fun disabledFloatDspPreservesFiniteSamplesAndSanitizesNonFiniteValues() {
        val processor = ParametricEqAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            flush()
            enabled = false
        }
        val input = ByteBuffer.allocateDirect(6 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .apply {
                putFloat(0.125f)
                putFloat(-0.25f)
                putFloat(Float.NaN)
                putFloat(Float.POSITIVE_INFINITY)
                putFloat(Float.NEGATIVE_INFINITY)
                putFloat(0.5f)
                flip()
            }

        processor.queueInput(input)

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(0.125f, output.float, 0f)
        assertEquals(-0.25f, output.float, 0f)
        assertEquals(0f, output.float, 0f)
        assertEquals(0f, output.float, 0f)
        assertEquals(0f, output.float, 0f)
        assertEquals(0.5f, output.float, 0f)
        assertEquals(0, output.remaining())
    }

    @Test
    fun activeFloatDspClampsFiniteSamplesToFullScale() {
        val processor = ParametricEqAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            flush()
            compressorEnabled = false
            limiterEnabled = false
            updatePreampDb(6f)
        }
        val frameCount = 2_048
        val input = ByteBuffer.allocateDirect(frameCount * 2 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .apply {
                repeat(frameCount) {
                    putFloat(0.9f)
                    putFloat(-0.9f)
                }
                flip()
            }

        processor.queueInput(input)

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        val samples = FloatArray(frameCount * 2) { output.float }
        assertTrue("Float DSP output must remain finite", samples.all(Float::isFinite))
        assertTrue("Positive float output must not exceed full scale", samples.all { it <= 1f })
        assertTrue("Negative float output must not exceed full scale", samples.all { it >= -1f })
        assertTrue("Positive output should reach the full-scale ceiling", samples[samples.lastIndex - 1] in 0.999f..1f)
        assertTrue("Negative output should reach the full-scale floor", samples.last() in -1f..-0.999f)
    }
    @Test
    fun replayGainIsAppliedBeforePreampAndSmoothed() {
        val processor = configuredProcessor().apply {
            compressorEnabled = false
            limiterEnabled = false
            setReplayGainGain(0.5f)
        }
        val frames = 12_000
        val input = ByteBuffer.allocateDirect(frames * 2 * 2).order(ByteOrder.nativeOrder())
        repeat(frames) { input.putShort(10_000); input.putShort(-10_000) }
        input.flip()
        processor.queueInput(input)
        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        val first = output.short.toInt()
        var last = first
        while (output.remaining() >= 2) last = output.short.toInt()
        assertTrue("ReplayGain should ramp smoothly from the previous gain", first in 9_900..10_050)
        assertTrue("ReplayGain target should be reached on both channels", kotlin.math.abs(last) in 4_950..5_050)
    }

}
