package com.sadr.musicplayer

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes every SOAP transport operation for one DLNA renderer session.
 * The session check happens after acquiring the lock, so commands queued by an
 * obsolete session are discarded instead of running after a newer session.
 */
internal class DlnaCommandGate {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock {
        block()
    }

    suspend fun executeIfCurrent(
        expectedSession: Long,
        currentSession: () -> Long,
        command: suspend () -> Unit
    ): Boolean = mutex.withLock {
        if (currentSession() != expectedSession) {
            false
        } else {
            command()
            true
        }
    }
}
