package com.sadr.musicplayer

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded PCM packet queue with generation fencing.
 *
 * Generation changes and producer offers share a short critical section. This
 * prevents an old decoder callback from publishing after a seek or track clear.
 * Packets also carry their generation so a consumer can reject stale data that
 * was already dequeued concurrently with a transition.
 */
internal class DlnaGenerationPacketQueue(capacity: Int) {
    internal enum class OfferResult { ACCEPTED, STALE, FULL }

    private data class Packet(val generation: Long, val bytes: ByteArray)

    private val current = AtomicLong(0L)
    private val queue = ArrayBlockingQueue<Packet>(capacity)
    private val generationLock = Any()
    private var consumerStarted = false

    init {
        require(capacity > 0) { "Queue capacity must be positive" }
    }

    fun currentGeneration(): Long = current.get()

    fun clear(resetConsumerStarted: Boolean = false) = synchronized(generationLock) {
        current.incrementAndGet()
        queue.clear()
        if (resetConsumerStarted) consumerStarted = false
    }

    fun markConsumerStarted() = synchronized(generationLock) {
        consumerStarted = true
    }

    fun offer(bytes: ByteArray, expectedGeneration: Long): OfferResult =
        synchronized(generationLock) {
            if (expectedGeneration != current.get()) return@synchronized OfferResult.STALE
            if (queue.offer(Packet(expectedGeneration, bytes))) {
                OfferResult.ACCEPTED
            } else {
                OfferResult.FULL
            }
        }

    /** Atomically evicts one old pre-roll packet and adds the newest packet. */
    fun replaceOldestAndOffer(bytes: ByteArray, expectedGeneration: Long): OfferResult =
        synchronized(generationLock) {
            if (expectedGeneration != current.get()) return@synchronized OfferResult.STALE
            if (consumerStarted) return@synchronized OfferResult.FULL
            queue.poll()
            if (queue.offer(Packet(expectedGeneration, bytes))) {
                OfferResult.ACCEPTED
            } else {
                OfferResult.FULL
            }
        }

    fun poll(timeoutMs: Long): ByteArray? {
        val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(0L))
        val startedAt = System.nanoTime()
        while (true) {
            val remaining = timeoutNanos - (System.nanoTime() - startedAt)
            if (timeoutNanos > 0L && remaining <= 0L) return null
            val packet = if (timeoutNanos == 0L) {
                queue.poll()
            } else {
                queue.poll(remaining, TimeUnit.NANOSECONDS)
            } ?: return null
            if (packet.generation == current.get()) return packet.bytes
            // Drain stale entries even for nonblocking polls so a current packet
            // behind them is not hidden from the renderer.
        }
    }

    fun hasCurrentPackets(): Boolean {
        val generation = current.get()
        return queue.any { it.generation == generation }
    }
}
