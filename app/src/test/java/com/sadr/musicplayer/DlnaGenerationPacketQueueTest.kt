package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class DlnaGenerationPacketQueueTest {
    @Test
    fun packetsQueuedBeforeClearAreDiscarded() {
        val queue = DlnaGenerationPacketQueue(capacity = 4)
        val oldGeneration = queue.currentGeneration()
        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(byteArrayOf(1, 2, 3), oldGeneration)
        )

        queue.clear()

        assertNull(queue.poll(0))
        assertFalse(queue.hasCurrentPackets())
    }

    @Test
    fun producerHoldingOldGenerationCannotPublishAfterClear() {
        val queue = DlnaGenerationPacketQueue(capacity = 4)
        val producerGeneration = queue.currentGeneration()

        queue.clear()

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.STALE,
            queue.offer(byteArrayOf(9, 9, 9), producerGeneration)
        )
        assertNull(queue.poll(0))
    }

    @Test
    fun currentGenerationPacketsRemainAvailableAfterClear() {
        val queue = DlnaGenerationPacketQueue(capacity = 4)
        queue.clear()
        val currentGeneration = queue.currentGeneration()
        val expected = byteArrayOf(4, 5, 6)

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(expected, currentGeneration)
        )
        assertArrayEquals(expected, queue.poll(0))
        assertFalse(queue.hasCurrentPackets())
    }

    @Test
    fun preRollReplacementIsAtomicAndKeepsNewestPacket() {
        val queue = DlnaGenerationPacketQueue(capacity = 1)
        val generation = queue.currentGeneration()
        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(byteArrayOf(1), generation)
        )

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.replaceOldestAndOffer(byteArrayOf(2), generation)
        )
        assertArrayEquals(byteArrayOf(2), queue.poll(0))
    }

    @Test
    fun staleProducerCannotReplaceCurrentGenerationPacket() {
        val queue = DlnaGenerationPacketQueue(capacity = 1)
        val oldGeneration = queue.currentGeneration()
        queue.clear()
        val currentGeneration = queue.currentGeneration()
        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(byteArrayOf(7), currentGeneration)
        )

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.STALE,
            queue.replaceOldestAndOffer(byteArrayOf(8), oldGeneration)
        )
        assertArrayEquals(byteArrayOf(7), queue.poll(0))
    }

    @Test
    fun preRollReplacementStopsAfterReaderAttaches() {
        val queue = DlnaGenerationPacketQueue(capacity = 1)
        val generation = queue.currentGeneration()
        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(byteArrayOf(1), generation)
        )
        queue.markConsumerStarted()

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.FULL,
            queue.replaceOldestAndOffer(byteArrayOf(2), generation)
        )
        assertArrayEquals(byteArrayOf(1), queue.poll(0))
    }

    @Test
    fun fullQueueIsReportedSeparatelyFromStaleProducer() {
        val queue = DlnaGenerationPacketQueue(capacity = 1)
        val generation = queue.currentGeneration()

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(byteArrayOf(1), generation)
        )
        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.FULL,
            queue.offer(byteArrayOf(2), generation)
        )
        assertTrue(queue.hasCurrentPackets())
    }

    @Test
    fun queueSnapshotTracksPreRollDropsConsumptionAndBackpressure() {
        val queue = DlnaGenerationPacketQueue(capacity = 1)
        val generation = queue.currentGeneration()
        queue.offer(byteArrayOf(1), generation)
        queue.replaceOldestAndOffer(byteArrayOf(2), generation)
        queue.markConsumerStarted()
        queue.offer(byteArrayOf(3), generation)
        queue.poll(0)

        val stats = queue.snapshot()
        assertEquals(0, stats.depth)
        assertEquals(1, stats.capacity)
        assertEquals(1, stats.highWaterMark)
        assertEquals(2L, stats.offeredPackets)
        assertEquals(1L, stats.consumedPackets)
        assertEquals(1L, stats.preRollDroppedPackets)
        assertEquals(1L, stats.fullQueueEvents)
    }

    @Test
    fun generationPinnedReaderCannotConsumeNextTracksPacket() {
        val queue = DlnaGenerationPacketQueue(capacity = 2)
        val oldGeneration = queue.currentGeneration()
        queue.clear()
        val nextGeneration = queue.currentGeneration()
        val nextPacket = byteArrayOf(4, 5, 6)
        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(nextPacket, nextGeneration)
        )

        assertEquals(
            DlnaGenerationPacketQueue.GenerationPollResult.GenerationChanged,
            queue.pollForGeneration(oldGeneration, 0)
        )
        assertArrayEquals(nextPacket, queue.poll(0))
    }

    @Test
    fun clearingQueueWakesBlockedReaderAtGenerationBoundary() {
        val queue = DlnaGenerationPacketQueue(capacity = 2)
        val oldGeneration = queue.currentGeneration()
        val enteredPoll = CountDownLatch(1)
        val result = AtomicReference<DlnaGenerationPacketQueue.GenerationPollResult>()
        val reader = Thread {
            enteredPoll.countDown()
            result.set(queue.pollForGeneration(oldGeneration, 5_000))
        }

        reader.start()
        assertTrue(enteredPoll.await(1, TimeUnit.SECONDS))
        queue.clear()
        reader.join(1_000)

        assertFalse(reader.isAlive)
        assertEquals(
            DlnaGenerationPacketQueue.GenerationPollResult.GenerationChanged,
            result.get()
        )
    }

    @Test
    fun generationPinnedReaderReportsTimeoutWithoutChangingEpoch() {
        val queue = DlnaGenerationPacketQueue(capacity = 2)
        val generation = queue.currentGeneration()

        assertEquals(
            DlnaGenerationPacketQueue.GenerationPollResult.TimedOut,
            queue.pollForGeneration(generation, 0)
        )
        assertEquals(generation, queue.currentGeneration())
        assertFalse(queue.hasCurrentPackets())
    }

    @Test
    fun generationPinnedReaderReceivesOnlyItsOwnPackets() {
        val queue = DlnaGenerationPacketQueue(capacity = 2)
        val generation = queue.currentGeneration()
        val expected = byteArrayOf(8, 9)

        assertEquals(
            DlnaGenerationPacketQueue.OfferResult.ACCEPTED,
            queue.offer(expected, generation)
        )
        val result = queue.pollForGeneration(generation, 0)

        assertTrue(result is DlnaGenerationPacketQueue.GenerationPollResult.Packet)
        assertArrayEquals(
            expected,
            (result as DlnaGenerationPacketQueue.GenerationPollResult.Packet).bytes
        )
    }
}
