@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicEqAudioProcessorTest {
    @Test
    fun exposesExactly64LogarithmicIndependentlyAdjustableBands() {
        val processor = GraphicEqAudioProcessor()
        assertEquals(64, processor.bandCount)
        val frequencies = (0 until 64).map(processor::bandFrequencyHz)
        assertTrue(frequencies.first() in 19.9f..20.1f)
        assertTrue(frequencies.last() in 19_900f..20_100f)
        assertTrue(frequencies.zipWithNext().all { (a, b) -> b > a })

        for (index in 0 until 64) {
            processor.setGain(index, 6f)
            assertEquals(6f, processor.bandGainDb(index), 0.0001f)
            processor.setGain(index, 0f)
        }
        assertTrue(processor.allGainsDb().all { it == 0f })
    }

    @Test
    fun eachGraphicBandHasItsOwnMeasurableFrequencyResponse() {
        val processor = GraphicEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        for (index in 0 until 64) {
            processor.setGain(index, 6f)
            val center = processor.bandFrequencyHz(index)
            assertTrue(
                "Band \${index + 1} at \${center} Hz must affect its own center frequency",
                processor.frequencyResponseDb(center) > 5.5f
            )
            processor.setGain(index, 0f)
        }
        assertTrue(abs(processor.frequencyResponseDb(1_000f)) < 0.01f)
    }

    @Test
    fun promotesPcm16ToFloatSoBoostDoesNotClipBeforeTheDownstreamLimiter() {
        val processor = GraphicEqAudioProcessor()
        val outputFormat = processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        assertEquals(C.ENCODING_PCM_FLOAT, outputFormat.encoding)
        val index = (0 until 64).minBy { abs(processor.bandFrequencyHz(it) - 1_000f) }
        val frequency = processor.bandFrequencyHz(index)
        processor.enabled = true
        processor.setGain(index, 12f)

        val frames = 16_384
        val input = ByteBuffer.allocateDirect(frames * 2 * Short.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        repeat(frames) { frame ->
            val sample = (sin(2.0 * PI * frequency * frame / 48_000.0) * 0.72 * 32767.0)
                .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            input.putShort(sample)
            input.putShort(sample)
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.getOutput().duplicate().order(ByteOrder.nativeOrder())
        var peak = 0f
        while (output.remaining() >= Float.SIZE_BYTES) peak = maxOf(peak, kotlin.math.abs(output.float))
        assertTrue("Boosted float PCM must retain headroom above 1.0 until the limiter stage", peak > 1f)
    }

    @Test
    fun enabledGraphicBandChangesRealPcmAudioAndBypassRestoresIt() {
        val processor = GraphicEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        val index = (0 until 64).minBy { abs(processor.bandFrequencyHz(it) - 1_000f) }
        val frequency = processor.bandFrequencyHz(index)
        processor.enabled = true
        processor.setGain(index, 6f)

        fun render(): Double {
            val frames = 16_384
            val input = ByteBuffer.allocateDirect(frames * 2 * Float.SIZE_BYTES)
                .order(ByteOrder.nativeOrder())
            repeat(frames) { frame ->
                val sample = sin(2.0 * PI * frequency * frame / 48_000.0).toFloat() * 0.1f
                input.putFloat(sample)
                input.putFloat(sample)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.getOutput().duplicate().order(ByteOrder.nativeOrder())
            var sum = 0.0
            var count = 0
            while (output.remaining() >= Float.SIZE_BYTES) {
                val value = output.float.toDouble()
                sum += value * value
                count++
            }
            return kotlin.math.sqrt(sum / count)
        }

        val boostedRms = render()
        processor.enabled = false
        val bypassRms = render()
        assertTrue("The active graphic band must measurably change the PCM output", boostedRms > bypassRms * 1.45)
    }
}
