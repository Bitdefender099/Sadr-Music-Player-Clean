package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(UnstableApi::class)
class NovaAudioProcessorChainTest {
    @Test
    fun dlnaTapRunsAfterDspSoReceiverGetsProcessedPcm() {
        val dsp = ParametricEqAudioProcessor()
        val tap = DlnaPcmTapAudioProcessor()

        val chain = createNovaAudioProcessorChain(dsp, tap)

        assertSame(dsp, chain[0])
        assertSame(tap, chain[1])
    }
}
