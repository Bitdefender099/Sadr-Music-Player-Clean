package com.sadr.musicplayer

/** DLNA wire formats supported by the PCM HTTP endpoint. */
enum class DlnaPcmHttpFormat { WAV, L16 }

/** Keep the HTTP entity type identical to the format advertised in DIDL-Lite. */
internal fun dlnaPcmContentType(format: DlnaPcmHttpFormat): String = when (format) {
    DlnaPcmHttpFormat.WAV -> "audio/wav"
    DlnaPcmHttpFormat.L16 -> "audio/L16;rate=${DlnaPcmResampler.OUTPUT_SAMPLE_RATE};channels=${DlnaPcmResampler.OUTPUT_CHANNELS}"
}
