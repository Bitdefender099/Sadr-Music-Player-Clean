package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Post-DSP PCM tap. The local playback audio thread never waits for a network
 * receiver. If the bounded queue fills or the decoder changes PCM format during
 * a live WAV response, the remote stream is failed and local playback continues.
 */
@UnstableApi
class DlnaPcmTapAudioProcessor(queueCapacity: Int = 512) : AudioProcessor, DlnaTrackPcmSource {
    data class PcmFormat(val sampleRate: Int, val channelCount: Int)

    private val packets = DlnaGenerationPacketQueue(queueCapacity)
    // Bound retained queue memory independently of decoder buffer size.
    // 16 KiB is frame-aligned for stereo PCM16 (4 bytes per frame).
    private companion object {
        const val MAX_PACKET_BYTES = 16 * 1024
        const val MAX_RESAMPLE_INPUT_FRAMES = 2_048
    }
    private val resampler = DlnaPcmResampler()
    private val closed = AtomicBoolean(false)
    private val overflowed = AtomicBoolean(false)
    // Lifecycle/UI threads only request a reset. The audio thread applies it
    // immediately before its next resampler operation, avoiding cross-thread
    // mutation of the stateful resampler. Queue locks cover only bounded in-memory operations.
    private val resamplerResetRequested = AtomicBoolean(true)
    @Volatile private var format: PcmFormat? = null
    @Volatile var streamingEnabled: Boolean = false
        set(value) {
            if (value != field) resamplerResetRequested.set(true)
            field = value
        }
    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    // Reuse the direct pass-through buffer after Media3 has fully consumed it.
    // If an earlier buffer is still in use, allocate a new one rather than
    // mutating memory that may still be owned by the downstream audio sink.
    private var playbackBuffer: ByteBuffer? = null
    // Reused on the Media3 audio-processing thread. The resampler consumes this
    // synchronously, so no per-callback FloatArray allocation is required.
    private val stereoScratch = FloatArray(MAX_RESAMPLE_INPUT_FRAMES * 2)
    @Volatile private var ended = false
    @Volatile private var streamEnded = false

    override fun currentFormat(): PcmFormat? = format
    override fun takePacket(timeoutMs: Long): ByteArray? {
        packets.markConsumerStarted()
        return packets.poll(timeoutMs)
    }

    /** Current queue epoch, captured when a renderer resource is assigned to a track. */
    override fun currentPacketGeneration(): Long = packets.currentGeneration()

    /** Reads only PCM belonging to [expectedGeneration], ending promptly at a track boundary. */
    override fun takePacketForGeneration(
        expectedGeneration: Long,
        timeoutMs: Long
    ): DlnaTrackPcmReadResult {
        packets.markConsumerStarted()
        return when (val result = packets.pollForGeneration(expectedGeneration, timeoutMs)) {
            is DlnaGenerationPacketQueue.GenerationPollResult.Packet ->
                DlnaTrackPcmReadResult.Packet(result.bytes)
            DlnaGenerationPacketQueue.GenerationPollResult.TimedOut ->
                DlnaTrackPcmReadResult.TimedOut
            DlnaGenerationPacketQueue.GenerationPollResult.GenerationChanged ->
                DlnaTrackPcmReadResult.GenerationChanged
        }
    }

    override fun hasOverflowed(): Boolean = overflowed.get()

    override fun diagnosticSummary(): String {
        val stats = packets.snapshot()
        return "queueDepth=${stats.depth}/${stats.capacity}" +
            " | queueHighWater=${stats.highWaterMark}" +
            " | offeredPackets=${stats.offeredPackets}" +
            " | consumedPackets=${stats.consumedPackets}" +
            " | preRollDroppedPackets=${stats.preRollDroppedPackets}" +
            " | fullQueueEvents=${stats.fullQueueEvents}" +
            " | overflowed=${overflowed.get()}"
    }

    fun clearStream() {
        packets.clear(resetConsumerStarted = true)
        overflowed.set(false)
        streamEnded = false
        resamplerResetRequested.set(true)
    }

    /**
     * Discards queued audio after a seek or same-format track transition without
     * resetting the live WAV format lock or hiding an overflow failure.
     */
    fun discardQueuedPackets() {
        packets.clear()
        streamEnded = false
        // A seek or track boundary must not let pre-boundary FIR history colour
        // the first samples produced from the new playback position.
        resamplerResetRequested.set(true)
    }

    private fun applyPendingResamplerReset() {
        if (resamplerResetRequested.getAndSet(false)) {
            resampler.reset()
        }
    }

    private fun finishNetworkStream() {
        if (streamEnded) return
        // Capture the epoch before draining the stateful resampler. A seek or
        // track transition racing with finish() must make this tail stale,
        // never relabel old FIR history as PCM from the new generation.
        val finishingGeneration = packets.currentGeneration()
        applyPendingResamplerReset()
        if (streamingEnabled && !closed.get()) {
            val tail = resampler.finish()
            if (tail.isNotEmpty()) offerPcmPackets(tail, finishingGeneration)
        }
        streamEnded = true
    }
    override fun isStreamEnded(): Boolean = streamEnded && !packets.hasCurrentPackets()

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        require(inputAudioFormat.sampleRate > 0)
        require(inputAudioFormat.channelCount > 0)

        // Network output is fixed even when the decoder changes source rate.
        // The resampler converts mono/stereo input to 48 kHz stereo PCM16.
        inputFormat = inputAudioFormat
        outputFormat = inputAudioFormat
        format = PcmFormat(
            DlnaPcmResampler.OUTPUT_SAMPLE_RATE,
            DlnaPcmResampler.OUTPUT_CHANNELS
        )
        return outputFormat
    }

    override fun isActive(): Boolean = outputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val source = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val bytesPerSample = if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = inputFormat.channelCount * bytesPerSample
        val remainingBytes = source.remaining()
        if (remainingBytes % frameBytes != 0) {
            // A partial PCM frame cannot be represented in the remote WAV stream.
            // Fail only the network tap; preserve every original byte for local output.
            if (streamingEnabled) {
                overflowed.set(true)
                streamingEnabled = false
                streamEnded = true
                packets.clear()
            }
            outputBuffer = copyForPlayback(inputBuffer, remainingBytes)
            return
        }
        val alignedBytes = remainingBytes
        if (alignedBytes <= 0) return
        if (!streamingEnabled) {
            outputBuffer = copyForPlayback(inputBuffer, alignedBytes)
            return
        }

        if (inputFormat.channelCount !in 1..2) {
            // Do not guess a multichannel downmix matrix. Fail the remote stream,
            // while preserving the original decoded PCM for local playback.
            overflowed.set(true)
            streamingEnabled = false
            streamEnded = true
            packets.clear()
            outputBuffer = copyForPlayback(inputBuffer, alignedBytes)
            return
        }

        val packetGeneration = packets.currentGeneration()
        source.limit(source.position() + alignedBytes)
        val frameCount = alignedBytes / frameBytes
        val stereo = stereoScratch
        var processedFrames = 0
        source.order(
            if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
                ByteOrder.LITTLE_ENDIAN
            } else {
                ByteOrder.nativeOrder()
            }
        )
        while (processedFrames < frameCount && streamingEnabled) {
            if (packetGeneration != packets.currentGeneration()) {
                resamplerResetRequested.set(true)
                break
            }
            val chunkFrames = minOf(
                MAX_RESAMPLE_INPUT_FRAMES,
                frameCount - processedFrames
            )
            var frame = 0
            while (frame < chunkFrames) {
                val left: Float
                val right: Float
                if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
                    left = source.short.toFloat() / 32768f
                    right = if (inputFormat.channelCount == 2) {
                        source.short.toFloat() / 32768f
                    } else left
                } else {
                    val rawLeft = source.float
                    left = if (rawLeft.isFinite()) rawLeft.coerceIn(-1f, 1f) else 0f
                    if (inputFormat.channelCount == 2) {
                        val rawRight = source.float
                        right = if (rawRight.isFinite()) rawRight.coerceIn(-1f, 1f) else 0f
                    } else right = left
                }
                stereo[frame * 2] = left
                stereo[frame * 2 + 1] = right
                frame++
            }

            applyPendingResamplerReset()
            val pcm16 = resampler.process(stereo, inputFormat.sampleRate, chunkFrames)
            // Tiny decoder buffers may not yet produce a complete resampled frame.
            // offer() is non-blocking: never wait for the DLNA socket consumer here.
            if (pcm16.isNotEmpty() && !offerPcmPackets(pcm16, packetGeneration)) {
                streamEnded = true
                break
            }
            if (packetGeneration != packets.currentGeneration()) {
                resamplerResetRequested.set(true)
                break
            }
            processedFrames += chunkFrames
        }
        outputBuffer = copyForPlayback(inputBuffer, alignedBytes)
    }

    /**
     * Splits large decoder outputs into bounded, frame-aligned queue packets.
     * The queue therefore has a predictable memory ceiling even if a decoder
     * supplies an unusually large input buffer. This method never blocks.
     */
    private fun offerPcmPackets(pcm: ByteArray, generation: Long): Boolean {
        if (closed.get() || !streamingEnabled) return false
        var offset = 0
        while (offset < pcm.size) {
            val count = minOf(MAX_PACKET_BYTES, pcm.size - offset)
            // PCM16 stereo packets must never split a four-byte audio frame.
            if (count % 4 != 0) {
                overflowed.set(true)
                streamingEnabled = false
                streamEnded = true
                packets.clear()
                return false
            }
            val packet = if (offset == 0 && count == pcm.size) pcm
                else pcm.copyOfRange(offset, offset + count)
            when (packets.offer(packet, generation)) {
                DlnaGenerationPacketQueue.OfferResult.ACCEPTED -> Unit
                DlnaGenerationPacketQueue.OfferResult.STALE -> return true
                DlnaGenerationPacketQueue.OfferResult.FULL -> {
                // The renderer may spend several seconds processing SetURI/Play
                // before opening the media URL. Do not fail during that startup
                // window: evict one stale packet and keep the newest PCM instead.
                // After the first consumer poll, a full queue means the renderer
                // cannot keep up and retains the existing fail-fast behavior.
                val retained = when (packets.replaceOldestAndOffer(packet, generation)) {
                    DlnaGenerationPacketQueue.OfferResult.ACCEPTED -> true
                    DlnaGenerationPacketQueue.OfferResult.STALE -> return true
                    DlnaGenerationPacketQueue.OfferResult.FULL -> false
                }
                if (!retained) {
                    overflowed.set(true)
                    streamingEnabled = false
                    streamEnded = true
                    packets.clear()
                    return false
                }
                }
            }
            offset += count
        }
        return true
    }

    private fun copyForPlayback(inputBuffer: ByteBuffer, byteCount: Int): ByteBuffer {
        val reusable = playbackBuffer?.takeIf {
            it.capacity() >= byteCount && !it.hasRemaining()
        }
        val passthrough = reusable ?: ByteBuffer.allocateDirect(byteCount)
            .order(ByteOrder.nativeOrder()).also { playbackBuffer = it }
        passthrough.clear()
        passthrough.order(ByteOrder.nativeOrder())
        val passSource = inputBuffer.duplicate()
        passSource.limit(passSource.position() + byteCount)
        passthrough.put(passSource)
        passthrough.flip()
        inputBuffer.position(inputBuffer.position() + byteCount)
        return passthrough
    }

    override fun queueEndOfStream() {
        ended = true
        finishNetworkStream()
    }

    override fun getOutput(): ByteBuffer {
        val result = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return result
    }

    override fun isEnded(): Boolean = ended && !outputBuffer.hasRemaining()

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        ended = false
        streamEnded = false
        packets.clear()
        overflowed.set(false)
        resamplerResetRequested.set(true)
    }

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
        format = null
    }

    fun close() {
        closed.set(true)
        streamingEnabled = false
        packets.clear()
    }
}
