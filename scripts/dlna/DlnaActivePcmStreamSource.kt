package com.sadr.musicplayer

/**
 * Stable HTTP-facing view of the currently active Rhythm player tap.
 * Rhythm swaps physical A/B players during crossfade, so the HTTP worker must
 * resolve the active tap for every read instead of retaining the old deck.
 */
class DlnaActivePcmStreamSource(
    private val activeTap: () -> DlnaPcmStreamSource
) : DlnaPcmStreamSource {
    override fun currentFormat(): DlnaPcmTapAudioProcessor.PcmFormat? =
        activeTap().currentFormat()

    override fun takePacket(timeoutMs: Long): ByteArray? =
        activeTap().takePacket(timeoutMs)

    override fun hasOverflowed(): Boolean =
        activeTap().hasOverflowed()

    override fun diagnosticSummary(): String = activeTap().diagnosticSummary()

    override fun isStreamEnded(): Boolean =
        activeTap().isStreamEnded()
}
