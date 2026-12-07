package com.sadr.musicplayer

/**
 * Resolves a user's playlist selection against the current library.
 * Library order is preserved and stale or duplicate references are omitted.
 */
object PlaylistTrackSelection {
    fun resolve(libraryUris: List<String>, selectedUris: Set<String>): List<String> {
        if (libraryUris.isEmpty() || selectedUris.isEmpty()) return emptyList()
        return libraryUris.distinct().filter { it in selectedUris }
    }
}
