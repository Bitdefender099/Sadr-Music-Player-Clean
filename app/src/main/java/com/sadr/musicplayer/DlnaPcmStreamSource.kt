@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")
package com.sadr.musicplayer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.math.min

/**
 * Minimal contract shared by live player PCM and generated calibration PCM.
 * Both sources deliver frame-aligned 48 kHz stereo PCM16 packets to the same
 * bounded HTTP/WAV transport without coupling the renderer to Media3.
 */
interface DlnaPcmStreamSource {
    fun currentFormat(): DlnaPcmTapAudioProcessor.PcmFormat?
    fun takePacket(timeoutMs: Long = 1500L): ByteArray?
    fun hasOverflowed(): Boolean
    fun diagnosticSummary(): String = "tapDiagnostics=unavailable"
    fun isStreamEnded(): Boolean
}

/**
 * Time-paced synthetic pink-noise source for room calibration.
 *
 * Production starts lazily when the renderer requests the HTTP resource, so
 * the bounded queue cannot fill while the Sony is still being configured.
 * Queue overflow fails calibration rather than silently dropping audio frames.
 */
class CalibrationPcmSource(
    private val durationSeconds: Int = 12,
    private val level: Double = 0.15,
    private val packetFrames: Int = 1024,
    queueCapacity: Int = 96
) : DlnaPcmStreamSource, AutoCloseable {
    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
        private const val BYTES_PER_FRAME = 4
        private const val FADE_SECONDS = 0.5
    }

    private val packets = ArrayBlockingQueue<ByteArray>(queueCapacity.also {
        require(it in 4..192) { "queueCapacity must be between 4 and 192" }
    })
    private val running = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val overflowed = AtomicBoolean(false)
    @Volatile private var ended = false
    @Volatile private var producer: Thread? = null
    private val generator = PinkNoiseGenerator()
    private val enqueueLock = Any()

    init {
        require(durationSeconds in 4..30)
        require(level.isFinite() && level in 0.02..0.25)
        require(packetFrames in 256..4096)
        require(queueCapacity in 4..192)
    }

    override fun currentFormat() =
        DlnaPcmTapAudioProcessor.PcmFormat(SAMPLE_RATE, CHANNELS)

    override fun takePacket(timeoutMs: Long): ByteArray? {
        if (closed.get()) return null
        startIfNeeded()
        return packets.poll(timeoutMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
    }

    override fun hasOverflowed(): Boolean = overflowed.get()

    override fun isStreamEnded(): Boolean = ended && packets.isEmpty()

    @Synchronized
    private fun startIfNeeded() {
        if (closed.get() || !started.compareAndSet(false, true)) return
        running.set(true)
        producer = Thread(::produce, "Nova-Calibration-PCM").apply {
            isDaemon = true
            start()
        }
    }

    private fun produce() {
        val totalFrames = SAMPLE_RATE * durationSeconds
        var framePosition = 0
        var deadline = System.nanoTime()
        try {
            while (running.get() && framePosition < totalFrames) {
                val count = min(packetFrames, totalFrames - framePosition)
                val packet = ByteBuffer.allocate(count * BYTES_PER_FRAME)
                    .order(ByteOrder.LITTLE_ENDIAN)
                repeat(count) { index ->
                    val absoluteFrame = framePosition + index
                    val fadeFrames = (SAMPLE_RATE * FADE_SECONDS).toInt()
                    val fadeIn = (absoluteFrame.toDouble() / fadeFrames).coerceIn(0.0, 1.0)
                    val fadeOut = ((totalFrames - absoluteFrame).toDouble() / fadeFrames).coerceIn(0.0, 1.0)
                    val envelope = min(fadeIn, fadeOut)
                    val pcm = (generator.nextSample() * level * envelope * 32767.0)
                        .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    packet.putShort(pcm)
                    packet.putShort(pcm)
                }
                // Serialize the final enqueue with close(): once close marks the
                // source closed, no packet may appear behind its queue cleanup.
                val enqueued = synchronized(enqueueLock) {
                    if (!running.get() || closed.get()) {
                        false
                    } else {
                        packets.offer(packet.array()).also { accepted ->
                            if (!accepted) {
                                overflowed.set(true)
                                running.set(false)
                            }
                        }
                    }
                }
                if (!enqueued) break
                framePosition += count
                deadline += count * 1_000_000_000L / SAMPLE_RATE
                val waitNanos = deadline - System.nanoTime()
                if (waitNanos > 0L) LockSupport.parkNanos(waitNanos)
            }
        } finally {
            ended = true
            running.set(false)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        producer?.interrupt()
        if (producer !== Thread.currentThread()) {
            runCatching { producer?.join(250L) }
        }
        synchronized(enqueueLock) {
            packets.clear()
            ended = true
        }
    }
}
