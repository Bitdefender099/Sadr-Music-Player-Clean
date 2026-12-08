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

/** True only for the PCM byte layout and rate emitted by the current DLNA tap. */
internal fun isSupportedL16ContentFormat(contentFormat: String): Boolean {
    val parts = contentFormat.split(';')
    if (!parts.firstOrNull().orEmpty().trim().equals("audio/L16", ignoreCase = true)) return false
    val parameters = parts.drop(1).mapNotNull { part ->
        val separator = part.indexOf('=')
        if (separator <= 0) null
        else part.substring(0, separator).trim().lowercase(java.util.Locale.ROOT) to
            part.substring(separator + 1).trim().trim('"')
    }.toMap()
    return parameters["rate"] == "48000" && parameters["channels"] == "2"
}

/** Accept only formats for which the streaming server has a matching byte encoder. */
internal fun isSupportedDlnaStreamMimeType(mimeType: String): Boolean {
    val base = mimeType.substringBefore(';').trim()
    return base.equals("audio/wav", true) ||
        base.equals("audio/x-wav", true) ||
        isSupportedL16ContentFormat(mimeType)
}

internal fun selectDlnaStreamFormat(protocols: List<DlnaProtocolInfo>): DlnaStreamFormat? {
    val httpGet = protocols.filter { it.protocol.equals("http-get", ignoreCase = true) }

    // Prefer the receiver's explicit 48 kHz stereo LPCM profile. WAV is a
    // container fallback, not the preferred path for this PCM-processing tap.
    httpGet.firstOrNull { isSupportedL16ContentFormat(it.contentFormat) }?.let {
        return DlnaStreamFormat(
            mimeType = it.contentFormat.trim(),
            rawLpcm = true,
            additionalInfo = it.additionalInfo.ifBlank { "*" }
        )
    }

    // Preserve the advertised WAV MIME exactly: audio/x-wav is not audio/wav
    // for strict protocolInfo matching even if both use the same WAV payload.
    httpGet.firstOrNull {
        val base = it.contentFormat.substringBefore(';').trim()
        base.equals("audio/wav", true) || base.equals("audio/x-wav", true)
    }?.let {
        return DlnaStreamFormat(
            mimeType = it.contentFormat.trim(),
            rawLpcm = false,
            additionalInfo = it.additionalInfo.ifBlank { "*" }
        )
    }

    return httpGet.firstOrNull {
        it.contentFormat.substringBefore(';').trim() == "*"
    }?.let { DlnaStreamFormat("audio/wav", rawLpcm = false, additionalInfo = "*") }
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
