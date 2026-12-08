package com.sadr.musicplayer

/** Minimal PCM source contract shared by the live post-DSP tap and HTTP transport. */
interface DlnaPcmStreamSource {
    fun currentFormat(): DlnaPcmTapAudioProcessor.PcmFormat?
    fun takePacket(timeoutMs: Long = 1500L): ByteArray?
    fun hasOverflowed(): Boolean
    fun isStreamEnded(): Boolean
}


/** Resolves Rhythm's currently active A/B player tap on every read. */
class DlnaActivePcmStreamSource(
    private val activeTap: () -> DlnaPcmTapAudioProcessor
) : DlnaPcmStreamSource {
    override fun currentFormat(): DlnaPcmTapAudioProcessor.PcmFormat? =
        activeTap().currentFormat()

    override fun takePacket(timeoutMs: Long): ByteArray? =
        activeTap().takePacket(timeoutMs)

    override fun hasOverflowed(): Boolean = activeTap().hasOverflowed()

    override fun isStreamEnded(): Boolean = activeTap().isStreamEnded()
}
