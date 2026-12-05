package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class ParametricEqPlaybackResetTest {
    private fun configuredProcessor(): ParametricEqAudioProcessor =
        ParametricEqAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            setBand(32, 1_000f, 6f, 1f)
            flush()
        }

    private fun stereoTone(frameCount: Int, amplitude: Float, frequencyHz: Double): ByteBuffer {
        val input = ByteBuffer.allocateDirect(frameCount * 2 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        repeat(frameCount) { frame ->
            val sample = (sin(2.0 * PI * frequencyHz * frame / 48_000.0) * amplitude).toFloat()
            input.putFloat(sample)
            input.putFloat(sample)
        }
        input.flip()
        return input
    }

    private fun render(processor: ParametricEqAudioProcessor, input: ByteBuffer): FloatArray {
        processor.queueInput(input)
        val output = processor.output.duplicate().order(ByteOrder.nativeOrder())
        val samples = FloatArray(output.remaining() / Float.SIZE_BYTES) { output.float }
        return samples
    }

    @Test
    fun flushResetsFilterAndDynamicsHistoryForTheNextPlaybackSegment() {
        val reused = configuredProcessor()

        // Prime the biquad history and limiter envelope with a hot signal.
        val primingOutput = render(reused, stereoTone(4_096, 1.8f, 1_000.0))
        assertTrue(primingOutput.all { it.isFinite() })
        assertTrue(primingOutput.maxOf { kotlin.math.abs(it) } <=
            Math.pow(10.0, -1.0 / 20.0).toFloat() + 0.0001f)

        // A new playback segment must start from the same DSP state as a fresh processor.
        reused.flush()
        val fresh = configuredProcessor()
        val nextSegment = stereoTone(2_048, 0.12f, 1_000.0)
        val reusedOutput = render(reused, nextSegment)
        val freshOutput = render(fresh, stereoTone(2_048, 0.12f, 1_000.0))

        assertEquals(freshOutput.size, reusedOutput.size)
        reusedOutput.indices.forEach { index ->
            assertTrue(
                "Flush leaked previous-track DSP history at sample $index: " +
                    "reused=${reusedOutput[index]}, fresh=${freshOutput[index]}",
                kotlin.math.abs(reusedOutput[index] - freshOutput[index]) <= 0.000001f
            )
        }
    }

    @Test
    fun bypassIntervalClearsFilterAndDynamicsHistoryBeforeDspIsReenabled() {
        val reused = configuredProcessor()
        val priming = render(reused, stereoTone(4_096, 1.8f, 1_000.0))
        assertTrue(priming.all { it.isFinite() })

        reused.enabled = false
        render(reused, stereoTone(128, 0f, 1_000.0))
        reused.enabled = true

        val fresh = configuredProcessor()
        val reusedOutput = render(reused, stereoTone(2_048, 0.12f, 1_000.0))
        val freshOutput = render(fresh, stereoTone(2_048, 0.12f, 1_000.0))

        assertEquals(freshOutput.size, reusedOutput.size)
        reusedOutput.indices.forEach { index ->
            assertTrue(
                "Re-enabling DSP leaked pre-bypass state at sample $index: " +
                    "reused=${reusedOutput[index]}, fresh=${freshOutput[index]}",
                kotlin.math.abs(reusedOutput[index] - freshOutput[index]) <= 0.000001f
            )
        }
    }
}
