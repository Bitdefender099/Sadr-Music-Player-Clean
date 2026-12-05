package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMusicIntelligenceTest {
    @Test
    fun listeningEventsBuildLocalArtistRankingWithoutChangingToneGuesses() {
        var profile = LocalTasteProfile()
        repeat(3) { profile = profile.record("Ebi", ListeningEvent.PLAYED) }
        repeat(2) { profile = profile.record("Ebi", ListeningEvent.COMPLETED) }
        profile = profile.record("Ebi", ListeningEvent.LIKED)
        profile = profile.record("Other", ListeningEvent.PLAYED)
        profile = profile.record("Other", ListeningEvent.SKIPPED)

        assertEquals("ebi", profile.favoriteArtists().first().artist)
        assertEquals(3, profile.artists.getValue("ebi").plays)
        assertEquals(2, profile.artists.getValue("ebi").completions)
        assertEquals(ToneTaste(), profile.tone)
    }

    @Test
    fun explicitToneFeedbackIsBoundedAndIndependent() {
        val profile = LocalTasteProfile().feedback(ToneFeedback.MORE_BASS)
            .feedback(ToneFeedback.CLEARER_VOCALS)
        assertEquals(0.35f, profile.tone.bass, 0.0001f)
        assertEquals(0.35f, profile.tone.vocalPresence, 0.0001f)
        assertEquals(0f, profile.tone.treble, 0.0001f)

        val bounded = (0..20).fold(profile) { current, _ ->
            current.feedback(ToneFeedback.MORE_BASS)
        }
        assertEquals(3f, bounded.tone.bass, 0.0001f)
    }

    @Test
    fun tasteProfileCodecRoundTripsAndRejectsCorruptData() {
        val original = LocalTasteProfile()
            .feedback(ToneFeedback.MORE_BASS)
            .feedback(ToneFeedback.LESS_TREBLE)
            .record("قمیشی", ListeningEvent.PLAYED)
            .record("قمیشی", ListeningEvent.LIKED)
            .record("Ebi / ابی", ListeningEvent.SKIPPED)

        val decoded = LocalTasteProfileCodec.decode(LocalTasteProfileCodec.encode(original))
        assertEquals(original, decoded)
        assertNull(LocalTasteProfileCodec.decode("not-a-profile"))
        assertNull(LocalTasteProfileCodec.decode("taste1|NaN,0,0,0|"))
    }

    @Test
    fun artistProfileUsesOnlyListenerFeedbackAndCreatesEditableSixtyFourBandCurve() {
        val frequencies = (0 until 64).map { index ->
            20f * kotlin.math.exp(kotlin.math.ln(1000.0) * index / 63.0).toFloat()
        }
        val neutral = PersonalArtistEqGenerator.generate("Singer A", frequencies, ToneTaste())
        val bassForward = PersonalArtistEqGenerator.generate(
            "Singer B", frequencies, ToneTaste(bass = 2f, vocalPresence = 1f)
        )

        assertEquals(64, neutral.bands.size)
        assertTrue(neutral.bands.all { it.gainDb == 0f })
        assertTrue(bassForward.bands.all { it.gainDb.isFinite() && it.gainDb in -3f..3f })
        assertTrue(bassForward.bands.first().gainDb > neutral.bands.first().gainDb)
        assertNotNull(CustomEqPresetCodec.decode(CustomEqPresetCodec.encode(bassForward), 64))
    }

    @Test
    fun assistantParserRecognizesPersianAndEnglishCommandsWithoutGuessing() {
        assertEquals(OfflineAssistantCommand.Next, OfflineAssistantParser.parse("آهنگ بعدی"))
        assertEquals(OfflineAssistantCommand.Pause, OfflineAssistantParser.parse("PAUSE"))
        assertEquals(OfflineAssistantCommand.LikeCurrent, OfflineAssistantParser.parse("پسندیدم"))
        assertEquals(
            OfflineAssistantCommand.Search("ابی"),
            OfflineAssistantParser.parse("جستجو ابی")
        )
        assertEquals(
            OfflineAssistantCommand.Unknown("turn it up"),
            OfflineAssistantParser.parse("turn it up")
        )
    }

    @Test
    fun blankArtistEventsAreIgnoredAndArtistNamesAreNormalized() {
        val profile = LocalTasteProfile()
            .record(null, ListeningEvent.PLAYED)
            .record("   ", ListeningEvent.LIKED)
            .record("  EBI  ", ListeningEvent.PLAYED)
        assertEquals(1, profile.artists.size)
        assertEquals(1, profile.artists.getValue("ebi").plays)
    }
}
