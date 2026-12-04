package com.sadr.musicplayer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaCommandGateTest {

    @Test
    fun commandsAreSerializedAndQueuedCommandsFromOldSessionsAreDropped() = runBlocking {
        val gate = DlnaCommandGate()
        var session = 11L
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val first = async {
            gate.executeIfCurrent(11L, { session }) {
                events += "first-start"
                firstEntered.complete(Unit)
                releaseFirst.await()
                events += "first-end"
            }
        }

        firstEntered.await()
        val second = async {
            secondStarted.complete(Unit)
            gate.executeIfCurrent(11L, { session }) {
                events += "stale-second"
            }
        }

        secondStarted.await()
        yield()
        session = 12L
        releaseFirst.complete(Unit)

        assertTrue(first.await())
        assertFalse(second.await())
        assertEquals(listOf("first-start", "first-end"), events)
    }

    @Test
    fun currentCommandsRunInSubmissionOrder() = runBlocking {
        val gate = DlnaCommandGate()
        val events = mutableListOf<String>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        val first = async {
            gate.executeIfCurrent(4L, { 4L }) {
                events += "first-start"
                firstEntered.complete(Unit)
                releaseFirst.await()
                events += "first-end"
            }
        }
        firstEntered.await()
        val second = async {
            gate.executeIfCurrent(4L, { 4L }) {
                events += "second"
            }
        }
        yield()
        releaseFirst.complete(Unit)

        assertTrue(first.await())
        assertTrue(second.await())
        assertEquals(listOf("first-start", "first-end", "second"), events)
    }
}
