package com.sadr.musicplayer

/**
 * Delays terminal stream completion long enough for Media3 to flush and
 * configure the next queued media item. A resumed stream cancels the deadline.
 */
internal class DlnaStreamEndGrace(private val gracePeriodNanos: Long) {
    private var endedAtNanos: Long? = null

    init {
        require(gracePeriodNanos >= 0L)
    }

    fun shouldFinish(streamEnded: Boolean, nowNanos: Long): Boolean {
        if (!streamEnded) {
            reset()
            return false
        }
        val startedAt = endedAtNanos ?: nowNanos.also { endedAtNanos = it }
        return nowNanos - startedAt >= gracePeriodNanos
    }

    fun reset() {
        endedAtNanos = null
    }
}

/** Fires only after the first PCM packet has been successfully written to the renderer socket. */
internal class DlnaFirstPacketGate(private val onFirstPacketWritten: () -> Unit) {
    private val fired = java.util.concurrent.atomic.AtomicBoolean(false)
    fun onPacketWritten() {
        if (fired.compareAndSet(false, true)) onFirstPacketWritten()
    }
}
