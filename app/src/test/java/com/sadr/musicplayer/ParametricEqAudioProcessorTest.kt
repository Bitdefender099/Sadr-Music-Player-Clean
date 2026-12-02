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
            input.putShort(10_000)
            input.putShort(20_000)
        }
        input.flip()

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(frameCount * 2, output.size)
        for (frame in 0 until frameCount) {
            val left = output[frame * 2].toInt()
            val right = output[frame * 2 + 1].toInt()
            assertTrue(
                "PCM16 channels must share the same gain at frame $frame",
                kotlin.math.abs(right - left * 2) <= 1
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
    fun bandValuesAreClampedToSafeSupportedRanges() {
        val processor = configuredProcessor()

        processor.setBand(0, 25_000f, 15f, 0.01f)

        val band = processor.bandSettings(0)
        assertEquals(23_520f, band.frequencyHz, 0.01f)
        assertEquals(12f, band.gainDb, 0.01f)
        assertEquals(0.1f, band.q, 0.001f)
    }
}
