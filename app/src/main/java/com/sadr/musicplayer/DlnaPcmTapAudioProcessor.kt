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
 * Pass-through tap placed after the app DSP in the Media3 audio processor chain.
 * The queue is bounded and applies back-pressure instead of silently dropping
 * audio. Samples are converted to interleaved signed 16-bit little-endian PCM
 * for the network renderer.
 */
@UnstableApi
class DlnaPcmTapAudioProcessor(
    queueCapacity: Int = 192
) : AudioProcessor {
    data class PcmFormat(val sampleRate: Int, val channelCount: Int)

    private val packets = ArrayBlockingQueue<ByteArray>(queueCapacity)
    private val closed = AtomicBoolean(false)
    @Volatile private var format: PcmFormat? = null
    @Volatile var streamingEnabled: Boolean = false
    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var ended = false

    fun currentFormat(): PcmFormat? = format

    fun takePacket(timeoutMs: Long = 1500L): ByteArray? =
        packets.poll(timeoutMs, TimeUnit.MILLISECONDS)

    fun clearStream() {
        packets.clear()
        ended = false
    }

    fun finishStream() {
        ended = true
        packets.offer(END_MARKER)
    }

    fun isStreamEnded(): Boolean = ended && packets.isEmpty()

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        require(inputAudioFormat.sampleRate in 4000..768000)
        require(inputAudioFormat.channelCount in 1..8) {
            "Unsupported channel count for PCM streaming"
        }
        inputFormat = inputAudioFormat
        outputFormat = inputAudioFormat
        format = PcmFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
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
            val passthrough = ByteBuffer.allocateDirect(alignedBytes).order(ByteOrder.nativeOrder())
            val passSource = inputBuffer.duplicate()
            passSource.limit(passSource.position() + alignedBytes)
            passthrough.put(passSource)
            passthrough.flip()
            inputBuffer.position(inputBuffer.position() + alignedBytes)
            outputBuffer = passthrough
            return
        }
        source.limit(source.position() + alignedBytes)
        val pcm16 = ByteArray((alignedBytes / bytesPerSample) * 2)
        val out = ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN)
        if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
            source.order(ByteOrder.LITTLE_ENDIAN)
            while (source.remaining() >= 2) out.putShort(source.short)
        } else {
            while (source.remaining() >= 4) {
                val sample = source.float.coerceIn(-1f, 0.9999695f)
                out.putShort((sample * 32768f).toInt().toShort())
            }
        }
        if (streamingEnabled) {
            try {
                // Bounded back-pressure: do not discard audio when the receiver is slow.
                while (!closed.get() && streamingEnabled) {
                    if (packets.offer(pcm16, 250, TimeUnit.MILLISECONDS)) break
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val passthrough = ByteBuffer.allocateDirect(alignedBytes).order(ByteOrder.nativeOrder())
        val passSource = inputBuffer.duplicate()
        passSource.limit(passSource.position() + alignedBytes)
        passthrough.put(passSource)
        passthrough.flip()
        inputBuffer.position(inputBuffer.position() + alignedBytes)
        outputBuffer = passthrough
    }

    override fun queueEndOfStream() {
        ended = true
        if (streamingEnabled) {
            try {
                while (!closed.get() && streamingEnabled &&
                    !packets.offer(END_MARKER, 250, TimeUnit.MILLISECONDS)
                ) { /* wait for the network reader to make room */ }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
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
        packets.clear()
    }

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
        format = null
    }

    fun close() {
        closed.set(true)
        packets.clear()
    }

    companion object {
        internal val END_MARKER = ByteArray(0)
    }
}
