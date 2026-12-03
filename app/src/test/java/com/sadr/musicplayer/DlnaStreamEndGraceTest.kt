package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaStreamEndGraceTest {
    @Test
    fun doesNotFinishImmediatelyWhenAnItemEnds() {
        val grace = DlnaStreamEndGrace(3_000L)

        assertFalse(grace.shouldFinish(streamEnded = true, nowNanos = 10_000L))
        assertFalse(grace.shouldFinish(streamEnded = true, nowNanos = 12_999L))
        assertTrue(grace.shouldFinish(streamEnded = true, nowNanos = 13_000L))
    }

    @Test
    fun resumedNextItemCancelsEndDeadline() {
        val grace = DlnaStreamEndGrace(3_000L)

        assertFalse(grace.shouldFinish(streamEnded = true, nowNanos = 10_000L))
        assertFalse(grace.shouldFinish(streamEnded = false, nowNanos = 12_900L))
        assertFalse(grace.shouldFinish(streamEnded = true, nowNanos = 15_000L))
        assertTrue(grace.shouldFinish(streamEnded = true, nowNanos = 18_000L))
    }

    @Test
    fun zeroGraceFinishesAsSoonAsEndIsObserved() {
        val grace = DlnaStreamEndGrace(0L)

        assertTrue(grace.shouldFinish(streamEnded = true, nowNanos = 1L))
    }

    @Test
    fun rejectsNegativeGracePeriod() {
        assertTrue(runCatching { DlnaStreamEndGrace(-1L) }.isFailure)
    }
}
