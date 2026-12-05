package com.sadr.musicplayer

import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

/**
 * Local-only listening profile. No track audio, filenames, or listening history leaves the device.
 * Tone preferences are explicit user feedback, not guesses from a singer's identity.
 */
internal data class ToneTaste(
    val bass: Float = 0f,
    val warmth: Float = 0f,
    val vocalPresence: Float = 0f,
    val treble: Float = 0f
) {
    fun adjusted(feedback: ToneFeedback, step: Float = 0.35f): ToneTaste {
        require(step.isFinite() && step in 0.05f..1f)
        return when (feedback) {
            ToneFeedback.MORE_BASS -> copy(bass = (bass + step).coerceIn(-3f, 3f))
            ToneFeedback.LESS_BASS -> copy(bass = (bass - step).coerceIn(-3f, 3f))
            ToneFeedback.WARMER -> copy(warmth = (warmth + step).coerceIn(-3f, 3f))
            ToneFeedback.COOLER -> copy(warmth = (warmth - step).coerceIn(-3f, 3f))
            ToneFeedback.CLEARER_VOCALS -> copy(vocalPresence = (vocalPresence + step).coerceIn(-3f, 3f))
            ToneFeedback.SOFTER_VOCALS -> copy(vocalPresence = (vocalPresence - step).coerceIn(-3f, 3f))
            ToneFeedback.MORE_DETAIL -> copy(treble = (treble + step).coerceIn(-3f, 3f))
            ToneFeedback.LESS_TREBLE -> copy(treble = (treble - step).coerceIn(-3f, 3f))
        }
    }

    fun isValid(): Boolean = listOf(bass, warmth, vocalPresence, treble)
        .all { it.isFinite() && it in -3f..3f }
}

internal enum class ToneFeedback {
    MORE_BASS, LESS_BASS, WARMER, COOLER,
    CLEARER_VOCALS, SOFTER_VOCALS, MORE_DETAIL, LESS_TREBLE
}

internal enum class ListeningEvent { PLAYED, COMPLETED, SKIPPED, LIKED, DISLIKED, REPLAYED }

internal data class ArtistListeningStats(
    val artist: String,
    val plays: Int = 0,
    val completions: Int = 0,
    val skips: Int = 0,
    val likes: Int = 0,
    val dislikes: Int = 0,
    val replays: Int = 0
) {
    val preferenceScore: Float
        get() = (plays * 0.15f + completions * 1.2f + likes * 2.5f +
            replays * 0.8f - skips * 0.9f - dislikes * 2.5f)
            .coerceIn(-1000f, 1000f)

    fun record(event: ListeningEvent): ArtistListeningStats = when (event) {
        ListeningEvent.PLAYED -> copy(plays = (plays + 1).coerceAtMost(1_000_000))
        ListeningEvent.COMPLETED -> copy(completions = (completions + 1).coerceAtMost(1_000_000))
        ListeningEvent.SKIPPED -> copy(skips = (skips + 1).coerceAtMost(1_000_000))
        ListeningEvent.LIKED -> copy(likes = (likes + 1).coerceAtMost(1_000_000))
        ListeningEvent.DISLIKED -> copy(dislikes = (dislikes + 1).coerceAtMost(1_000_000))
        ListeningEvent.REPLAYED -> copy(replays = (replays + 1).coerceAtMost(1_000_000))
    }
}

internal data class LocalTasteProfile(
    val tone: ToneTaste = ToneTaste(),
    val artists: Map<String, ArtistListeningStats> = emptyMap()
) {
    fun record(artistName: String?, event: ListeningEvent): LocalTasteProfile {
        val key = artistName.normalizedArtistKey() ?: return this
        val current = artists[key] ?: ArtistListeningStats(key)
        return copy(artists = artists + (key to current.record(event)))
    }

    fun feedback(feedback: ToneFeedback): LocalTasteProfile = copy(tone = tone.adjusted(feedback))

    fun favoriteArtists(limit: Int = 10): List<ArtistListeningStats> =
        artists.values.sortedWith(
            compareByDescending<ArtistListeningStats> { it.preferenceScore }
                .thenByDescending { it.plays }
                .thenBy { it.artist }
        ).take(limit.coerceIn(0, 50))
}

private fun String?.normalizedArtistKey(): String? = this
    ?.trim()
    ?.replace(Regex("\\s+"), " ")
    ?.takeIf { it.isNotBlank() && it.length <= 80 && it.none(Char::isISOControl) }
    ?.lowercase(Locale.ROOT)

/** Compact, versioned and corruption-tolerant local persistence format. */
internal object LocalTasteProfileCodec {
    private const val VERSION = "taste1"
    private const val MAX_ARTISTS = 500

    fun encode(profile: LocalTasteProfile): String {
        require(profile.tone.isValid())
        require(profile.artists.size <= MAX_ARTISTS)
        val tone = listOf(
            profile.tone.bass, profile.tone.warmth,
            profile.tone.vocalPresence, profile.tone.treble
        ).joinToString(",")
        val artists = profile.artists.values.sortedBy { it.artist }.joinToString(";") { item ->
            val name = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(item.artist.toByteArray(StandardCharsets.UTF_8))
            listOf(name, item.plays, item.completions, item.skips, item.likes, item.dislikes, item.replays)
                .joinToString(",")
        }
        return "$VERSION|$tone|$artists"
    }

    fun decode(encoded: String?): LocalTasteProfile? {
        if (encoded.isNullOrBlank() || encoded.length > 100_000) return null
        return runCatching {
            val parts = encoded.split('|')
            require(parts.size == 3 && parts[0] == VERSION)
            val toneValues = parts[1].split(',').map(String::toFloat)
            require(toneValues.size == 4)
            val tone = ToneTaste(toneValues[0], toneValues[1], toneValues[2], toneValues[3])
            require(tone.isValid())
            val artists = linkedMapOf<String, ArtistListeningStats>()
            if (parts[2].isNotBlank()) {
                val rows = parts[2].split(';')
                require(rows.size <= MAX_ARTISTS)
                rows.forEach { row ->
                    val values = row.split(',')
                    require(values.size == 7)
                    val name = String(Base64.getUrlDecoder().decode(values[0]), StandardCharsets.UTF_8)
                        .normalizedArtistKey() ?: error("Invalid artist")
                    val counts = values.drop(1).map(String::toInt)
                    require(counts.all { it in 0..1_000_000 })
                    artists[name] = ArtistListeningStats(
                        name, counts[0], counts[1], counts[2], counts[3], counts[4], counts[5]
                    )
                }
            }
            LocalTasteProfile(tone, artists)
        }.getOrNull()
    }
}

/**
 * Builds a cautious editable starting curve from the listener's own feedback.
 * It deliberately does not pretend that an artist name reveals the mastering of their recordings.
 */
internal object PersonalArtistEqGenerator {
    private val anchorFrequencies = listOf(20f, 60f, 120f, 250f, 500f, 1000f, 2500f, 5000f, 10000f, 20000f)

    fun generate(artistName: String, frequenciesHz: List<Float>, taste: ToneTaste): CustomEqPreset {
        val name = artistName.trim()
        require(name.isNotEmpty() && name.length <= 40 && name.none(Char::isISOControl))
        require(frequenciesHz.isNotEmpty() && frequenciesHz.size <= 64)
        require(frequenciesHz.all { it.isFinite() && it in 20f..20000f })
        require(taste.isValid())

        val anchors = listOf(
            0.45f * taste.bass to 20f,
            0.65f * taste.bass + 0.45f * taste.warmth to 90f,
            0.55f * taste.warmth to 280f,
            0.7f * taste.vocalPresence to 2500f,
            0.55f * taste.treble to 9000f,
            0.35f * taste.treble to 16000f
        )
        val bands = frequenciesHz.map { frequency ->
            val logFrequency = ln(frequency.toDouble())
            val gain = anchors.sumOf { (amount, center) ->
                val distance = (logFrequency - ln(center.toDouble())) / 0.72
                amount * exp(-0.5 * distance * distance)
            }.toFloat().coerceIn(-3f, 3f)
            EqBandSettings(frequency, gain, 1f)
        }
        return CustomEqPreset(name, bands)
    }

    fun anchorFrequencies(): List<Float> = anchorFrequencies
}

/** Small offline command vocabulary. Unknown phrases are returned for search/fallback, never guessed. */
internal sealed class OfflineAssistantCommand {
    data object Play : OfflineAssistantCommand()
    data object Pause : OfflineAssistantCommand()
    data object Stop : OfflineAssistantCommand()
    data object Next : OfflineAssistantCommand()
    data object Previous : OfflineAssistantCommand()
    data object LikeCurrent : OfflineAssistantCommand()
    data object OpenSpecial : OfflineAssistantCommand()
    data class Search(val query: String) : OfflineAssistantCommand()
    data class Unknown(val phrase: String) : OfflineAssistantCommand()
}

internal object OfflineAssistantParser {
    fun parse(raw: String): OfflineAssistantCommand {
        val phrase = raw.trim().replace(Regex("\\s+"), " ")
        val normalized = phrase.lowercase(Locale.ROOT)
            .replace('ي', 'ی')
            .replace('ك', 'ک')
        if (normalized.isBlank()) return OfflineAssistantCommand.Unknown(phrase)
        return when {
            normalized in setOf("play", "resume", "پخش", "ادامه", "ادامه بده", "شروع کن") ->
                OfflineAssistantCommand.Play
            normalized in setOf("pause", "مکث", "توقف موقت", "فعلا نگه دار") ->
                OfflineAssistantCommand.Pause
            normalized in setOf("stop", "توقف", "قطع پخش") -> OfflineAssistantCommand.Stop
            normalized in setOf("next", "skip", "بعدی", "آهنگ بعدی") -> OfflineAssistantCommand.Next
            normalized in setOf("previous", "back", "قبلی", "آهنگ قبلی") -> OfflineAssistantCommand.Previous
            normalized in setOf("like", "پسندیدم", "این آهنگ رو دوست دارم", "علاقه‌مندم") ->
                OfflineAssistantCommand.LikeCurrent
            normalized in setOf("special", "artist profiles", "بخش ویژه", "پروفایل خواننده", "خواننده‌ها") ->
                OfflineAssistantCommand.OpenSpecial
            normalized.startsWith("search ") -> OfflineAssistantCommand.Search(phrase.substringAfter(' ').trim())
            normalized.startsWith("جستجو ") || normalized.startsWith("جست‌وجو ") ->
                OfflineAssistantCommand.Search(phrase.substringAfter(' ').trim())
            else -> OfflineAssistantCommand.Unknown(phrase)
        }
    }
}
