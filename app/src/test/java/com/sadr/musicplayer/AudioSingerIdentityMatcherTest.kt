package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSingerIdentityMatcherTest {
    private val references = listOf(
        SingerReference("Singer A", listOf(listOf(1f, 0f), listOf(0.98f, 0.02f))),
        SingerReference("Singer B", listOf(listOf(0f, 1f), listOf(0.02f, 0.98f)))
    )

    @Test
    fun matchesAudioEmbeddingAgainstConfirmedReferences() {
        val result = AudioSingerIdentityMatcher.match(
            queryEmbedding = listOf(1f, 0.01f),
            references = references,
            minimumSimilarity = 0.8f,
            minimumMargin = 0.2f
        )
        assertEquals(SingerMatchStatus.MATCHED, result.status)
        assertEquals("Singer A", result.artistName)
        assertTrue((result.similarity ?: 0f) > 0.99f)
    }

    @Test
    fun rejectsAudioThatDoesNotMatchAnyKnownSinger() {
        val result = AudioSingerIdentityMatcher.match(
            listOf(-1f, -1f), references, 0.8f, 0.1f
        )
        assertEquals(SingerMatchStatus.UNKNOWN_LOW_SIMILARITY, result.status)
        assertNull(result.artistName)
    }

    @Test
    fun refusesAmbiguousIdentityInsteadOfGuessing() {
        val result = AudioSingerIdentityMatcher.match(
            listOf(1f, 1f), references, 0.5f, 0.1f
        )
        assertEquals(SingerMatchStatus.UNKNOWN_AMBIGUOUS, result.status)
        assertNull(result.artistName)
    }

    @Test
    fun refusesToIdentifyFromOnlyOneEnrolledSinger() {
        val result = AudioSingerIdentityMatcher.match(
            listOf(1f, 0f), references.take(1), 0.5f, 0.1f
        )
        assertEquals(SingerMatchStatus.INSUFFICIENT_REFERENCE_SET, result.status)
        assertNull(result.artistName)
    }

    @Test
    fun rejectsInvalidVectorsAndThresholds() {
        assertEquals(
            SingerMatchStatus.INVALID_INPUT,
            AudioSingerIdentityMatcher.match(listOf(Float.NaN, 0f), references, 0.5f, 0.1f).status
        )
        assertEquals(
            SingerMatchStatus.INVALID_INPUT,
            AudioSingerIdentityMatcher.match(listOf(1f, 0f), references, 1.5f, 0.1f).status
        )
        assertEquals(
            SingerMatchStatus.INVALID_INPUT,
            AudioSingerIdentityMatcher.match(listOf(0f, 0f), references, 0.5f, 0.1f).status
        )
    }

    @Test
    fun ignoresReferenceVectorsWithWrongDimensions() {
        val badReferences = listOf(
            SingerReference("Singer A", listOf(listOf(1f, 0f))),
            SingerReference("Singer B", listOf(listOf(1f, 0f, 0f)))
        )
        val result = AudioSingerIdentityMatcher.match(
            listOf(1f, 0f), badReferences, 0.5f, 0.1f
        )
        assertEquals(SingerMatchStatus.INSUFFICIENT_REFERENCE_SET, result.status)
    }
}
