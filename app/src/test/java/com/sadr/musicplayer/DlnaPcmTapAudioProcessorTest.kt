package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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
    fun generationPinnedTapReaderCannotReadPcmAfterTrackBoundary() {
        val tap = configuredTap()
        val oldGeneration = tap.currentPacketGeneration()
        tap.discardQueuedPackets()
        val nextGeneration = tap.currentPacketGeneration()
        assertTrue("A track boundary must advance the packet generation", nextGeneration > oldGeneration)

        val input = ByteBuffer.allocateDirect(64 * 4).order(ByteOrder.nativeOrder())
        repeat(64) { input.putShort(2_000).putShort(2_000) }
        input.flip()
        tap.queueInput(input)
        tap.getOutput()

        assertEquals(
            DlnaTrackPcmReadResult.GenerationChanged,
            tap.takePacketForGeneration(oldGeneration, 0)
        )
        val nextTrackPacket = tap.takePacketForGeneration(nextGeneration, 0)
        assertTrue(nextTrackPacket is DlnaTrackPcmReadResult.Packet)
    }

    @Test
    fun pcm16IsConvertedToNetworkLittleEndianAfterFirLatency() {
        val tap = configuredTap()
        val input = ByteBuffer.allocateDirect(64 * 4).order(ByteOrder.nativeOrder())
        repeat(64) { input.putShort(1_000).putShort((-1_000).toShort()) }
        input.flip()

        tap.queueInput(input)

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        val networkPcm = ByteBuffer.wrap(packet!!).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(kotlin.math.abs(networkPcm.short.toInt() - 1_000) <= 1)
        assertTrue(kotlin.math.abs(networkPcm.short.toInt() + 1_000) <= 1)
        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2), tap.currentFormat())
    }

    @Test
    fun floatPcmIsConvertedToSigned16BitForNetwork() {
        val tap = configuredTap(C.ENCODING_PCM_FLOAT)
        val input = ByteBuffer.allocateDirect(64 * 8).order(ByteOrder.nativeOrder())
        repeat(64) { input.putFloat(0.5f).putFloat(-0.5f) }
        input.flip()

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

        fun input(value: Short) = ByteBuffer.allocateDirect(64 * 4)
            .order(ByteOrder.nativeOrder())
            .apply { repeat(64) { putShort(value).putShort(value) } }
            .apply { flip() }

        tap.queueInput(input(1_000))
        val firstPacket = ByteBuffer.wrap(tap.takePacket(0)!!).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(kotlin.math.abs(firstPacket.short.toInt() - 1_000) <= 1)
        assertTrue(kotlin.math.abs(firstPacket.short.toInt() - 1_000) <= 1)

        tap.streamingEnabled = false
        tap.streamingEnabled = true
        tap.queueInput(input(7_000))

        val restartedPacket = ByteBuffer.wrap(tap.takePacket(0)!!).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(kotlin.math.abs(restartedPacket.short.toInt() - 7_000) <= 1)
        assertTrue(kotlin.math.abs(restartedPacket.short.toInt() - 7_000) <= 1)
    }

    @Test
    fun discardingQueuedPacketsAtSeekResetsFirHistoryForNewPosition() {
        val tap = configuredTap()

        fun input(value: Short) = ByteBuffer.allocateDirect(64 * 4)
            .order(ByteOrder.nativeOrder())
            .apply { repeat(64) { putShort(value).putShort(value) } }
            .apply { flip() }

        tap.queueInput(input(1_000))
        tap.getOutput()
        assertNotNull(tap.takePacket(0))

        tap.discardQueuedPackets()
        assertFalse("A seek reopens the current live stream segment", tap.isStreamEnded())
        tap.queueInput(input(7_000))
        tap.getOutput()

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        val pcm = ByteBuffer.wrap(packet!!).order(ByteOrder.LITTLE_ENDIAN)
        repeat(12) {
            assertEquals(
                "No samples from before the seek may remain in FIR history",
                true,
                kotlin.math.abs(pcm.short.toInt() - 7_000) <= 1
            )
            assertTrue(kotlin.math.abs(pcm.short.toInt() - 7_000) <= 1)
        }
        assertTrue("The discarded pre-seek queue must remain empty", tap.takePacket(0) == null)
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
    fun malformedPartialPcmFrameIsPreservedLocallyWhenDlnaIsDisabled() {
        val tap = configuredTap().apply { streamingEnabled = false }
        val bytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        val input = ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { flip() }

        tap.queueInput(input)

        val output = tap.getOutput()
        val actual = ByteArray(output.remaining()).also(output::get)
        assertTrue("Local pass-through must not silently discard trailing bytes", bytes.contentEquals(actual))
    }

    @Test
    fun malformedPartialPcmFrameFailsOnlyDlnaAndPreservesLocalBytes() {
        val tap = configuredTap()
        val bytes = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55)
        val input = ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { flip() }

        tap.queueInput(input)

        val output = tap.getOutput()
        val actual = ByteArray(output.remaining()).also(output::get)
        assertTrue("All original bytes must remain available to local playback", bytes.contentEquals(actual))
        assertTrue("Malformed frame alignment must fail the network stream", tap.hasOverflowed())
        assertFalse(tap.streamingEnabled)
        assertTrue(tap.isStreamEnded())
        assertTrue(tap.takePacket(0) == null)
    }

    @Test
    fun preGetBufferKeepsNewestPcmUntilRendererAttachesThenFailsOnRealBackpressure() {
        val tap = DlnaPcmTapAudioProcessor(queueCapacity = 1).apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
            streamingEnabled = true
        }
        fun input(value: Short) = ByteBuffer.allocateDirect(64 * 4)
            .order(ByteOrder.nativeOrder())
            .apply { repeat(64) { putShort(value).putShort(value) } }
            .apply { flip() }

        tap.queueInput(input(1_000))
        tap.getOutput()
        tap.queueInput(input(2_000))
        tap.getOutput()

        assertFalse("Pre-GET buffering must not fail while the renderer is setting up", tap.hasOverflowed())
        assertTrue(tap.streamingEnabled)
        assertNotNull("The newest pre-GET PCM must remain available", tap.takePacket(0))

        tap.queueInput(input(3_000))
        tap.getOutput()
        tap.queueInput(input(4_000))
        tap.getOutput()

        assertTrue("A full queue after the reader attaches is real backpressure", tap.hasOverflowed())
        assertFalse(tap.streamingEnabled)
    }

    @Test
    fun defaultQueueRetainsObservedSizeBurstWithoutPrematureDlnaFailure() {
        val tap = configuredTap()
        fun inputBlock(): ByteBuffer = ByteBuffer.allocateDirect(2_048 * 4)
            .order(ByteOrder.nativeOrder())
            .apply { repeat(2_048) { putShort(1_000).putShort((-1_000).toShort()) } }
            .apply { flip() }

        // The reported Android receiver fell behind by about 213 packets before
        // the old 192-packet queue failed. Keep a larger burst without a reader.
        repeat(300) {
            tap.queueInput(inputBlock())
            tap.getOutput().apply { position(limit()) }
        }

        assertFalse("A 300-packet startup/network burst must fit the 512-packet default queue", tap.hasOverflowed())
        assertTrue(tap.diagnosticSummary().contains("queueDepth=300/512"))
    }

    @Test
    fun fullNetworkQueueFailsDlnaWithoutBlockingOrDroppingLocalPcm() {
        val tap = DlnaPcmTapAudioProcessor(queueCapacity = 1).apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
            streamingEnabled = true
        }

        fun input(left: Short, right: Short) = ByteBuffer.allocateDirect(64 * 4)
            .order(ByteOrder.nativeOrder())
            .apply { repeat(64) { putShort(left).putShort(right) } }
            .apply { flip() }

        tap.queueInput(input(1_000, (-1_000).toShort()))
        val firstLocal = tap.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(1_000.toShort(), firstLocal.short)
        assertEquals((-1_000).toShort(), firstLocal.short)
        assertNotNull("Attach the simulated renderer before testing backpressure", tap.takePacket(0))

        tap.queueInput(input(2_000, (-2_000).toShort()))
        val secondLocal = tap.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(2_000.toShort(), secondLocal.short)
        assertEquals((-2_000).toShort(), secondLocal.short)
        tap.queueInput(input(3_000, (-3_000).toShort()))
        tap.getOutput()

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
        fun input(value: Short) = ByteBuffer.allocateDirect(64 * 4)
            .order(ByteOrder.nativeOrder())
            .apply { repeat(64) { putShort(value).putShort(value) } }
            .apply { flip() }

        tap.queueInput(input(1_000))
        tap.getOutput()
        assertNotNull("Attach the simulated renderer before testing backpressure", tap.takePacket(0))
        tap.queueInput(input(2_000))
        tap.getOutput()
        tap.queueInput(input(3_000))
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
        val input = ByteBuffer.allocateDirect(64 * 4).order(ByteOrder.nativeOrder())
        repeat(64) { input.putShort(1_000).putShort((-1_000).toShort()) }
        input.flip()

        tap.queueInput(input)
        // Consume the local playback buffer before asserting Media3 end-of-stream.
        tap.getOutput()
        val body = tap.takePacket(0)
        assertNotNull(body)
        assertEquals(48 * 4, body!!.size)

        tap.queueEndOfStream()
        val tail = tap.takePacket(0)
        assertNotNull(tail)
        assertEquals(16 * 4, tail!!.size)
        assertTrue(tap.isStreamEnded())
        assertTrue(tap.isEnded())
    }

    @Test
    fun reusableStereoScratchIgnoresSamplesBeyondCurrentDecoderBuffer() {
        val tap = configuredTap()

        fun input(frameCount: Int, value: Short) =
            ByteBuffer.allocateDirect(frameCount * 4)
                .order(ByteOrder.nativeOrder())
                .apply { repeat(frameCount) { putShort(value).putShort(value) } }
                .apply { flip() }

        tap.queueInput(input(256, 1_000))
        tap.getOutput()
        tap.queueInput(input(64, 3_000))
        tap.getOutput()
        tap.queueEndOfStream()

        var totalFrames = 0
        while (true) {
            val packet = tap.takePacket(0) ?: break
            assertEquals(0, packet.size % 4)
            totalFrames += packet.size / 4
        }
        assertEquals(320, totalFrames)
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
    fun chunkedDlnaConversionMatchesSinglePassFirOutputExactly() {
        val frameCount = 12_000
        val input = ByteBuffer.allocateDirect(frameCount * 4).order(ByteOrder.nativeOrder())
        val floatInput = FloatArray(frameCount * 2)
        repeat(frameCount) { frame ->
            val sample = (kotlin.math.sin(frame * 2.0 * Math.PI * 997.0 / 48_000.0) * 16_000.0)
                .toInt().toShort()
            input.putShort(sample).putShort(sample)
            floatInput[frame * 2] = sample.toFloat() / 32_768f
            floatInput[frame * 2 + 1] = sample.toFloat() / 32_768f
        }
        input.flip()

        val expectedResampler = DlnaPcmResampler()
        val expected = expectedResampler.process(floatInput, 48_000) + expectedResampler.finish()

        val tap = configuredTap()
        tap.queueInput(input)
        tap.getOutput()
        tap.queueEndOfStream()

        val packets = ArrayList<ByteArray>()
        while (true) {
            val packet = tap.takePacket(0) ?: break
            packets.add(packet)
        }
        val actual = ByteArray(packets.sumOf { it.size })
        var offset = 0
        for (packet in packets) {
            packet.copyInto(actual, offset)
            offset += packet.size
        }

        assertTrue(
            "Chunk boundaries must not change the final resampled PCM stream",
            expected.contentEquals(actual)
        )
    }

    @Test
    fun largeDecoderBuffersAreSplitIntoBoundedFrameAlignedNetworkPackets() {
        val tap = configuredTap()
        // Larger than several scratch chunks to exercise bounded conversion.
        val frameCount = 100_000
        val input = ByteBuffer.allocateDirect(frameCount * 4).order(ByteOrder.nativeOrder())
        repeat(frameCount) { input.putShort(1_200).putShort((-1_200).toShort()) }
        input.flip()
        val expectedLocalPcm = input.duplicate()

        tap.queueInput(input)
        val localOutput = tap.getOutput()
        assertEquals("DLNA chunking must not change local PCM byte count", frameCount * 4, localOutput.remaining())
        while (expectedLocalPcm.hasRemaining()) {
            assertEquals(
                "The local playback tap must preserve every original PCM byte",
                expectedLocalPcm.get(),
                localOutput.get()
            )
        }
        tap.queueEndOfStream()

        var totalBytes = 0
        var packetCount = 0
        while (true) {
            val packet = tap.takePacket(0) ?: break
            assertTrue("Packet must stay within the configured maximum", packet.size <= 16 * 1024)
            assertEquals("Packet must preserve complete stereo PCM16 frames", 0, packet.size % 4)
            totalBytes += packet.size
            packetCount++
        }
        assertEquals(frameCount * 4, totalBytes)
        assertTrue("Large decoder buffer should be split into several packets", packetCount > 1)
        assertFalse(tap.hasOverflowed())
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

    @Test
    fun multichannelPcmFailsOnlyDlnaAndPreservesLocalBytes() {
        val tap = DlnaPcmTapAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT))
            flush()
            streamingEnabled = true
        }
        val input = ByteBuffer.allocateDirect(4 * 6 * 2).order(ByteOrder.nativeOrder())
        repeat(24) { input.putShort((it * 100).toShort()) }
        input.flip()
        val expected = input.duplicate()

        tap.queueInput(input)

        val output = tap.getOutput()
        assertEquals(expected.remaining(), output.remaining())
        while (expected.hasRemaining()) assertEquals(expected.get(), output.get())
        assertTrue("Unknown multichannel layouts must fail only the network tap", tap.hasOverflowed())
        assertFalse(tap.streamingEnabled)
        assertTrue(tap.isStreamEnded())
        assertTrue(tap.takePacket(0) == null)
    }

    @Test
    fun nonFiniteFloatSamplesAreSilencedInDlnaPcm() {
        val tap = configuredTap(C.ENCODING_PCM_FLOAT)
        val input = ByteBuffer.allocateDirect(64 * 8).order(ByteOrder.nativeOrder())
        repeat(64) {
            input.putFloat(Float.NaN).putFloat(Float.POSITIVE_INFINITY)
        }
        input.flip()

        tap.queueInput(input)

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        val pcm = ByteBuffer.wrap(packet!!).order(ByteOrder.LITTLE_ENDIAN)
        while (pcm.hasRemaining()) assertEquals(0.toShort(), pcm.short)
        assertFalse(tap.hasOverflowed())
    }

    @Test
    fun finiteFloatSamplesAreClampedBeforeDlnaPcmConversion() {
        val tap = configuredTap(C.ENCODING_PCM_FLOAT)
        val input = ByteBuffer.allocateDirect(64 * 8).order(ByteOrder.nativeOrder())
        repeat(64) {
            input.putFloat(1.5f).putFloat(-1.5f)
        }
        input.flip()

        tap.queueInput(input)

        val packet = tap.takePacket(0)
        assertNotNull(packet)
        val pcm = ByteBuffer.wrap(packet!!).order(ByteOrder.LITTLE_ENDIAN)
        val samples = buildList {
            while (pcm.hasRemaining()) add(pcm.short.toInt())
        }
        // FIR startup transients affect the first few samples, so verify the
        // steady-state extrema rather than assuming the first frame is settled.
        assertTrue(samples.maxOrNull()!! >= 32_760)
        assertTrue(samples.minOrNull()!! <= -32_760)
        assertFalse(tap.hasOverflowed())
    }

}
