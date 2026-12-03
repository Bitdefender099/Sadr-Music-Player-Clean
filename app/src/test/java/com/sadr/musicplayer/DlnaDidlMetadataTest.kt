package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaDidlMetadataTest {
    @Test
    fun includesTitleArtistAlbumAndEscapesXmlValues() {
        val didl = buildDlnaDidlMetadata(
            mediaUrl = "http://192.168.1.8:8080/a?x=1&y=2",
            mimeType = "audio/wav",
            title = "A < B & C",
            artist = "Ebi & Friends",
            album = "Live <1990>"
        )

        assertTrue(didl.contains("<dc:title>A &lt; B &amp; C</dc:title>"))
        assertTrue(didl.contains("<upnp:artist>Ebi &amp; Friends</upnp:artist>"))
        assertTrue(didl.contains("<upnp:album>Live &lt;1990&gt;</upnp:album>"))
        assertTrue(didl.contains("http-get:*:audio/wav:*"))
        assertTrue(didl.contains("http://192.168.1.8:8080/a?x=1&amp;y=2"))
    }

    @Test
    fun omitsBlankOptionalTagsAndEscapesAttributeQuotes() {
        val didl = buildDlnaDidlMetadata(
            mediaUrl = "http://192.168.1.8/a",
            mimeType = "audio/wav",
            title = "Song",
            artist = "  ",
            album = null
        )

        assertFalse(didl.contains("<upnp:artist>"))
        assertFalse(didl.contains("<upnp:album>"))
        assertTrue(didl.contains("protocolInfo=\"http-get:*:audio/wav:*\""))
    }
}
