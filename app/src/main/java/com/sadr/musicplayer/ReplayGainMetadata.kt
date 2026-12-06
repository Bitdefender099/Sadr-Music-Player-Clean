package com.sadr.musicplayer

import kotlin.math.pow

/**
 * Parsed ReplayGain values. Values are kept in dB and linear sample peak form.
 * Missing or malformed tags remain null so playback can safely fall back to unity gain.
 */
data class ReplayGainMetadata(
    val trackGainDb: Float? = null,
    val trackPeak: Float? = null,
    val albumGainDb: Float? = null,
    val albumPeak: Float? = null
) {
    fun gainDb(useAlbumGain: Boolean = false): Float? =
        if (useAlbumGain) albumGainDb ?: trackGainDb else trackGainDb ?: albumGainDb

    fun peak(useAlbumGain: Boolean = false): Float? =
        if (useAlbumGain) albumPeak ?: trackPeak else trackPeak ?: albumPeak

    /**
     * Returns a linear multiplier, optionally preventing sample-peak clipping.
     * A missing gain tag deliberately produces 1x gain.
     */
    fun linearGain(
        useAlbumGain: Boolean = false,
        preventClipping: Boolean = true
    ): Float {
        val db = gainDb(useAlbumGain) ?: return 1f
        var multiplier = 10.0.pow((db / 20.0).toDouble()).toFloat()
        val samplePeak = peak(useAlbumGain)
        if (preventClipping && samplePeak != null && samplePeak > 0f) {
            multiplier = minOf(multiplier, 1f / samplePeak)
        }
        return multiplier.takeIf { it.isFinite() && it >= 0f } ?: 1f
    }

    fun toMediaId(identity: String = ""): String = listOf(
        trackGainDb, trackPeak, albumGainDb, albumPeak
    ).joinToString(",") { it?.takeIf(Float::isFinite)?.toString().orEmpty() }
        .let { "${identity}|sadr-replaygain:$it" }

    companion object {
        fun fromMediaId(mediaId: String?): ReplayGainMetadata {
            val payload = mediaId?.substringAfterLast("sadr-replaygain:", "")
                ?.takeIf { it.isNotEmpty() } ?: return ReplayGainMetadata()
            val values = payload.split(',')
            if (values.size != 4) return ReplayGainMetadata()
            fun number(index: Int): Float? = values[index].toFloatOrNull()?.takeIf(Float::isFinite)
            return ReplayGainMetadata(
                trackGainDb = number(0)?.takeIf { it in -60f..24f },
                trackPeak = number(1)?.takeIf { it > 0f && it <= 16f },
                albumGainDb = number(2)?.takeIf { it in -60f..24f },
                albumPeak = number(3)?.takeIf { it > 0f && it <= 16f }
            )
        }
        /**
         * Parses standard ReplayGain key/value comments from Vorbis comments or
         * ID3 TXXX descriptions. Keys are case-insensitive.
         */
        fun fromComments(comments: Iterable<Pair<String, String>>): ReplayGainMetadata {
            val values = comments
                .mapNotNull { (key, value) ->
                    val normalizedKey = key.trim().uppercase()
                    val normalizedValue = value.trim()
                    if (normalizedKey.isEmpty() || normalizedValue.isEmpty()) null
                    else normalizedKey to normalizedValue
                }
                .toMap()

            return ReplayGainMetadata(
                trackGainDb = parseGain(values["REPLAYGAIN_TRACK_GAIN"]),
                trackPeak = parsePeak(values["REPLAYGAIN_TRACK_PEAK"]),
                albumGainDb = parseGain(values["REPLAYGAIN_ALBUM_GAIN"]),
                albumPeak = parsePeak(values["REPLAYGAIN_ALBUM_PEAK"])
            )
        }

        private fun parseGain(value: String?): Float? {
            if (value == null) return null
            val numeric = value.trim().removeSuffix("dB").removeSuffix("DB").trim()
            val parsed = numeric.toFloatOrNull() ?: return null
            return parsed.takeIf { it.isFinite() && it in -60f..24f }
        }

        private fun parsePeak(value: String?): Float? {
            val parsed = value?.trim()?.toFloatOrNull() ?: return null
            return parsed.takeIf { it.isFinite() && it > 0f && it <= 16f }
        }
    }
}
