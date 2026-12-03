package com.sadr.musicplayer

/**
 * Serializes access to the shared PCM queue when a renderer opens per-track
 * HTTP resources. A prefetched next-track GET may wait here, but it can never
 * consume packets until the previous response releases its lease.
 *
 * Resource activation and queue-generation validation are deliberately one
 * operation from the caller's point of view: the generation stored in the
 * reservation must equal the generation the PCM tap has just entered.
 */
internal class DlnaTrackStreamCoordinator(
    private val registry: DlnaTrackResourceRegistry = DlnaTrackResourceRegistry()
) : AutoCloseable {

    internal class Lease internal constructor(
        val resource: DlnaTrackResourceRegistry.Resource
    )

    private val monitor = java.lang.Object()
    private var activePath: String? = null
    private var activeLease: Lease? = null
    private var closed = false

    fun reserve(
        generation: Long,
        mimeType: String,
        metadata: String
    ): DlnaTrackResourceRegistry.Resource = synchronized(monitor) {
        check(!closed) { "Track stream coordinator is closed" }
        registry.reserve(generation, mimeType, metadata)
    }

    /**
     * Activates only a reservation bound to the generation now emitted by the
     * PCM tap. This prevents a stale pre-announced URL from becoming current.
     */
    fun activate(path: String, currentGeneration: Long): Boolean = synchronized(monitor) {
        if (closed) return false
        val resource = registry.resolve(path) ?: return false
        if (resource.generation != currentGeneration) return false
        if (registry.activate(path) == null) return false
        activePath = path
        monitor.notifyAll()
        true
    }

    /** Resolves a registered URL for HTTP HEAD/GET routing without granting a PCM lease. */
    fun resolveForHttp(path: String): DlnaTrackResourceRegistry.Resource? = synchronized(monitor) {
        if (closed) null else registry.resolve(path)
    }

    /**
     * Waits for activation and for the prior response to relinquish its single
     * consumer lease. Returns null for timeout, retirement, or shutdown.
     */
    fun acquire(path: String, timeoutMillis: Long): Lease? {
        require(timeoutMillis >= 0L) { "timeoutMillis cannot be negative" }
        val timeoutNanos = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val startedAt = System.nanoTime()
        synchronized(monitor) {
            while (!closed) {
                val resource = registry.resolve(path) ?: return null
                if (activePath == path && registry.isActive(path) && activeLease == null) {
                    return Lease(resource).also { activeLease = it }
                }
                val elapsed = System.nanoTime() - startedAt
                val remaining = timeoutNanos - elapsed
                if (remaining <= 0L) return null
                val millis = remaining / 1_000_000L
                val nanos = (remaining % 1_000_000L).toInt()
                monitor.wait(millis, nanos)
            }
        }
        return null
    }

    /** False immediately after another track becomes active or the session closes. */
    fun isCurrent(lease: Lease): Boolean = synchronized(monitor) {
        !closed &&
            activeLease === lease &&
            activePath == lease.resource.path &&
            registry.isActive(lease.resource.path)
    }

    /** Release is identity-checked so a stale handler cannot release a newer lease. */
    fun release(lease: Lease): Boolean = synchronized(monitor) {
        if (activeLease !== lease) return false
        activeLease = null
        monitor.notifyAll()
        true
    }

    fun retire(path: String): Boolean = synchronized(monitor) {
        val removed = registry.retire(path)
        if (activePath == path) activePath = null
        monitor.notifyAll()
        removed
    }

    override fun close() {
        synchronized(monitor) {
            if (closed) return
            closed = true
            activePath = null
            activeLease = null
            registry.clear()
            monitor.notifyAll()
        }
    }
}
