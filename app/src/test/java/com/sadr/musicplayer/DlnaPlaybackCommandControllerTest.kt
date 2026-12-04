package com.sadr.musicplayer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaPlaybackCommandControllerTest {
    @Test
    fun completePlaybackCommandPathIsOrdered() = runBlocking {
        val controller = DlnaPlaybackCommandController()
        var session = 7L
        var transition = 1L
        val events = mutableListOf<String>()
        val currentSession = { session }
        val currentTransition = { transition }

        assertTrue(controller.start(7L, currentSession,
            setUri = { events += "start-uri" }, play = { events += "start-play" }))
        assertTrue(controller.pause(7L, currentSession) { events += "pause" })
        assertTrue(controller.resume(7L, currentSession) { events += "resume" })
        assertTrue(controller.seek(7L, currentSession,
            setUri = { events += "seek-uri" }, play = { events += "seek-play" }))
        transition++
        assertTrue(controller.transition(7L, 2L, currentSession, currentTransition,
            setUri = { events += "next-uri" }, play = { events += "next-play" }))
        assertTrue(controller.stop(7L, currentSession) { events += "stop" })

        assertEquals(listOf("start-uri", "start-play", "pause", "resume",
            "seek-uri", "seek-play", "next-uri", "next-play", "stop"), events)
    }

    @Test
    fun sessionOrTransitionChangedBetweenSetUriAndPlaySuppressesStalePlay() = runBlocking {
        val controller = DlnaPlaybackCommandController()
        var session = 3L
        var transition = 9L
        val events = mutableListOf<String>()

        assertFalse(controller.start(3L, { session },
            setUri = { events += "start-uri"; session = 4L },
            play = { events += "stale-start-play" }))
        assertFalse(controller.transition(4L, 9L, { session }, { transition },
            setUri = { events += "next-uri"; transition = 10L },
            play = { events += "stale-next-play" }))
        assertEquals(listOf("start-uri", "next-uri"), events)
    }

    @Test
    fun commandsFromRetiredSessionAreDroppedAfterCurrentCommandReleasesGate() = runBlocking {
        val controller = DlnaPlaybackCommandController()
        var session = 11L
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val first = async {
            controller.start(11L, { session },
                setUri = { events += "first-uri"; entered.complete(Unit); release.await() },
                play = { events += "first-play" })
        }
        entered.await()
        val staleStop = async {
            controller.stop(11L, { session }) { events += "stale-stop" }
        }
        yield()
        session = 12L
        release.complete(Unit)

        assertFalse(first.await())
        assertFalse(staleStop.await())
        assertEquals(listOf("first-uri"), events)
    }

    @Test
    fun actualTransitionGateDropsQueuedWorkWhenTrackChanges() = runBlocking {
        val controller = DlnaPlaybackCommandController()
        var session = 21L
        var transition = 4L
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val first = async {
            controller.withLock {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        val staleTransition = async {
            controller.withTransition(
                session,
                4L,
                { session },
                { transition }
            ) {
                events += "stale-transition"
            }
        }
        yield()
        transition = 5L
        release.complete(Unit)

        first.await()
        assertFalse(staleTransition.await())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun actualTransitionGateDropsWorkFromRetiredSession() = runBlocking {
        val controller = DlnaPlaybackCommandController()
        var session = 31L
        var transition = 8L
        val events = mutableListOf<String>()

        session = 32L
        assertFalse(
            controller.withTransition(
                31L,
                8L,
                { session },
                { transition }
            ) {
                events += "stale-session-transition"
            }
        )
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun simultaneousCommandsNeverInterleave() = runBlocking {
        val controller = DlnaPlaybackCommandController()
        val events = mutableListOf<String>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val start = async {
            controller.start(5L, { 5L },
                setUri = { events += "uri"; entered.complete(Unit); release.await() },
                play = { events += "play" })
        }
        entered.await()
        val pause = async { controller.pause(5L, { 5L }) { events += "pause" } }
        yield()
        release.complete(Unit)

        assertTrue(start.await())
        assertTrue(pause.await())
        assertEquals(listOf("uri", "play", "pause"), events)
    }
}
