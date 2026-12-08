package com.sadr.musicplayer

/**
 * Selects only formats the renderer explicitly advertises and that match the
 * tap's fixed 48 kHz, stereo PCM output.
 */
internal data class DlnaStreamFormat(
    val mimeType: String,
    val rawLpcm: Boolean,
    /** Fourth protocolInfo field exactly as the renderer advertised it (for example DLNA.ORG_PN=LPCM). */
    val additionalInfo: String = "*"
)

internal fun selectDlnaStreamFormat(protocols: List<DlnaProtocolInfo>): DlnaStreamFormat? {
    val httpGet = protocols.filter { it.protocol.equals("http-get", ignoreCase = true) }
    fun baseFormat(info: DlnaProtocolInfo) = info.contentFormat.substringBefore(';').trim()

    // 1) Explicit WAV, 2) explicit 48 kHz stereo L16, 3) wildcard sink (least trusted).
    httpGet.firstOrNull {
        baseFormat(it).equals("audio/wav", true) || baseFormat(it).equals("audio/x-wav", true)
    }?.let { return DlnaStreamFormat("audio/wav", rawLpcm = false, additionalInfo = it.additionalInfo.ifBlank { "*" }) }

    httpGet.firstOrNull { protocol ->
        val format = protocol.contentFormat.trim()
        format.substringBefore(';').equals("audio/L16", true) &&
            Regex("(?:^|;)\\s*rate\\s*=\\s*48000(?:;|$)", RegexOption.IGNORE_CASE).containsMatchIn(format) &&
            Regex("(?:^|;)\\s*channels\\s*=\\s*2(?:;|$)", RegexOption.IGNORE_CASE).containsMatchIn(format)
    }?.let {
        return DlnaStreamFormat(
            "audio/L16;rate=48000;channels=2", rawLpcm = true,
            additionalInfo = it.additionalInfo.ifBlank { "*" }
        )
    }

    return httpGet.firstOrNull { baseFormat(it) == "*" }
        ?.let { DlnaStreamFormat("audio/wav", rawLpcm = false, additionalInfo = "*") }
}

/** Fourth protocolInfo field to advertise for a served MIME type, taken from the renderer's own sink list. */
internal fun dlnaAdditionalInfoFor(protocols: List<DlnaProtocolInfo>, mimeType: String): String =
    selectDlnaStreamFormat(protocols)?.takeIf { it.mimeType.equals(mimeType, true) }?.additionalInfo ?: "*"

/** Human-readable meaning of the AVTransport/UPnP error codes seen when a renderer refuses a resource. */
internal fun describeUpnpErrorCode(code: Int): String? = when (code) {
    701 -> "Transition not available"
    714 -> "Illegal MIME-type (renderer rejected the resource format in protocolInfo)"
    715 -> "Content busy"
    716 -> "Resource not found"
    718 -> "Invalid InstanceID"
    else -> null
}

/** The tap emits little-endian PCM16; DLNA audio/L16 is signed big-endian PCM. */
internal fun pcm16LittleEndianToBigEndian(input: ByteArray): ByteArray {
    require(input.size % 2 == 0) { "PCM16 data must contain complete samples" }
    return ByteArray(input.size) { index ->
        val paired = index xor 1
        input[paired]
    }
}
