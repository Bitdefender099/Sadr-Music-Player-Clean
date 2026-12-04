package com.sadr.musicplayer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Service-lifetime owner for DLNA command serialization and session fencing.
 * UI disposal may enqueue cleanup here without depending on a Compose scope.
 */
internal class DlnaSessionOwner(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    val commands = DlnaPlaybackCommandController()
    private val generation = AtomicLong(0L)

    fun currentSessionId(): Long = generation.get()

    fun advanceSession(): Long = generation.incrementAndGet()

    fun launchStop(
        expectedSessionId: Long,
        stop: suspend () -> Unit
    ): Job = scope.launch {
        commands.stop(expectedSessionId, ::currentSessionId, stop)
    }

    fun close() {
        scope.cancel()
    }
}
