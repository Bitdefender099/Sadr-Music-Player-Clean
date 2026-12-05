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
class AmbientVisualizerAudioProcessorTest {
    @Test
    fun analyzesPostDspPcmWithoutChangingAnyAudioBytes() {
        val processor = AmbientVisualizerAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.setAnalysisEnabled(true)

        val input = ByteBuffer.allocateDirect(512 * 2 * 2).order(ByteOrder.nativeOrder())
        repeat(512) { frame ->
            val sample = (sin(2.0 * PI * 120.0 * frame / 48_000.0) * 12_000.0).toInt().toShort()
            input.putShort(sample)
            input.putShort(sample)
        }
        input.flip()
        val expected = input.duplicate().order(ByteOrder.nativeOrder()).let { buffer ->
            buildList { while (buffer.remaining() >= 2) add(buffer.short) }
        }

        processor.queueInput(input)
        val output = processor.getOutput()
        val actual = output.duplicate().order(ByteOrder.nativeOrder()).let { buffer ->
            buildList { while (buffer.remaining() >= 2) add(buffer.short) }
        }

        assertEquals("Visualizer must be bit-transparent to the audio path", expected, actual)
        assertTrue("A real low-frequency signal should produce visible energy", processor.snapshot().maxOrNull()!! > 0.2f)
    }

    @Test
    fun handlesEndOfStreamAndFlushLifecycle() {
        val processor = AmbientVisualizerAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.queueEndOfStream()
        assertTrue(processor.isEnded())
        processor.flush()
        assertTrue(processor.snapshot().all { it == 0f })
    }

    @Test
    fun fftIsSkippedWhenVisualizerIsClosedAndReopensWithFreshAudio() {
        val processor = AmbientVisualizerAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        fun renderTone() : List<Short> {
            val input = ByteBuffer.allocateDirect(512 * 2 * 2).order(ByteOrder.nativeOrder())
            repeat(512) { frame ->
                val sample = (sin(2.0 * PI * 120.0 * frame / 48_000.0) * 12_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.getOutput().order(ByteOrder.nativeOrder())
            return buildList { while (output.remaining() >= 2) add(output.short) }
        }

        val closedOutput = renderTone()
        assertTrue("Closed visualizer must not spend time publishing FFT data", processor.snapshot().all { it == 0f })
        assertEquals(1_024, closedOutput.size)

        processor.setAnalysisEnabled(true)
        val openOutput = renderTone()
        assertTrue("Opening visualizer must analyze fresh incoming audio", processor.snapshot().maxOrNull()!! > 0.2f)
        assertEquals(closedOutput, openOutput)

        processor.setAnalysisEnabled(false)
        assertTrue("Closing visualizer clears stale display levels", processor.snapshot().all { it == 0f })
        assertEquals(1_024, renderTone().size)
        assertTrue("Closed visualizer remains analysis-free", processor.snapshot().all { it == 0f })
    }


    @Test
    fun rapidCloseAndReopenDiscardsPartialFftFrameEvenWithoutAnInterveningBuffer() {
        val processor = AmbientVisualizerAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.setAnalysisEnabled(true)

        fun renderFrames(count: Int) {
            val input = ByteBuffer.allocateDirect(count * 2 * 2).order(ByteOrder.nativeOrder())
            repeat(count) { frame ->
                val sample = (sin(2.0 * PI * 120.0 * frame / 48_000.0) * 12_000.0).toInt().toShort()
                input.putShort(sample)
                input.putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.getOutput()
            assertEquals(count * 2, output.remaining() / 2)
        }

        renderFrames(256)
        processor.setAnalysisEnabled(false)
        processor.setAnalysisEnabled(true)
        renderFrames(256)
        assertTrue(
            "A partial frame from before the close/reopen cycle must not be completed with new audio",
            processor.snapshot().all { it == 0f }
        )

        renderFrames(512)
        assertTrue("A complete fresh frame should be analyzed", processor.snapshot().maxOrNull()!! > 0.2f)
    }

}
