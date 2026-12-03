package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaFirstGetDeadlineTest {
    @Test
    fun deadlineDoesNotExpireBeforeTimeout() {
        val deadline = DlnaFirstGetDeadline(1_000L, 500L)
        assertFalse(deadline.isExpired(1_499L))
    }

    @Test
    fun deadlineExpiresAtExactTimeout() {
        val deadline = DlnaFirstGetDeadline(1_000L, 500L)
        assertTrue(deadline.isExpired(1_500L))
    }

    @Test
    fun deadlineExpiresAfterTimeout() {
        val deadline = DlnaFirstGetDeadline(1_000L, 500L)
        assertTrue(deadline.isExpired(1_501L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPositiveTimeout() {
        DlnaFirstGetDeadline(1_000L, 0L)
    }
}
