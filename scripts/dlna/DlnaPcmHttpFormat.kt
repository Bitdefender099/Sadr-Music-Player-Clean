package com.sadr.musicplayer

/** DLNA wire formats supported by the PCM HTTP endpoint. */
enum class DlnaPcmHttpFormat { WAV, L16 }

/** Keep the HTTP entity type identical to the format advertised in DIDL-Lite. */
internal fun dlnaPcmContentType(format: DlnaPcmHttpFormat): String = when (format) {
    DlnaPcmHttpFormat.WAV -> "audio/wav"
    DlnaPcmHttpFormat.L16 -> "audio/L16;rate=${DlnaPcmResampler.OUTPUT_SAMPLE_RATE};channels=${DlnaPcmResampler.OUTPUT_CHANNELS}"
}

private fun parseMimeParameters(contentFormat: String): Map<String, String> =
    contentFormat.substringAfter(';', "")
        .split(';')
        .mapNotNull { part ->
            val pair = part.trim().split('=', limit = 2)
            if (pair.size == 2) pair[0].trim().lowercase() to pair[1].trim() else null
        }.toMap()

/**
 * Explain why an advertised L16 entry cannot be selected for the current
 * fixed 48 kHz stereo tap. Missing channels means mono under DLNA's LPCM
 * MIME rules; rate must be explicitly advertised.
 */
private fun l16RejectionReason(info: DlnaProtocolInfo): String? {
    if (!info.protocol.equals("http-get", true) ||
        !info.contentFormat.substringBefore(';').equals("audio/L16", true)
    ) return null

    val params = parseMimeParameters(info.contentFormat)
    val rate = params["rate"]?.toIntOrNull()
    val channels = params["channels"]?.toIntOrNull() ?: 1
    val reasons = buildList {
        if (rate == null) add("sample rate is not advertised")
        else if (rate != DlnaPcmResampler.OUTPUT_SAMPLE_RATE) {
            add("advertises ${rate}Hz, but Nova currently outputs ${DlnaPcmResampler.OUTPUT_SAMPLE_RATE}Hz")
        }
        if (channels != DlnaPcmResampler.OUTPUT_CHANNELS) {
            add(
                if (params["channels"] == null) {
                    "channels is omitted (DLNA default is mono/1; Nova outputs stereo/2)"
                } else {
                    "advertises ${channels} channel(s), but Nova currently outputs ${DlnaPcmResampler.OUTPUT_CHANNELS}"
                }
            )
        }
    }
    return reasons.takeIf { it.isNotEmpty() }?.joinToString("; ")
}

/**
 * Select only a PCM representation explicitly compatible with the renderer.
 * Do not infer stereo support from a bare audio/L16 or LPCM profile token:
 * DLNA's LPCM MIME rules default an omitted channels parameter to mono, and
 * require the sample rate to be signalled.
 */
internal fun selectDlnaPcmHttpFormat(sinkProtocols: List<DlnaProtocolInfo>): DlnaPcmHttpFormat {
    val l16 = sinkProtocols.any { info ->
        info.protocol.equals("http-get", true) &&
            info.contentFormat.substringBefore(';').equals("audio/L16", true) &&
            parseMimeParameters(info.contentFormat).let { params ->
                params["rate"]?.toIntOrNull() == DlnaPcmResampler.OUTPUT_SAMPLE_RATE &&
                    (params["channels"]?.toIntOrNull() ?: 1) == DlnaPcmResampler.OUTPUT_CHANNELS
            }
    }
    if (l16) return DlnaPcmHttpFormat.L16

    // Some real renderers (including older Sony/Samsung firmware) expose only
    // audio/L16:DLNA.ORG_PN=LPCM and omit the mandatory rate/channels MIME
    // parameters. This is not a standards-complete capability declaration, so
    // keep it as a narrow compatibility fallback for the explicit LPCM profile
    // only. Nova still declares its actual 48 kHz stereo stream in Content-Type
    // and DIDL-Lite metadata. Never apply this to a bare audio/L16 entry.
    val profileOnlyL16 = sinkProtocols.any { info ->
        info.protocol.equals("http-get", true) &&
            info.contentFormat.substringBefore(';').equals("audio/L16", true) &&
            parseMimeParameters(info.contentFormat).let { params ->
                params["rate"] == null && params["channels"] == null
            } &&
            info.additionalInfo.split(';').any {
                it.trim().equals("DLNA.ORG_PN=LPCM", ignoreCase = true)
            }
    }
    if (profileOnlyL16) return DlnaPcmHttpFormat.L16

    val wav = sinkProtocols.any { info ->
        info.protocol.equals("http-get", true) &&
            (info.contentFormat.substringBefore(';').equals("audio/wav", true) ||
                info.contentFormat.substringBefore(';').equals("audio/x-wav", true))
    }
    if (wav) return DlnaPcmHttpFormat.WAV

    val advertised = sinkProtocols.joinToString(" || ") { info ->
        listOf(info.protocol, info.network, info.contentFormat, info.additionalInfo)
            .joinToString(":")
            .replace(Regex("\\s+"), " ")
            .take(256)
    }.ifBlank { "<empty Sink protocol list>" }.take(2048)
    val l16Reasons = sinkProtocols.mapNotNull { info ->
        l16RejectionReason(info)?.let { "${info.contentFormat}: $it" }
    }.distinct()
    val explanation = if (l16Reasons.isEmpty()) {
        "No explicitly supported audio/L16 stereo or WAV entry was found."
    } else {
        "LPCM entries were found but cannot safely match the current stereo stream: " +
            l16Reasons.joinToString(" | ")
    }
    throw IllegalArgumentException(
        "$explanation Parsed Sink entries: $advertised"
    )
}
