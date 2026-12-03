package com.sadr.musicplayer

/**
 * Public result for a generation-pinned PCM read. GenerationChanged is a
 * normal track boundary, not a stream failure.
 */
sealed class DlnaTrackPcmReadResult {
    data class Packet(val bytes: ByteArray) : DlnaTrackPcmReadResult()
    object TimedOut : DlnaTrackPcmReadResult()
    object GenerationChanged : DlnaTrackPcmReadResult()
}

/** Generation-pinned PCM contract for one HTTP response per playlist item. */
interface DlnaTrackPcmSource : DlnaPcmStreamSource {
    fun currentPacketGeneration(): Long
    fun takePacketForGeneration(
        expectedGeneration: Long,
        timeoutMs: Long
    ): DlnaTrackPcmReadResult
}
