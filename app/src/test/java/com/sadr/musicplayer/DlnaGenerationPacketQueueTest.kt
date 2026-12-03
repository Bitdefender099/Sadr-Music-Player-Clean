package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
