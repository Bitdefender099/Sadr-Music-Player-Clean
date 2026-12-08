package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Test

class DlnaActivePcmStreamSourceTest {
    @Test
    fun resolvesTheCurrentPlayerTapAfterRhythmSwapsDecks() {
        val playerA = DlnaPcmTapAudioProcessor()
        val playerB = DlnaPcmTapAudioProcessor()
        playerA.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        playerB.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))

        var activeTap = playerA
        val source = DlnaActivePcmStreamSource { activeTap }
        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(44_100, 2), source.currentFormat())

        // The HTTP stream must follow Rhythm's active A/B deck after a swap.
        activeTap = playerB
        assertEquals(DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2), source.currentFormat())

        playerA.close()
        playerB.close()
    }
}
