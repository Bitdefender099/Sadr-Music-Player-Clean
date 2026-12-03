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
            check(samples.size >= FFT_MIN_SAMPLES) { "ضبط میکروفون برای تحلیل کافی نیست" }
            val measured = RoomCalibrationAnalyzer.analyze(samples, SAMPLE_RATE)
            val corrections = RoomCalibrationAnalyzer.corrections(measured, targetDb)
            return Result(measured, corrections, SAMPLE_RATE, samples.size / SAMPLE_RATE)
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
        val capturedSeconds: Int
    ) {
        init {
            require(measuredBandsDb.size == RoomCalibrationAnalyzer.octaveBandCentersHz.size)
            require(correctionBandsDb.size == RoomCalibrationAnalyzer.octaveBandCentersHz.size)
            require(measuredBandsDb.all(Double::isFinite))
            require(correctionBandsDb.all(Double::isFinite))
        }
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CAPTURE_SECONDS = 8
        const val SETTLE_SECONDS = 2
        private const val FFT_MIN_SAMPLES = 8192
    }
}
