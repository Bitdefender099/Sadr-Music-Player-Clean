package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class M3uPlaylistCodecTest {
    @Test
    fun writeThenParsePreservesSafReferencesAndOrder() {
        val entries = listOf(
            M3uPlaylistCodec.Entry("content://media/external/audio/1", "Song A", "Artist A", 183_000),
            M3uPlaylistCodec.Entry("content://com.android.externalstorage.documents/document/primary%3AMusic%2Fb.flac", "Song B", durationMs = 240_500)
        )

        assertEquals(entries.map { it.reference }, M3uPlaylistCodec.parse(M3uPlaylistCodec.write(entries)))
    }

    @Test
    fun parseSkipsDirectivesBlanksAndBomAndNormalizesWindowsPaths() {
        val text = "\uFEFF#EXTM3U\r\n#EXTINF:180,Artist - Title\r\n\r\n/music/one.mp3\r\nC:\\\\Users\\\\me\\\\Music\\\\two.mp3\r\n"
        assertEquals(
            listOf("/music/one.mp3", "C:/Users/me/Music/two.mp3"),
            M3uPlaylistCodec.parse(text)
        )
    }

    @Test
    fun unknownReferencesAreSkippedWithoutGuessingByFilename() {
        val known = setOf("content://library/one", "content://library/two")
        assertEquals(
            listOf("content://library/two"),
            M3uPlaylistCodec.matchToLibrary(
                listOf("content://old-device/two", "content://library/two", "/music/unknown.mp3"),
                known
            )
        )
    }

    @Test
    fun writerUsesMinusOneWhenDurationIsUnknown() {
        val text = M3uPlaylistCodec.write(
            listOf(M3uPlaylistCodec.Entry("content://library/one", "Title", "Artist"))
        )
        assertEquals("#EXTINF:-1,Artist - Title", text.lineSequence().elementAt(1))
    }
}
