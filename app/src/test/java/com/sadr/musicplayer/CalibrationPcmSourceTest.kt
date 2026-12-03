package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationPcmSourceTest {
    @Test
    fun emitsFrameAligned48KhzStereoPcmAndStopsCleanly() {
        val source = CalibrationPcmSource(durationSeconds = 4, level = 0.12)
        try {
            val packet = source.takePacket(1000)
            assertNotNull(packet)
            assertEquals(0, packet!!.size % 4)
            assertEquals(1024 * 4, packet.size)
            assertEquals(48_000, source.currentFormat()?.sampleRate)
            assertEquals(2, source.currentFormat()?.channelCount)
            assertTrue(!source.hasOverflowed())
        } finally {
            source.close()
        }
        assertTrue(source.isStreamEnded())
    }


    @Test
    fun closingBeforeRendererConnectsDoesNotStartProducer() {
        val source = CalibrationPcmSource(durationSeconds = 4)
        source.close()
        assertTrue(source.isStreamEnded())
        assertEquals(null, source.takePacket(0))
        assertTrue(!source.hasOverflowed())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsafeCalibrationLevel() {
        CalibrationPcmSource(level = 0.8)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsQueueCapacityBeforeAllocation() {
        CalibrationPcmSource(queueCapacity = 193)
    }
}
