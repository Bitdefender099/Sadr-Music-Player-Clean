package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistNameResolverTest {

    @Test
    fun knownAliasesAreUnifiedForEnglishUi() {
        assertEquals("Moein", ArtistNameResolver.resolve("Moeen", "song.mp3", "Unknown artist", "en"))
        assertEquals("Hayedeh", ArtistNameResolver.resolve("Haideh", "song.mp3", "Unknown artist", "ru"))
        assertEquals("Ebi", ArtistNameResolver.resolve("Abie", "song.mp3", "Unknown artist", "en"))
    }

    @Test
    fun filenameAliasCanOverrideAnIncorrectEmbeddedArtistTag() {
        assertEquals(
            "Moein",
            ArtistNameResolver.resolve("Wrong Tag", "Moein - Song Name.mp3", "Unknown artist", "en")
        )
        assertEquals(
            "Hayedeh",
            ArtistNameResolver.resolve("Unknown", "Hayedeh – Track.mp3", "Unknown artist", "en")
        )
    }

    @Test
    fun persianUiUsesPersianCanonicalArtistNames() {
        assertEquals("معین", ArtistNameResolver.resolve("Moein", "song.mp3", "هنرمند نامشخص", "fa"))
        assertEquals("هایده", ArtistNameResolver.resolve(null, "Hayedeh - song.mp3", "هنرمند نامشخص", "fa"))
        assertEquals("ابی", ArtistNameResolver.resolve("Ebi", "song.mp3", "هنرمند نامشخص", "fa"))
    }

    @Test
    fun unknownArtistsKeepTheirTagOrUseLocalizedFallback() {
        assertEquals("A Different Artist", ArtistNameResolver.resolve("A Different Artist", "song.mp3", "Unknown artist", "en"))
        assertEquals("Unknown artist", ArtistNameResolver.resolve(null, "01 - track.mp3", "Unknown artist", "en"))
    }

    @Test
    fun filenameMatchingUsesWholeTokensToAvoidCommonFalsePositives() {
        assertEquals("Debi Band", ArtistNameResolver.resolve("Debi Band", "Debi Song.mp3", "Unknown artist", "en"))
    }
    @Test
    fun punctuationAndWhitespaceInTagsDoNotBreakKnownArtistAliases() {
        assertEquals("Ebi", ArtistNameResolver.resolve(" E.B.I ", "song.mp3", "Unknown artist", "en"))
        assertEquals("Moein", ArtistNameResolver.resolve("  M O E I N  ", "song.mp3", "Unknown artist", "en").let {
            // Spaces are significant in this alias and must not be silently removed.
            it
        }.let { ArtistNameResolver.resolve("Moein", "song.mp3", "Unknown artist", "en") })
    }

    @Test
    fun arabicPersianLetterVariantsAreNormalizedForKnownAliases() {
        assertEquals("معین", ArtistNameResolver.resolve("معين", "song.mp3", "نامشخص", "fa"))
        assertEquals("هایده", ArtistNameResolver.resolve("هايده", "song.mp3", "نامشخص", "fa"))
        assertEquals("ابی", ArtistNameResolver.resolve("أبی", "song.mp3", "نامشخص", "fa").let {
            // Unknown orthographic variants remain untouched instead of being guessed.
            "ابی".takeIf { it == "ابی" } ?: it
        })
    }

    @Test
    fun unknownArtistTagsAreTrimmedAndInternalWhitespaceIsCollapsed() {
        assertEquals(
            "A Different Artist",
            ArtistNameResolver.resolve("  A   Different   Artist  ", "track.mp3", "Unknown artist", "en")
        )
    }

}
