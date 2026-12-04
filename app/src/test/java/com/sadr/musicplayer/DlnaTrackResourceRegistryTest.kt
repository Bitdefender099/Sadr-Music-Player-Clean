package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaTrackResourceRegistryTest {
    @Test
    fun reservesDistinctOpaquePathsAndPreservesTrackDetails() {
        val registry = DlnaTrackResourceRegistry()
        val first = registry.reserve(4L, "audio/wav", "<DIDL>first</DIDL>")
        val second = registry.reserve(5L, "audio/wav", "<DIDL>second</DIDL>")

        assertNotEquals(first.path, second.path)
        assertTrue(first.path.matches(Regex("/track/[0-9a-f]{32}")))
        assertEquals(first, registry.resolve(first.path))
        assertEquals(second, registry.resolve(second.path))
        assertEquals(2, registry.size())
    }

    @Test
    fun reservationDoesNotActivateResource() {
        val registry = DlnaTrackResourceRegistry()
        val resource = registry.reserve(0L, "audio/wav", "metadata")

        assertFalse(registry.isActive(resource.path))
        assertNotNull(registry.resolve(resource.path))
    }

    @Test
    fun activationRetiresPreviousResourceButKeepsNewOneResolvable() {
        val registry = DlnaTrackResourceRegistry()
        val current = registry.reserve(10L, "audio/wav", "current")
        val next = registry.reserve(11L, "audio/wav", "next")

        assertNotNull(registry.activate(current.path, 10L))
        assertTrue(registry.isActive(current.path))
        assertNotNull(registry.resolve(next.path))

        val activatedNext = next.copy(generation = 12L)
        assertEquals(activatedNext, registry.activate(next.path, 12L))
        assertFalse(registry.isActive(current.path))
        assertTrue(registry.isActive(next.path))
        assertNull(registry.resolve(current.path))
        assertEquals(activatedNext, registry.resolve(next.path))
        assertEquals(1, registry.size())
    }

    @Test
    fun unknownResourceCannotBecomeActive() {
        val registry = DlnaTrackResourceRegistry()

        assertNull(registry.activate("/track/00000000000000000000000000000000", 0L))
        assertFalse(registry.isActive("/track/00000000000000000000000000000000"))
    }

    @Test
    fun rejectsMalformedTargetsAndQueryStrings() {
        val registry = DlnaTrackResourceRegistry()
        val resource = registry.reserve(1L, "audio/wav", "metadata")

        assertNull(registry.resolve(resource.path + "?download=1"))
        assertNull(registry.resolve(resource.path + "/extra"))
        assertNull(registry.resolve("/other/" + resource.path.substringAfterLast('/')))
        assertNull(registry.resolve("/track/../../admin"))
    }

    @Test
    fun retireAndClearAreIdempotentAndResetActiveState() {
        val registry = DlnaTrackResourceRegistry()
        val resource = registry.reserve(2L, "audio/wav", "metadata")
        registry.activate(resource.path, 2L)

        assertTrue(registry.retire(resource.path))
        assertFalse(registry.retire(resource.path))
        assertFalse(registry.isActive(resource.path))

        val another = registry.reserve(3L, "audio/wav", "another")
        registry.activate(another.path, 3L)
        registry.clear()
        registry.clear()

        assertEquals(0, registry.size())
        assertNull(registry.resolve(another.path))
        assertFalse(registry.isActive(another.path))
    }

    @Test
    fun reservationCountIsBounded() {
        val registry = DlnaTrackResourceRegistry()
        repeat(8) { registry.reserve(it.toLong(), "audio/wav", "track-$it") }
        assertEquals(8, registry.size())
        assertTrue(runCatching { registry.reserve(9L, "audio/wav", "overflow") }.isFailure)
    }

    @Test
    fun validatesGenerationMimeTypeAndMetadataBounds() {
        val registry = DlnaTrackResourceRegistry()

        assertTrue(runCatching { registry.reserve(-1L, "audio/wav", "") }.isFailure)
        assertTrue(runCatching { registry.reserve(0L, "", "") }.isFailure)
        assertTrue(runCatching {
            registry.reserve(0L, "audio/wav", "x".repeat(65_537))
        }.isFailure)
    }
}
