package com.sadr.musicplayer

/** Monotonic deadline for the renderer's first media GET request. */
internal class DlnaFirstGetDeadline(
    private val startedAtNanos: Long,
    private val timeoutNanos: Long
) {
    init {
        require(timeoutNanos > 0L)
    }

    fun isExpired(nowNanos: Long): Boolean = nowNanos - startedAtNanos >= timeoutNanos
}
