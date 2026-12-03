package com.sadr.musicplayer

/**
 * Generation-pinned PCM contract for one HTTP response per playlist item.
 * Implementations must wake a pinned reader when the generation changes.
 */
internal interface DlnaTrackPcmSource : DlnaPcmStreamSource {
    fun currentPacketGeneration(): Long
    fun takePacketForGeneration(
        expectedGeneration: Long,
        timeoutMs: Long
    ): DlnaGenerationPacketQueue.GenerationPollResult
}
