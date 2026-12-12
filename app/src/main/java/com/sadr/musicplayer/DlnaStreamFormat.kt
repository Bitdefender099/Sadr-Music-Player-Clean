package com.sadr.musicplayer

/**
 * Selects only formats the renderer explicitly advertises and that match the
 * tap's fixed 48 kHz, stereo PCM output.
 */
internal data class DlnaStreamFormat(
    val mimeType: String,
    val rawLpcm: Boolean
)

internal fun selectDlnaStreamFormat(protocols: List<DlnaProtocolInfo>): DlnaStreamFormat? {
    val httpGet = protocols.filter { it.protocol.equals("http-get", ignoreCase = true) }
    // Prefer native signed PCM when explicitly advertised. The Sony BDV-E880
    // accepts 48 kHz stereo L16, while the live WAV response has an unknown
    // final length and is less reliable with this renderer.
    val supports48kStereoL16 = httpGet.any { protocol ->
        val format = protocol.contentFormat.trim()
        format.substringBefore(';').equals("audio/L16", true) &&
            Regex("(?:^|;)\\s*rate\\s*=\\s*48000(?:;|$)", RegexOption.IGNORE_CASE).containsMatchIn(format) &&
            Regex("(?:^|;)\\s*channels\\s*=\\s*2(?:;|$)", RegexOption.IGNORE_CASE).containsMatchIn(format)
    }
    if (supports48kStereoL16) {
        return DlnaStreamFormat("audio/L16;rate=48000;channels=2", rawLpcm = true)
    }

    val supportsWav = httpGet.any {
        val format = it.contentFormat.substringBefore(';').trim()
        format == "*" || format.equals("audio/wav", true) || format.equals("audio/x-wav", true)
    }
    return if (supportsWav) DlnaStreamFormat("audio/wav", rawLpcm = false) else null
}

/** The tap emits little-endian PCM16; DLNA audio/L16 is signed big-endian PCM. */
internal fun pcm16LittleEndianToBigEndian(input: ByteArray): ByteArray {
    require(input.size % 2 == 0) { "PCM16 data must contain complete samples" }
    return ByteArray(input.size) { index ->
        val paired = index xor 1
        input[paired]
    }
}
