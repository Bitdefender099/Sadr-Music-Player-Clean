package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class DlnaPcmTapAudioProcessorTest {

    private fun configuredTap(encoding: Int = C.ENCODING_PCM_16BIT): DlnaPcmTapAudioProcessor {
        return DlnaPcmTapAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, encoding))
            flush()
            streamingEnabled = true
        }
    }

    @Test
    fun pcm16IsCopiedToNetworkPacketAsLittleEndian() {
        val tap = configuredTap()
        val input = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder())
            .putShort(1_000).putShort((-1_000).toShort())
            .putShort(2_000).putShort((-2_000).toShort())
            .putShort(3_000).putShort((-3_000).toShort())
            .apply { flip() }

        tap.queueInput(input)

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        val networkPcm = ByteBuffer.wrap(packet!!).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1_000.toShort(), networkPcm.short)
        assertEquals((-1_000).toShort(), networkPcm.short)
        assertEquals(2_000.toShort(), networkPcm.short)
        assertEquals((-2_000).toShort(), networkPcm.short)
        assertEquals(0, networkPcm.remaining())
        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2), tap.currentFormat())
    }

    @Test
    fun floatPcmIsConvertedToSigned16BitForNetwork() {
        val tap = configuredTap(C.ENCODING_PCM_FLOAT)
        val input = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder())
            .putFloat(0.5f).putFloat(-0.5f)
            .putFloat(0.25f).putFloat(-0.25f)
            .apply { flip() }

        tap.queueInput(input)

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        val networkPcm = ByteBuffer.wrap(packet!!).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(kotlin.math.abs(networkPcm.short.toInt() - 16_384) <= 1)
        assertTrue(kotlin.math.abs(networkPcm.short.toInt() + 16_384) <= 1)
    }

    @Test
    fun restartingDlnaStreamResetsResamplerOnNextAudioBuffer() {
        val tap = configuredTap()

        fun input(first: Short, second: Short) = ByteBuffer.allocateDirect(8)
            .order(ByteOrder.nativeOrder())
            .putShort(first).putShort(first)
            .putShort(second).putShort(second)
            .apply { flip() }

        tap.queueInput(input(1_000, 2_000))
        val firstPacket = ByteBuffer.wrap(tap.takePacket(0)!!).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1_000.toShort(), firstPacket.short)
        assertEquals(1_000.toShort(), firstPacket.short)

        // Simulate UI/lifecycle control toggling the network stream off and on.
        // The resampler must reset when the audio thread next processes a buffer.
        tap.streamingEnabled = false
        tap.streamingEnabled = true
        tap.queueInput(input(7_000, 8_000))

        val restartedPacket = ByteBuffer.wrap(tap.takePacket(0)!!).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(7_000.toShort(), restartedPacket.short)
        assertEquals(7_000.toShort(), restartedPacket.short)
    }

    @Test
    fun localAudioPassesThroughWhenDlnaTapIsDisabled() {
        val tap = configuredTap()
        tap.streamingEnabled = false
        val input = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            .putShort(3_000).putShort((-3_000).toShort())
            .apply { flip() }

        tap.queueInput(input)

        val output = tap.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(3_000.toShort(), output.short)
        assertEquals((-3_000).toShort(), output.short)
        assertTrue(tap.takePacket(0) == null)
    }
    @Test
    fun fullNetworkQueueFailsDlnaWithoutBlockingOrDroppingLocalPcm() {
        val tap = DlnaPcmTapAudioProcessor(queueCapacity = 1).apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
            streamingEnabled = true
        }

        fun input(left: Short, right: Short) = ByteBuffer.allocateDirect(8)
            .order(ByteOrder.nativeOrder())
            .putShort(left).putShort(right)
            .putShort(left).putShort(right)
            .apply { flip() }

        tap.queueInput(input(1_000, -1_000))
        val firstLocal = tap.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(1_000.toShort(), firstLocal.short)
        assertEquals((-1_000).toShort(), firstLocal.short)

        // The queue is intentionally not drained. This second packet must not
        // wait for a network consumer, and local PCM must still pass through.
        tap.queueInput(input(2_000, -2_000))
        val secondLocal = tap.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(2_000.toShort(), secondLocal.short)
        assertEquals((-2_000).toShort(), secondLocal.short)

        assertTrue(tap.hasOverflowed())
        assertFalse(tap.streamingEnabled)
        assertTrue(tap.isStreamEnded())
        assertFalse(tap.isEnded())
    }

    @Test
    fun overflowDisablesRemoteTapAndSubsequentPcmStillPassesLocally() {
        val tap = DlnaPcmTapAudioProcessor(queueCapacity = 1).apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
            streamingEnabled = true
        }
        fun input(value: Short) = ByteBuffer.allocateDirect(8)
            .order(ByteOrder.nativeOrder())
            .putShort(value).putShort(value)
            .putShort(value).putShort(value)
            .apply { flip() }

        tap.queueInput(input(1_000))
        tap.getOutput()
        tap.queueInput(input(2_000))
        tap.getOutput()

        assertTrue(tap.hasOverflowed())
        assertFalse(tap.streamingEnabled)

        tap.queueInput(input(3_000))
        val local = tap.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(3_000.toShort(), local.short)
        assertEquals(3_000.toShort(), local.short)
        assertTrue("No further remote packets should be queued after overflow", tap.takePacket(0) == null)
    }



    @Test
    fun endOfStreamQueuesTheFinalResampledPcmFrame() {
        val tap = configuredTap()
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
            .putShort(1_000).putShort((-1_000).toShort())
            .putShort(2_000).putShort((-2_000).toShort())
            .apply { flip() }

        tap.queueInput(input)
        val body = tap.takePacket(0)
        assertNotNull(body)
        assertEquals(4, body!!.size)

        tap.queueEndOfStream()
        val tail = tap.takePacket(0)
        assertNotNull(tail)
        assertEquals(4, tail!!.size)
        assertTrue(tap.isStreamEnded())
        assertTrue(tap.isEnded())
    }

    @Test
    fun decoderRateTransitionPreservesOldFirTailInFixed48kDlnaStream() {
        val tap = configuredTap()
        fun constantFrames(frameCount: Int, sampleRate: Int, value: Short): ByteBuffer {
            val buffer = ByteBuffer.allocateDirect(frameCount * 4).order(ByteOrder.nativeOrder())
            repeat(frameCount) { buffer.putShort(value).putShort(value) }
            buffer.flip()
            tap.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
            return buffer
        }

        tap.queueInput(constantFrames(441, 44_100, 1_000))
        tap.queueInput(constantFrames(480, 48_000, 2_000))
        tap.queueEndOfStream()

        var totalFrames = 0
        while (true) {
            val packet = tap.takePacket(0) ?: break
            assertEquals(0, packet.size % 4)
            totalFrames += packet.size / 4
        }
        assertEquals(960, totalFrames)
        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2), tap.currentFormat())
    }

    @Test
    fun sourceSampleRateChangeKeepsFixedNetworkWavFormat() {
        val tap = configuredTap()
        tap.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))

        assertFalse(tap.hasOverflowed())
        assertTrue(tap.streamingEnabled)
        assertEquals(
            DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2),
            tap.currentFormat()
        )

        val input = ByteBuffer.allocateDirect(441 * 4).order(ByteOrder.nativeOrder())
        repeat(441) { input.putShort(4_000).putShort((-4_000).toShort()) }
        input.flip()
        tap.queueInput(input)

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        assertEquals(0, packet!!.size % 4)
        assertTrue(packet.isNotEmpty())
    }

}
