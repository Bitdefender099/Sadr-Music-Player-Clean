package com.sadr.musicplayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DlnaActivePcmStreamSourceTest {
    private class FakePcmSource(
        private val sampleRate: Int,
        private val marker: ByteArray
    ) : DlnaPcmStreamSource {
        override fun currentFormat() =
            DlnaPcmTapAudioProcessor.PcmFormat(sampleRate, 2)

        override fun takePacket(timeoutMs: Long): ByteArray = marker
        override fun hasOverflowed(): Boolean = false
        override fun isStreamEnded(): Boolean = false
    }

    @Test
    fun resolvesTheCurrentPlayerTapAfterRhythmSwapsDecks() {
        val playerA = FakePcmSource(44_100, byteArrayOf(1, 2, 3, 4))
        val playerB = FakePcmSource(48_000, byteArrayOf(5, 6, 7, 8))
        var activeTap: DlnaPcmStreamSource = playerA
        val source = DlnaActivePcmStreamSource { activeTap }

        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(44_100, 2), source.currentFormat())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), source.takePacket())

        // The HTTP stream must resolve the new active source after an A/B deck swap.
        activeTap = playerB
        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2), source.currentFormat())
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), source.takePacket())
    }
}
