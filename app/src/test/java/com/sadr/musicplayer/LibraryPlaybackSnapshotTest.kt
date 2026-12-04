package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPlaybackSnapshotTest {
    @Test
    fun roundTripsFolderUriAndPlaybackState() {
        val original = LibraryPlaybackSnapshot(
            treeUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic",
            mediaItemIndex = 12,
            positionMs = 183_450L,
            wasPlaying = true,
            repeatMode = 2,
            shuffleEnabled = true
        )

        assertEquals(original, LibraryPlaybackSnapshot.decode(original.encode()))
    }

    @Test
    fun uriContainingDelimiterAndUnicodeRoundTripsSafely() {
        val original = LibraryPlaybackSnapshot(
            treeUri = "content://provider/tree/Music|آهنگ/🎵",
            mediaItemIndex = 0,
            positionMs = 0L,
            wasPlaying = false
        )

        assertEquals(original, LibraryPlaybackSnapshot.decode(original.encode()))
    }

    @Test
    fun invalidOrCorruptSnapshotsAreRejected() {
        assertNull(LibraryPlaybackSnapshot.decode(null))
        assertNull(LibraryPlaybackSnapshot.decode(""))
        assertNull(LibraryPlaybackSnapshot.decode("bad|snapshot"))
        assertNull(LibraryPlaybackSnapshot.decode("%%%|1|2|1|0|0"))
        assertNull(LibraryPlaybackSnapshot.decode("dXJp| -1|2|1|0|0"))
        assertNull(LibraryPlaybackSnapshot.decode("dXJp|1|-2|1|0|0"))
        assertNull(LibraryPlaybackSnapshot.decode("dXJp|1|2|x|0|0"))
    }

    @Test
    fun encodeClampsPlaybackValuesToSafeRanges() {
        val encoded = LibraryPlaybackSnapshot(
            treeUri = "content://provider/tree/music",
            mediaItemIndex = -4,
            positionMs = -8L,
            wasPlaying = false,
            repeatMode = 99
        ).encode()
        val decoded = LibraryPlaybackSnapshot.decode(encoded)

        assertTrue(decoded != null)
        assertEquals(0, decoded?.mediaItemIndex)
        assertEquals(0L, decoded?.positionMs)
        assertEquals(2, decoded?.repeatMode)
        assertFalse(decoded?.wasPlaying ?: true)
    }
}
