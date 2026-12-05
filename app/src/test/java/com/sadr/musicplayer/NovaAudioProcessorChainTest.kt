package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(UnstableApi::class)
class NovaAudioProcessorChainTest {
    @Test
    fun dlnaTapRunsAfterDspSoReceiverGetsProcessedPcm() {
        val dsp = ParametricEqAudioProcessor()
        val visualizer = AmbientVisualizerAudioProcessor()
        val tap = DlnaPcmTapAudioProcessor()

        val chain = createNovaAudioProcessorChain(dsp, visualizer, tap)

        assertSame(dsp, chain[0])
        assertSame(visualizer, chain[1])
        assertSame(tap, chain[2])
    }
}
