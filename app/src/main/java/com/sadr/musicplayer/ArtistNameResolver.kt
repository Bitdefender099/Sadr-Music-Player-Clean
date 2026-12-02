package com.sadr.musicplayer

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
        val tagKey = cleaned.lowercase()
            .replace(Regex("[\\p{Punct}\\s]+"), "")
        val fileTokens = fileName.substringBeforeLast('.')
            .lowercase()
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() }

        // Filename aliases can recover known artists even when ID3 artist tags are wrong.
        val moeinAliases = listOf("moein", "moeen", "moin", "معين", "معین")
        val hayedehAliases = listOf("hayedeh", "haydeh", "haideh", "هایده")
        val ebiAliases = listOf("ebi", "abie", "ابی")
        return when {
            moeinAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "معین" else "Moein"
            hayedehAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "هایده" else "Hayedeh"
            ebiAliases.any { tagKey == it || it in fileTokens } ->
                if (language == "fa") "ابی" else "Ebi"
            cleaned.isNotBlank() -> cleaned
            else -> unknownArtistLabel
        }
    }
}
