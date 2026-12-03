package com.sadr.musicplayer

import kotlin.math.sqrt

/**
 * Compares independent captures made without moving the microphone.
 * Each spectrum is normalized to its 500 Hz–2 kHz reference level first,
 * reducing sensitivity to small capture-gain differences.
 */
object RoomCalibrationRepeatability {
    const val DEFAULT_MAX_RMS_DEVIATION_DB = 4.5

    data class Assessment(
        val averagedResponseDb: DoubleArray,
        val rmsDeviationDb: Double,
        val consistent: Boolean
    )

    fun assess(
        capturesDb: List<DoubleArray>,
        maxRmsDeviationDb: Double = DEFAULT_MAX_RMS_DEVIATION_DB
    ): Assessment {
        require(capturesDb.size >= 2) { "At least two independent captures are required" }
        require(maxRmsDeviationDb.isFinite() && maxRmsDeviationDb > 0.0)
        val bandCount = RoomCalibrationAnalyzer.octaveBandCentersHz.size
        require(capturesDb.all { it.size == bandCount && it.all(Double::isFinite) })

        val normalized = capturesDb.map { spectrum ->
            val reference = (9..15).map { spectrum[it] }.average()
            DoubleArray(bandCount) { spectrum[it] - reference }
        }
        val mean = DoubleArray(bandCount) { band ->
            normalized.map { it[band] }.average()
        }
        val squaredError = normalized.sumOf { capture ->
            capture.indices.sumOf { band ->
                val difference = capture[band] - mean[band]
                difference * difference
            }
        }
        val rmsDeviation = sqrt(squaredError / (normalized.size * bandCount))
        // Average the same reference-normalized spectra used for the stability
        // decision. Averaging raw captures here would reintroduce phone/mic gain
        // drift that normalization deliberately removed above.
        val averagedNormalized = RoomCalibrationAnalyzer.averageMeasurements(normalized)
        return Assessment(
            averagedResponseDb = averagedNormalized,
            rmsDeviationDb = rmsDeviation,
            consistent = rmsDeviation <= maxRmsDeviationDb
        )
    }
}

class RoomCalibrationRepeatabilityException(
    val position: Int,
    val rmsDeviationDb: Double
) : IllegalStateException(
    "اندازه‌گیری موقعیت $position پایدار نبود (اختلاف ${"%.1f".format(java.util.Locale.US, rmsDeviationDb)} dB). گوشی را ثابت نگه دار، صدای گیرنده را تغییر نده و دوباره اندازه بگیر."
)
