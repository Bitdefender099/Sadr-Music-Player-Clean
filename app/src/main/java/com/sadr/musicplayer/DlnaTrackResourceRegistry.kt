package com.sadr.musicplayer

import java.util.UUID

/**
 * Thread-safe registry for distinct HTTP resources reserved per playlist item.
 *
 * A renderer may request the next URI before playback reaches that item, so
 * reservation and activation are deliberately separate operations. The HTTP
 * server can resolve both the current resource and a pre-announced next one.
 *
 * This registry owns resource identity only; it does not start sockets, consume
 * PCM, or claim that a renderer supports gapless/SetNextAVTransportURI playback.
 */
internal class DlnaTrackResourceRegistry {
    internal data class Resource(
        val path: String,
        val generation: Long,
        val mimeType: String,
        val metadata: String
    )

    private val resources = LinkedHashMap<String, Resource>()
    private var activePath: String? = null

    @Synchronized
    fun reserve(
        generation: Long,
        mimeType: String,
        metadata: String
    ): Resource {
        require(generation >= 0L) { "Initial packet generation cannot be negative" }
        check(resources.size < MAX_RESOURCES) { "Too many reserved DLNA track resources" }
        require(mimeType.isNotBlank() && mimeType.length <= MAX_MIME_TYPE_LENGTH) {
            "Track MIME type is invalid"
        }
        require(metadata.length <= MAX_METADATA_LENGTH) {
            "Track metadata exceeds the resource limit"
        }

        var path: String
        do {
            path = "/track/" + UUID.randomUUID().toString().replace("-", "")
        } while (resources.containsKey(path))

        return Resource(path, generation, mimeType, metadata).also {
            resources[path] = it
        }
    }

    /** Resolve an exact origin-form HTTP target; query strings are not accepted. */
    @Synchronized
    fun resolve(requestTarget: String): Resource? {
        if (!requestTarget.startsWith("/track/") ||
            requestTarget.length != TRACK_PATH_LENGTH ||
            requestTarget.any { it.code <= 32 || it.code >= 127 }
        ) return null
        return resources[requestTarget]
    }

    /**
     * Make a reserved resource current. The previously active reservation is
     * retired atomically; an already-running handler may retain its own snapshot.
     */
    @Synchronized
    fun activate(path: String, packetGeneration: Long): Resource? {
        require(packetGeneration >= 0L) { "Packet generation cannot be negative" }
        val reserved = resources[path] ?: return null
        val previous = activePath
        if (previous != null && previous != path) resources.remove(previous)
        // The URL identifies a playlist item. Packet generations can change on
        // seek, so bind the live queue epoch only when this item becomes active.
        val active = reserved.copy(generation = packetGeneration)
        resources[path] = active
        activePath = path
        return active
    }

    @Synchronized
    fun isActive(path: String): Boolean = activePath == path

    @Synchronized
    fun retire(path: String): Boolean {
        val removed = resources.remove(path) != null
        if (activePath == path) activePath = null
        return removed
    }

    @Synchronized
    fun clear() {
        resources.clear()
        activePath = null
    }

    @Synchronized
    fun size(): Int = resources.size

    private companion object {
        const val MAX_MIME_TYPE_LENGTH = 128
        const val MAX_METADATA_LENGTH = 65_536
        const val TRACK_PATH_LENGTH = 39 // "/track/" + 32 hexadecimal UUID characters
        const val MAX_RESOURCES = 8
    }
}
