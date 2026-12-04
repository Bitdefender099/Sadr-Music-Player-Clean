package com.sadr.musicplayer

/**
 * Serializes the renderer command lifecycle for a DLNA playback session.
 * PCM tap and HTTP server ownership remain with the playback screen/service.
 */
internal class DlnaPlaybackCommandController(
    private val gate: DlnaCommandGate = DlnaCommandGate()
) {
    suspend fun <T> withLock(block: suspend () -> T): T = gate.withLock(block)

    suspend fun withSession(
        sessionId: Long,
        currentSession: () -> Long,
        command: suspend () -> Unit
    ): Boolean = gate.executeIfCurrent(sessionId, currentSession, command)

    suspend fun withTransition(
        sessionId: Long,
        transitionId: Long,
        currentSession: () -> Long,
        currentTransition: () -> Long,
        command: suspend () -> Unit
    ): Boolean = gate.withLock {
        if (!isCurrent(sessionId, transitionId, currentSession, currentTransition)) false
        else {
            command()
            true
        }
    }

    suspend fun start(
        sessionId: Long,
        currentSession: () -> Long,
        setUri: suspend () -> Unit,
        play: suspend () -> Unit
    ): Boolean = setUriAndPlay(sessionId, currentSession, setUri, play)

    suspend fun transition(
        sessionId: Long,
        transitionId: Long,
        currentSession: () -> Long,
        currentTransition: () -> Long,
        setUri: suspend () -> Unit,
        play: suspend () -> Unit
    ): Boolean = gate.withLock {
        if (!isCurrent(sessionId, transitionId, currentSession, currentTransition)) {
            return@withLock false
        }
        setUri()
        if (!isCurrent(sessionId, transitionId, currentSession, currentTransition)) {
            return@withLock false
        }
        play()
        true
    }

    suspend fun seek(
        sessionId: Long,
        currentSession: () -> Long,
        setUri: suspend () -> Unit,
        play: suspend () -> Unit
    ): Boolean = setUriAndPlay(sessionId, currentSession, setUri, play)

    suspend fun pause(
        sessionId: Long,
        currentSession: () -> Long,
        pause: suspend () -> Unit
    ): Boolean = withSession(sessionId, currentSession, pause)

    suspend fun resume(
        sessionId: Long,
        currentSession: () -> Long,
        play: suspend () -> Unit
    ): Boolean = withSession(sessionId, currentSession, play)

    suspend fun stop(
        sessionId: Long,
        currentSession: () -> Long,
        stop: suspend () -> Unit
    ): Boolean = withSession(sessionId, currentSession, stop)

    private suspend fun setUriAndPlay(
        sessionId: Long,
        currentSession: () -> Long,
        setUri: suspend () -> Unit,
        play: suspend () -> Unit
    ): Boolean = gate.withLock {
        if (currentSession() != sessionId) return@withLock false
        setUri()
        if (currentSession() != sessionId) return@withLock false
        play()
        true
    }

    private fun isCurrent(
        sessionId: Long,
        transitionId: Long,
        currentSession: () -> Long,
        currentTransition: () -> Long
    ): Boolean = currentSession() == sessionId && currentTransition() == transitionId
}
