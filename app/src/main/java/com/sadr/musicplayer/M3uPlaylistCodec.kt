package com.sadr.musicplayer

/**
 * Small, dependency-free M3U/M3U8 codec adapted from Resonate's MIT-licensed
 * M3U codec. Sadr stores SAF content URIs as references so playlists remain
 * compatible with Android's persisted folder permissions.
 *
 * Upstream: https://github.com/kimhabkhun/resonate
 * Upstream file: app/src/main/kotlin/com/resonate/player/data/m3u/M3uCodec.kt
 * Upstream revision: c3320bc1683cb73148ee36de14b221a193c8a4fd
 */
internal object M3uPlaylistCodec {
    data class Entry(
        val reference: String,
        val title: String,
        val artist: String? = null,
        val durationMs: Long? = null
    )

    fun write(entries: List<Entry>): String = buildString {
        append("#EXTM3U\\n")
        entries.forEach { entry ->
            val seconds = entry.durationMs?.takeIf { it >= 0L }?.div(1_000L) ?: -1L
            val label = buildString {
                if (!entry.artist.isNullOrBlank()) append(entry.artist).append(" - ")
                append(entry.title.ifBlank { entry.reference })
            }
            append("#EXTINF:").append(seconds).append(',').append(label).append('\\n')
            append(entry.reference).append('\\n')
        }
    }

    /** Returns ordered references, skipping blank lines and M3U directives. */
    fun parse(text: String): List<String> = text.lineSequence()
        .map { it.trim().removePrefix("\uFEFF") }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            if (line.matches(Regex("^[A-Za-z]:[\\\\/].*"))) line.replace('\\\\', '/')
            else line
        }
        .toList()

    /** Keeps only exact references present in the selected library. */
    fun matchToLibrary(references: List<String>, availableReferences: Set<String>): List<String> =
        references.filter { it in availableReferences }
}
