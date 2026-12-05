package com.sadr.musicplayer

import java.util.Locale

/** Offline-first artist alias normalizer. This is metadata/name matching, not audio fingerprinting. */
internal object ArtistNameResolver {
    fun resolve(
        rawArtist: String?,
        fileName: String,
        unknownArtistLabel: String,
        language: String
    ): String {
        val cleaned = rawArtist.orEmpty()
            .trim()
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace(Regex("\\s+"), " ")
        val tagKey = cleaned.lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}\\s]+"), "")
        val fileTokens = fileName.substringBeforeLast('.')
            .lowercase(Locale.ROOT)
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() }

        // Match complete aliases only, so names such as "Yasmin" are not mistaken for Yas.
        val moeinAliases = listOf("moein", "moeen", "moin", "معين", "معین")
        val hayedehAliases = listOf("hayedeh", "haydeh", "haideh", "هایده", "هايده")
        val ebiAliases = listOf("ebi", "abie", "ابی")
        val ghomayshiAliases = listOf("ghomayshi", "ghomaishi", "ghomayshy", "ghomaysi", "قمیشی", "قميشي")
        val shadmehrAliases = listOf("shadmehr", "shadmehraghili", "شادمهر", "شادمهرعقیلی")
        val yasAliases = listOf("yas", "یاس", "ياس")
        return when {
            moeinAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "معین" else "Moein"
            hayedehAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "هایده" else "Hayedeh"
            ebiAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "ابی" else "Ebi"
            ghomayshiAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "قمیشی" else "Ghomayshi"
            shadmehrAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "شادمهر" else "Shadmehr"
            yasAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "یاس" else "Yas"
            cleaned.isNotBlank() -> cleaned
            else -> unknownArtistLabel
        }
    }
}
