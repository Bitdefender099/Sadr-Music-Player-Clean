package com.sadr.musicplayer

/** DLNA wire formats supported by the PCM HTTP endpoint. */
enum class DlnaPcmHttpFormat { WAV, L16 }

/** Keep the HTTP entity type identical to the format advertised in DIDL-Lite. */
internal fun dlnaPcmContentType(format: DlnaPcmHttpFormat): String = when (format) {
    DlnaPcmHttpFormat.WAV -> "audio/wav"
    DlnaPcmHttpFormat.L16 -> "audio/L16;rate=${DlnaPcmResampler.OUTPUT_SAMPLE_RATE};channels=${DlnaPcmResampler.OUTPUT_CHANNELS}"
}

/**
 * Select only a PCM representation explicitly advertised by the renderer.
 * L16 parameters are part of its media type: accepting audio/L16 while
 * ignoring rate/channels can make SetAVTransportURI fail with UPnP 714.
 */
internal fun selectDlnaPcmHttpFormat(sinkProtocols: List<DlnaProtocolInfo>): DlnaPcmHttpFormat {
    val l16 = sinkProtocols.any { info ->
        info.protocol.equals("http-get", true) &&
            info.contentFormat.substringBefore(';').equals("audio/L16", true) &&
            info.contentFormat.substringAfter(';', "")
                .split(';')
                .mapNotNull { part ->
                    val pair = part.trim().split('=', limit = 2)
                    if (pair.size == 2) pair[0].trim().lowercase() to pair[1].trim() else null
                }.toMap().let { params ->
                    params["rate"]?.toIntOrNull() == DlnaPcmResampler.OUTPUT_SAMPLE_RATE &&
                        params["channels"]?.toIntOrNull() == DlnaPcmResampler.OUTPUT_CHANNELS
                }
    }
    if (l16) return DlnaPcmHttpFormat.L16

    val wav = sinkProtocols.any { info ->
        info.protocol.equals("http-get", true) &&
            (info.contentFormat.substringBefore(';').equals("audio/wav", true) ||
                info.contentFormat.substringBefore(';').equals("audio/x-wav", true))
    }
    val advertised = sinkProtocols.joinToString(" || ") { info ->
        listOf(info.protocol, info.network, info.contentFormat, info.additionalInfo)
            .joinToString(":")
            .replace(Regex("\\s+"), " ")
            .take(256)
    }.ifBlank { "<empty Sink protocol list>" }.take(2048)
    require(wav) {
        "The DLNA renderer did not advertise a PCM format compatible with ${DlnaPcmResampler.OUTPUT_SAMPLE_RATE}Hz stereo output; parsed Sink entries: $advertised"
    }
    return DlnaPcmHttpFormat.WAV
}
