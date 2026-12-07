package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistTrackSelectionTest {
    @Test
    fun resolveKeepsLibraryOrderRatherThanTapOrder() {
        assertEquals(
            listOf("uri-a", "uri-c"),
            PlaylistTrackSelection.resolve(
                listOf("uri-a", "uri-b", "uri-c"),
                linkedSetOf("uri-c", "uri-a")
            )
        )
    }

    @Test
    fun resolveSkipsStaleReferencesAndDuplicateLibraryEntries() {
        assertEquals(
            listOf("uri-a", "uri-b"),
            PlaylistTrackSelection.resolve(
                listOf("uri-a", "uri-a", "uri-b"),
                setOf("uri-a", "uri-b", "uri-from-old-library")
            )
        )
    }

    @Test
    fun resolveReturnsEmptyWhenNothingIsSelected() {
        assertEquals(emptyList<String>(), PlaylistTrackSelection.resolve(listOf("uri-a"), emptySet()))
    }
}
