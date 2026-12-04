package com.sadr.musicplayer

import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Minimal, versionless snapshot of the user's last local-library playback session.
 * The folder URI is encoded so provider-specific URI strings cannot break delimiters.
 */
internal data class LibraryPlaybackSnapshot(
    val treeUri: String,
    val mediaItemIndex: Int,
    val positionMs: Long,
    val wasPlaying: Boolean,
    val repeatMode: Int = 0,
    val shuffleEnabled: Boolean = false
) {
    fun encode(): String {
        val encodedUri = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(treeUri.toByteArray(StandardCharsets.UTF_8))
        return listOf(
            encodedUri,
            mediaItemIndex.coerceAtLeast(0).toString(),
            positionMs.coerceAtLeast(0L).toString(),
            if (wasPlaying) "1" else "0",
            repeatMode.coerceIn(0, 2).toString(),
            if (shuffleEnabled) "1" else "0"
        ).joinToString("|")
    }

    companion object {
        fun decode(encoded: String?): LibraryPlaybackSnapshot? {
            if (encoded.isNullOrBlank()) return null
            return runCatching {
                val parts = encoded.split('|')
                require(parts.size == 6)
                val uri = String(
                    Base64.getUrlDecoder().decode(parts[0]),
                    StandardCharsets.UTF_8
                )
                require(uri.isNotBlank())
                val index = parts[1].toInt()
                val position = parts[2].toLong()
                require(index >= 0 && position >= 0L)
                require(parts[3] == "0" || parts[3] == "1")
                val repeat = parts[4].toInt()
                require(repeat in 0..2)
                require(parts[5] == "0" || parts[5] == "1")
                LibraryPlaybackSnapshot(
                    treeUri = uri,
                    mediaItemIndex = index,
                    positionMs = position,
                    wasPlaying = parts[3] == "1",
                    repeatMode = repeat,
                    shuffleEnabled = parts[5] == "1"
                )
            }.getOrNull()
        }
    }
}
