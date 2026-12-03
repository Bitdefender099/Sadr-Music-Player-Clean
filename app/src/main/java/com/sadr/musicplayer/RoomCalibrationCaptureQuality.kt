package com.sadr.musicplayer

import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Conservative PCM capture checks performed before FFT analysis.
 *
 * Levels are digital full-scale values, not acoustic SPL. The thresholds are
 * intentionally permissive because phone microphones have different gains.
 */
object RoomCalibrationCaptureQuality {
    private const val MIN_RMS_DBFS = -58.0
    private const val CLIP_SAMPLE_THRESHOLD = 32_760
    private const val CLIP_RATIO_LIMIT = 0.001 // 0.1% of captured samples

    enum class Failure {
        EMPTY,
        TOO_QUIET,
        CLIPPING
    }

    data class Assessment(
        val sampleCount: Int,
        val rmsDbfs: Double,
        val peakDbfs: Double,
        val clippedSamples: Int,
        val clippedRatio: Double,
        val failure: Failure?
    ) {
        val isUsable: Boolean get() = failure == null
    }

    fun assess(samples: ShortArray): Assessment {
        if (samples.isEmpty()) {
            return Assessment(
                sampleCount = 0,
                rmsDbfs = Double.NEGATIVE_INFINITY,
                peakDbfs = Double.NEGATIVE_INFINITY,
                clippedSamples = 0,
                clippedRatio = 0.0,
                failure = Failure.EMPTY
            )
        }

        // Remove the DC component for the RMS estimate, but use raw peak
        // magnitude for clipping detection.
        val mean = samples.sumOf { it.toDouble() } / samples.size
        var squared = 0.0
        var peak = 0
        var clipped = 0
        for (sample in samples) {
            val raw = sample.toInt()
            val magnitude = kotlin.math.abs(raw)
            peak = maxOf(peak, magnitude)
            if (magnitude >= CLIP_SAMPLE_THRESHOLD) clipped++
            val centered = raw - mean
            squared += centered * centered
        }

        val rms = sqrt(squared / samples.size)
        val rmsDbfs = if (rms <= 0.0) Double.NEGATIVE_INFINITY
            else 20.0 * log10(rms / 32_768.0)
        val peakDbfs = if (peak == 0) Double.NEGATIVE_INFINITY
            else 20.0 * log10(peak / 32_768.0)
        val clippedRatio = clipped.toDouble() / samples.size
        val requiredClippedSamples = maxOf(3, ceil(samples.size * CLIP_RATIO_LIMIT).toInt())

        val failure = when {
            clipped >= requiredClippedSamples -> Failure.CLIPPING
            rmsDbfs < MIN_RMS_DBFS -> Failure.TOO_QUIET
            else -> null
        }
        return Assessment(
            sampleCount = samples.size,
            rmsDbfs = rmsDbfs,
            peakDbfs = peakDbfs,
            clippedSamples = clipped,
            clippedRatio = clippedRatio,
            failure = failure
        )
    }

    fun requireUsable(samples: ShortArray, position: Int): Assessment {
        require(position in 1..5)
        val assessment = assess(samples)
        val reason = when (assessment.failure) {
            Failure.EMPTY -> "ضبط میکروفون در موقعیت $position هیچ نمونه‌ای برنگرداند."
            Failure.TOO_QUIET ->
                "صدای آزمایشی در موقعیت $position بیش از حد ضعیف است؛ صدای گیرنده را کمی افزایش بده و دوباره اندازه بگیر."
            Failure.CLIPPING ->
                "صدای میکروفون در موقعیت $position اشباع شده است؛ صدای گیرنده را کاهش بده و دوباره اندازه بگیر."
            null -> return assessment
        }
        throw RoomCalibrationCaptureException(position, assessment, reason)
    }
}

class RoomCalibrationCaptureException(
    val position: Int,
    val assessment: RoomCalibrationCaptureQuality.Assessment,
    message: String
) : IllegalStateException(message)
