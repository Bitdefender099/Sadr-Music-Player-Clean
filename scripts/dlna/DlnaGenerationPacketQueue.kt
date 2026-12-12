package com.sadr.musicplayer

import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.withLock

/**
 * Bounded PCM packet queue with generation fencing.
 *
 * Queue mutation, generation changes, and generation-scoped reads share one
 * lock. A reader pinned to an old generation is woken by clear() and cannot
 * accidentally dequeue the first packet belonging to the next track.
 */
internal data class DlnaGenerationQueueStats(val depth: Int, val capacity: Int, val highWaterMark: Int, val offeredPackets: Long, val consumedPackets: Long, val preRollDroppedPackets: Long, val fullQueueEvents: Long)

internal class DlnaGenerationPacketQueue(capacity: Int) {
    internal enum class OfferResult { ACCEPTED, STALE, FULL }

    internal sealed class GenerationPollResult {
        data class Packet(val bytes: ByteArray) : GenerationPollResult()
        object TimedOut : GenerationPollResult()
        object GenerationChanged : GenerationPollResult()
    }

    private data class QueuedPacket(val generation: Long, val bytes: ByteArray)

    private val current = AtomicLong(0L)
    private val queue = ArrayDeque<QueuedPacket>(capacity)
    private val queueCapacity = capacity
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var consumerStarted = false
    private var highWaterMark = 0
    private var offeredPackets = 0L
    private var consumedPackets = 0L
    private var preRollDroppedPackets = 0L
    private var fullQueueEvents = 0L

    init {
        require(capacity > 0) { "Queue capacity must be positive" }
    }

    fun currentGeneration(): Long = current.get()

    fun snapshot(): DlnaGenerationQueueStats = lock.withLock { DlnaGenerationQueueStats(queue.size, queueCapacity, highWaterMark, offeredPackets, consumedPackets, preRollDroppedPackets, fullQueueEvents) }

    fun clear(resetConsumerStarted: Boolean = false) = lock.withLock {
        current.incrementAndGet()
        queue.clear()
        if (resetConsumerStarted) consumerStarted = false
        changed.signalAll()
    }

    fun markConsumerStarted() = lock.withLock {
        consumerStarted = true
    }

    fun offer(bytes: ByteArray, expectedGeneration: Long): OfferResult = lock.withLock {
        if (expectedGeneration != current.get()) return OfferResult.STALE
        if (queue.size >= queueCapacity) { fullQueueEvents++; return OfferResult.FULL }
        queue.addLast(QueuedPacket(expectedGeneration, bytes))
        offeredPackets++
        highWaterMark = maxOf(highWaterMark, queue.size)
        changed.signal()
        OfferResult.ACCEPTED
    }

    /** Atomically evicts one old pre-roll packet and adds the newest packet. */
    fun replaceOldestAndOffer(bytes: ByteArray, expectedGeneration: Long): OfferResult =
        lock.withLock {
            if (expectedGeneration != current.get()) return OfferResult.STALE
            if (consumerStarted) { fullQueueEvents++; return OfferResult.FULL }
            if (queue.isNotEmpty()) { queue.removeFirst(); preRollDroppedPackets++ }
            if (queue.size >= queueCapacity) { fullQueueEvents++; return OfferResult.FULL }
            queue.addLast(QueuedPacket(expectedGeneration, bytes))
            offeredPackets++
            highWaterMark = maxOf(highWaterMark, queue.size)
            changed.signal()
            OfferResult.ACCEPTED
        }

    /** Existing unpinned reader API, retained for calibration and legacy callers. */
    fun poll(timeoutMs: Long): ByteArray? {
        val result = pollInternal(expectedGeneration = null, timeoutMs = timeoutMs)
        return (result as? GenerationPollResult.Packet)?.bytes
    }

    /**
     * Reads only packets from [expectedGeneration].
     *
     * GenerationChanged is distinct from a timeout so an HTTP response can
     * close at a track boundary instead of consuming the next track's PCM.
     */
    fun pollForGeneration(
        expectedGeneration: Long,
        timeoutMs: Long
    ): GenerationPollResult = pollInternal(expectedGeneration, timeoutMs)

    private fun pollInternal(
        expectedGeneration: Long?,
        timeoutMs: Long
    ): GenerationPollResult {
        lock.lock()
        try {
            val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(0L))
            var remainingNanos = timeoutNanos

            while (true) {
                if (expectedGeneration != null && current.get() != expectedGeneration) {
                    return GenerationPollResult.GenerationChanged
                }

                val packet = queue.pollFirst()
                if (packet != null) {
                    if (packet.generation == current.get() &&
                        (expectedGeneration == null || packet.generation == expectedGeneration)
                    ) {
                        consumedPackets++
                        return GenerationPollResult.Packet(packet.bytes)
                    }
                    // A stale packet is never exposed. With all operations under
                    // this lock, a generation-pinned reader cannot remove a newer
                    // generation packet before detecting the generation change.
                    continue
                }

                if (timeoutNanos == 0L || remainingNanos <= 0L) {
                    return GenerationPollResult.TimedOut
                }
                remainingNanos = try {
                    changed.awaitNanos(remainingNanos)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return GenerationPollResult.TimedOut
                }
            }
        } finally {
            lock.unlock()
        }
    }

    fun hasCurrentPackets(): Boolean = lock.withLock {
        val generation = current.get()
        queue.any { it.generation == generation }
    }
}
