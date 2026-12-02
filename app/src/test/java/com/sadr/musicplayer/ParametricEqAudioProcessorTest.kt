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
        val input = pcm(4_000, -4_000, 2_000, -2_000)

        processor.queueInput(input)

        val output = readSamples(processor.getOutput())
        assertEquals(4, output.size)
        assertTrue(output[0].toInt() in 7_800..8_200)
        assertTrue(output[1].toInt() in -8_200..-7_800)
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
