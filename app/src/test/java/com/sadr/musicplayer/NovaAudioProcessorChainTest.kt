package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(UnstableApi::class)
class NovaAudioProcessorChainTest {
    @Test
    fun bothEqualizersRunBeforeVisualizerAndDlnaTap() {
        val graphicEq = GraphicEqAudioProcessor()
        val parametricEq = ParametricEqAudioProcessor()
        val visualizer = AmbientVisualizerAudioProcessor()
        val tap = DlnaPcmTapAudioProcessor()

        val chain = createNovaAudioProcessorChain(graphicEq, parametricEq, visualizer, tap)

        assertSame(graphicEq, chain[0])
        assertSame(parametricEq, chain[1])
        assertSame(visualizer, chain[2])
        assertSame(tap, chain[3])
    }
}
