package com.sadr.musicplayer

import java.util.Locale

/**
 * Identifies likely audio-library entries. This is discovery only, not a decoder
 * capability claim; actual playback support is decided by the active decoder.
 */
internal object AudioFileDiscovery {
    private val supportedExtensions = setOf(
        "mp3", "flac", "wav", "wave", "m4a", "m4b", "m4p",
        "aac", "adts", "ogg", "oga", "opus", "wma", "asf",
        "aiff", "aif", "aifc", "ape", "alac", "wv", "wavpack",
        "tta", "tak", "mpc", "mpp", "mp+", "shn",
        "dsf", "dff", "dsd",
        "ac3", "eac3", "ec3", "dts", "dtshd", "thd",
        "truehd", "amr", "awb", "3ga", "3gp", "au", "snd",
        "caf", "mka", "mkv", "webm",
        "pcm", "raw", "mid", "midi", "xmf", "mxmf",
        "rtttl", "rtx", "ota", "imy"
    )

    fun isAudioCandidate(displayName: String, mimeType: String): Boolean {
        val normalizedMime = mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (normalizedMime.startsWith("audio/")) return true

        val extension = displayName.substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
        return extension in supportedExtensions
    }
}
