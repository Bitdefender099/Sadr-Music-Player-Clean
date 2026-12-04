package com.sadr.musicplayer

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DlnaTrackStreamCoordinatorTest {
    @Test
    fun nextGetWaitsUntilCurrentLeaseIsReleased() {
        val coordinator = DlnaTrackStreamCoordinator()
        val current = coordinator.reserve(7L, "audio/wav", "current")
        val next = coordinator.reserve(8L, "audio/wav", "next")
        assertTrue(coordinator.activate(current.path, 7L))
        val currentLease = coordinator.acquire(current.path, 100L)!!
        val executor = Executors.newSingleThreadExecutor()
        try {
            val nextFuture = executor.submit<DlnaTrackStreamCoordinator.Lease?> {
                coordinator.acquire(next.path, 2_000L)
            }
            assertTrue(coordinator.activate(next.path, 8L))
            assertFalse(coordinator.isCurrent(currentLease))
            assertFalse(nextFuture.isDone)

            assertTrue(coordinator.release(currentLease))
            val nextLease = nextFuture.get(1, TimeUnit.SECONDS)!!
            assertTrue(coordinator.isCurrent(nextLease))
            assertFalse(coordinator.release(currentLease))
            assertTrue(coordinator.release(nextLease))
        } finally {
            executor.shutdownNow()
            coordinator.close()
        }
    }

    @Test
    fun reservationBindsToCurrentPcmGenerationAtActivationAfterSeek() {
        val coordinator = DlnaTrackStreamCoordinator()
        // The URL is reserved before a seek. The queue epoch changes from 12 to 13.
        val resource = coordinator.reserve(12L, "audio/wav", "metadata")
        assertTrue(coordinator.activate(resource.path, 13L))
        val lease = coordinator.acquire(resource.path, 10L)!!
        assertEquals(13L, lease.resource.generation)
        assertTrue(coordinator.isCurrent(lease))
        coordinator.close()
    }

    @Test
    fun onlyOneLeaseCanOwnPcmConsumerAtATime() {
        val coordinator = DlnaTrackStreamCoordinator()
        val first = coordinator.reserve(1L, "audio/wav", "one")
        val second = coordinator.reserve(2L, "audio/wav", "two")
        assertTrue(coordinator.activate(first.path, 1L))
        val firstLease = coordinator.acquire(first.path, 10L)!!
        assertTrue(coordinator.activate(second.path, 2L))
        assertNull(coordinator.acquire(second.path, 20L))
        assertTrue(coordinator.release(firstLease))
        val secondLease = coordinator.acquire(second.path, 100L)!!
        assertTrue(coordinator.isCurrent(secondLease))
        coordinator.close()
    }

    @Test
    fun retiredAndUnknownResourcesCannotAcquireLease() {
        val coordinator = DlnaTrackStreamCoordinator()
        val resource = coordinator.reserve(0L, "audio/wav", "metadata")
        assertFalse(coordinator.activate("/track/00000000000000000000000000000000", 0L))
        assertTrue(coordinator.retire(resource.path))
        assertNull(coordinator.acquire(resource.path, 10L))
        coordinator.close()
    }

    @Test
    fun closeWakesWaitingPrefetchRequest() {
        val coordinator = DlnaTrackStreamCoordinator()
        val resource = coordinator.reserve(3L, "audio/wav", "prefetch")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val waiting = executor.submit<DlnaTrackStreamCoordinator.Lease?> {
                coordinator.acquire(resource.path, 5_000L)
            }
            Thread.sleep(30L)
            coordinator.close()
            assertNull(waiting.get(1, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun httpLookupCanResolvePrefetchedResourceWithoutAcquiringPcmLease() {
        val coordinator = DlnaTrackStreamCoordinator()
        val current = coordinator.reserve(20L, "audio/wav", "current metadata")
        val next = coordinator.reserve(21L, "audio/wav", "next metadata")

        assertEquals(current, coordinator.resolveForHttp(current.path))
        assertEquals(next, coordinator.resolveForHttp(next.path))
        assertNull(coordinator.resolveForHttp("/track/00000000000000000000000000000000"))

        // Resolving a URL for HEAD/GET routing must not take the exclusive PCM lease.
        assertTrue(coordinator.activate(current.path, 20L))
        val lease = coordinator.acquire(current.path, 100L)!!
        assertTrue(coordinator.isCurrent(lease))
        assertTrue(coordinator.release(lease))
        coordinator.close()
    }

    @Test
    fun timeoutDoesNotCreateLease() {
        val coordinator = DlnaTrackStreamCoordinator()
        val resource = coordinator.reserve(4L, "audio/wav", "not active")
        assertNull(coordinator.acquire(resource.path, 10L))
        assertTrue(coordinator.activate(resource.path, 4L))
        assertNotNull(coordinator.acquire(resource.path, 100L))
        coordinator.close()
    }
}
