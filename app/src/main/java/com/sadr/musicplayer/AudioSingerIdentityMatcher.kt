package com.sadr.musicplayer

import kotlin.math.sqrt

/**
 * Experimental audio-only singer matching primitives.
 *
 * Inputs must be embeddings produced from analyzed audio, never tags, filenames,
 * album metadata, or user-entered artist names. This class does not extract audio
 * embeddings and is not wired into playback until a validated on-device model exists.
 */
internal data class SingerReference(
    val artistName: String,
    val embeddings: List<List<Float>>
)

internal enum class SingerMatchStatus {
    MATCHED,
    UNKNOWN_LOW_SIMILARITY,
    UNKNOWN_AMBIGUOUS,
    INSUFFICIENT_REFERENCE_SET,
    INVALID_INPUT
}

internal data class SingerMatchResult(
    val status: SingerMatchStatus,
    val artistName: String? = null,
    /** Cosine similarity, not a calibrated probability. */
    val similarity: Float? = null,
    val runnerUpSimilarity: Float? = null
)

internal object AudioSingerIdentityMatcher {
    /**
     * Matches against user-confirmed reference embeddings.
     *
     * Thresholds are deliberately supplied by the caller: they must be calibrated
     * on held-out music recordings for the selected model and target language/domain.
     * A single enrolled singer is never enough to make an identity claim.
     */
    fun match(
        queryEmbedding: List<Float>,
        references: List<SingerReference>,
        minimumSimilarity: Float,
        minimumMargin: Float
    ): SingerMatchResult {
        if (queryEmbedding.isEmpty() ||
            queryEmbedding.any { !it.isFinite() } ||
            minimumSimilarity !in -1f..1f ||
            !minimumMargin.isFinite() || minimumMargin !in 0f..2f
        ) return SingerMatchResult(SingerMatchStatus.INVALID_INPUT)

        val queryNorm = norm(queryEmbedding)
        if (!queryNorm.isFinite() || queryNorm <= EPSILON) {
            return SingerMatchResult(SingerMatchStatus.INVALID_INPUT)
        }

        val validReferences = references.mapNotNull { reference ->
            val name = reference.artistName.trim()
            if (name.isEmpty() || reference.embeddings.isEmpty()) return@mapNotNull null
            val vectors = reference.embeddings.filter { vector ->
                vector.size == queryEmbedding.size &&
                    vector.all { it.isFinite() } &&
                    norm(vector) > EPSILON
            }
            if (vectors.isEmpty()) return@mapNotNull null
            val centroid = MutableList(queryEmbedding.size) { index ->
                vectors.map { it[index] }.average().toFloat()
            }
            val centroidNorm = norm(centroid)
            if (!centroidNorm.isFinite() || centroidNorm <= EPSILON) return@mapNotNull null
            name to centroid.map { it / centroidNorm }
        }.distinctBy { it.first.lowercase() }

        if (validReferences.size < 2) {
            return SingerMatchResult(SingerMatchStatus.INSUFFICIENT_REFERENCE_SET)
        }

        val normalizedQuery = queryEmbedding.map { it / queryNorm }
        val ranked = validReferences.map { (name, centroid) ->
            name to dot(normalizedQuery, centroid)
        }.sortedByDescending { it.second }

        val best = ranked[0]
        val runnerUp = ranked[1].second
        if (best.second < minimumSimilarity) {
            return SingerMatchResult(
                SingerMatchStatus.UNKNOWN_LOW_SIMILARITY,
                similarity = best.second,
                runnerUpSimilarity = runnerUp
            )
        }
        if (best.second - runnerUp < minimumMargin) {
            return SingerMatchResult(
                SingerMatchStatus.UNKNOWN_AMBIGUOUS,
                similarity = best.second,
                runnerUpSimilarity = runnerUp
            )
        }
        return SingerMatchResult(
            SingerMatchStatus.MATCHED,
            artistName = best.first,
            similarity = best.second,
            runnerUpSimilarity = runnerUp
        )
    }

    private fun norm(vector: List<Float>): Double =
        sqrt(vector.sumOf { it.toDouble() * it.toDouble() })

    private fun dot(left: List<Float>, right: List<Float>): Float =
        left.indices.sumOf { left[it].toDouble() * right[it].toDouble() }.toFloat()

    private const val EPSILON = 1e-12
}
