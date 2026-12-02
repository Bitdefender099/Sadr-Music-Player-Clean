package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Post-DSP PCM tap. The local playback audio thread never waits for a network
 * receiver. If the bounded queue fills or the decoder changes PCM format during
 * a live WAV response, the remote stream is failed and local playback continues.
 */
@UnstableApi
class DlnaPcmTapAudioProcessor(queueCapacity: Int = 192) : AudioProcessor {
    data class PcmFormat(val sampleRate: Int, val channelCount: Int)

    private val packets = ArrayBlockingQueue<ByteArray>(queueCapacity)
    private val closed = AtomicBoolean(false)
    private val overflowed = AtomicBoolean(false)
    @Volatile private var format: PcmFormat? = null
    @Volatile private var streamFormat: PcmFormat? = null
    @Volatile var streamingEnabled: Boolean = false
        set(value) {
            if (value && !field) streamFormat = format
            if (!value) streamFormat = null
            field = value
        }
    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    @Volatile private var ended = false
    @Volatile private var streamEnded = false

    fun currentFormat(): PcmFormat? = format
    fun takePacket(timeoutMs: Long = 1500L): ByteArray? = packets.poll(timeoutMs, TimeUnit.MILLISECONDS)
    fun hasOverflowed(): Boolean = overflowed.get()

    fun clearStream() {
        packets.clear()
        overflowed.set(false)
        streamEnded = false
    }

    /**
     * Discards queued audio after a seek or same-format track transition without
     * resetting the live WAV format lock or hiding an overflow failure.
     */
    fun discardQueuedPackets() {
        packets.clear()
    }

    fun finishStream() { streamEnded = true }
    fun isStreamEnded(): Boolean = streamEnded && packets.isEmpty()

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        require(inputAudioFormat.sampleRate > 0)
        require(inputAudioFormat.channelCount > 0)

        val nextFormat = PcmFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        val lockedFormat = streamFormat
        if (streamingEnabled && lockedFormat != null && lockedFormat != nextFormat) {
            // A live WAV header cannot be changed halfway through the response.
            // Fail only the remote stream; keep passing the new PCM to Android.
            overflowed.set(true)
            streamingEnabled = false
            streamEnded = true
            packets.clear()
        }

        inputFormat = inputAudioFormat
        outputFormat = inputAudioFormat
        format = nextFormat
        return outputFormat
    }

    override fun isActive(): Boolean = outputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val source = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val bytesPerSample = if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = inputFormat.channelCount * bytesPerSample
        val alignedBytes = source.remaining() - (source.remaining() % frameBytes)
        if (alignedBytes <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        if (!streamingEnabled) {
            outputBuffer = copyForPlayback(inputBuffer, alignedBytes)
            return
        }

        source.limit(source.position() + alignedBytes)
        val pcm16 = ByteArray((alignedBytes / bytesPerSample) * 2)
        val networkOutput = ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN)
        if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
            source.order(ByteOrder.LITTLE_ENDIAN)
            while (source.remaining() >= 2) networkOutput.putShort(source.short)
        } else {
            while (source.remaining() >= 4) {
                val sample = source.float.coerceIn(-1f, 0.9999695f)
                networkOutput.putShort((sample * 32768f).toInt().toShort())
            }
        }

        // offer() is non-blocking: never wait for the DLNA socket consumer here.
        if (!closed.get() && streamingEnabled && !packets.offer(pcm16)) {
            overflowed.set(true)
            streamingEnabled = false
            streamEnded = true
            packets.clear()
        }
        outputBuffer = copyForPlayback(inputBuffer, alignedBytes)
    }

    private fun copyForPlayback(inputBuffer: ByteBuffer, byteCount: Int): ByteBuffer {
        val passthrough = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
        val passSource = inputBuffer.duplicate()
        passSource.limit(passSource.position() + byteCount)
        passthrough.put(passSource)
        passthrough.flip()
        inputBuffer.position(inputBuffer.position() + byteCount)
        return passthrough
    }

    override fun queueEndOfStream() {
        ended = true
        streamEnded = true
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
    }

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
        format = null
        streamFormat = null
    }

    fun close() {
        closed.set(true)
        streamingEnabled = false
        packets.clear()
    }
}
