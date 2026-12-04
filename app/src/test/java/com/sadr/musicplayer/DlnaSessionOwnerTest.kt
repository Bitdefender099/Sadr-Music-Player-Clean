package com.sadr.musicplayer

import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaSessionOwnerTest {
    @Test
    fun disposalStopRunsWhenItsRetirementTokenIsStillCurrent() = runBlocking {
        val owner = DlnaSessionOwner(this)
        val retirementToken = owner.advanceSession()
        var stopped = false

        val cleanup: Job = owner.launchStop(retirementToken) { stopped = true }
        cleanup.join()

        assertTrue(stopped)
    }

    @Test
    fun queuedDisposalStopIsDroppedAfterANewerSessionStarts() = runBlocking {
        val owner = DlnaSessionOwner(this)
        val retirementToken = owner.advanceSession()
        var stopped = false
        lateinit var cleanup: Job

        owner.commands.withLock {
            cleanup = owner.launchStop(retirementToken) { stopped = true }
            owner.advanceSession()
        }
        cleanup.join()

        assertFalse(stopped)
    }
}
