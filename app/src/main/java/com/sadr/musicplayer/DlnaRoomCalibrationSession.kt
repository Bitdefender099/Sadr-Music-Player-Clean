package com.sadr.musicplayer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Coordinates one DLNA pink-noise playback with a microphone capture and FFT pass. */
class DlnaRoomCalibrationSession(
    private val context: Context,
    private val transport: DlnaCalibrationTransport,
    private val startupDelayMs: Long = 1_000L,
    private val captureSamples: suspend () -> ShortArray = {
        withContext(Dispatchers.IO) {
            RoomCalibrationRecorder.record(
                context = context.applicationContext,
                seconds = CAPTURE_SECONDS,
                sampleRate = SAMPLE_RATE,
                settleSeconds = SETTLE_SECONDS
            )
        }
    }
) {
    private val running = AtomicBoolean(false)

    init { require(startupDelayMs in 0L..5_000L) }

    suspend fun measure(targetDb: DoubleArray = RoomCalibrationAnalyzer.flatTarget()): Result {
        check(running.compareAndSet(false, true)) { "A calibration measurement is already running" }
        var transportStarted = false
        try {
            check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED) {
                "برای کالیبراسیون باید مجوز میکروفون داده شود"
            }
            transport.start()
            transportStarted = true
            if (startupDelayMs > 0L) delay(startupDelayMs)

            val samples = captureSamples()
            val quality = assessCapture(samples)
            val measured = RoomCalibrationAnalyzer.analyze(samples, SAMPLE_RATE)
            val corrections = RoomCalibrationAnalyzer.corrections(measured, targetDb)
            return Result(measured, corrections, SAMPLE_RATE, samples.size / SAMPLE_RATE, quality)
        } finally {
            try {
                if (transportStarted) runCatching { transport.stop() }
                else transport.close()
            } finally {
                running.set(false)
            }
        }
    }

    data class Result(
        val measuredBandsDb: DoubleArray,
        val correctionBandsDb: DoubleArray,
        val sampleRate: Int,
        val capturedSeconds: Int,
        val quality: CaptureQuality
    ) {
        init {
            require(measuredBandsDb.size == RoomCalibrationAnalyzer.octaveBandCentersHz.size)
            require(correctionBandsDb.size == RoomCalibrationAnalyzer.octaveBandCentersHz.size)
            require(measuredBandsDb.all(Double::isFinite))
            require(correctionBandsDb.all(Double::isFinite))
        }
    }

    data class CaptureQuality(val rmsDbfs: Double, val clippedPercent: Double)

    companion object {
        internal fun assessCapture(samples: ShortArray): CaptureQuality {
            require(samples.size >= FFT_MIN_SAMPLES) { "At least 8192 microphone samples are required" }
            var sumSquares = 0.0
            var clipped = 0
            for (sample in samples) {
                val value = sample.toInt()
                sumSquares += value.toDouble() * value.toDouble()
                if (kotlin.math.abs(value) >= 32_760) clipped++
            }
            val rms = kotlin.math.sqrt(sumSquares / samples.size) / 32_768.0
            val rmsDbfs = 20.0 * kotlin.math.log10(rms.coerceAtLeast(1e-12))
            val clippedPercent = clipped * 100.0 / samples.size
            require(rmsDbfs in -55.0..-1.0) {
                "Microphone level is too low or too high for reliable calibration (%.1f dBFS)".format(rmsDbfs)
            }
            require(clippedPercent <= 0.5) {
                "Microphone capture is clipping (%.2f%%)".format(clippedPercent)
            }
            return CaptureQuality(rmsDbfs, clippedPercent)
        }

        const val SAMPLE_RATE = 48_000
        const val CAPTURE_SECONDS = 8
        const val SETTLE_SECONDS = 2
        private const val FFT_MIN_SAMPLES = 8192
    }
}
