package com.sadr.musicplayer

/** Minimal PCM source contract shared by the live post-DSP tap and HTTP transport. */
interface DlnaPcmStreamSource {
    fun currentFormat(): DlnaPcmTapAudioProcessor.PcmFormat?
    fun takePacket(timeoutMs: Long = 1500L): ByteArray?
    fun hasOverflowed(): Boolean
    fun diagnosticSummary(): String = "tapDiagnostics=unavailable"
    fun isStreamEnded(): Boolean
}
