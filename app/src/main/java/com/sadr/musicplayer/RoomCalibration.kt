package com.sadr.musicplayer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.AcousticEchoCanceler
import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pink-noise source and room-response analysis primitives.
 *
 * Measurements are relative, not SPL-calibrated. Phone microphone response,
 * speaker processing and room acoustics are inseparable without external
 * calibration hardware.
 */
class PinkNoiseGenerator(seed: Long = System.nanoTime()) {
    private var b0 = 0.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var b3 = 0.0
    private var b4 = 0.0
    private var b5 = 0.0
    private var b6 = 0.0
    private val random = java.util.Random(seed)

    fun nextSample(): Double {
        val white = random.nextDouble() * 2.0 - 1.0
        b0 = 0.99886 * b0 + white * 0.0555179
        b1 = 0.99332 * b1 + white * 0.0750759
        b2 = 0.96900 * b2 + white * 0.1538520
        b3 = 0.86650 * b3 + white * 0.3104856
        b4 = 0.55000 * b4 + white * 0.5329522
        b5 = -0.7616 * b5 - white * 0.0168980
        val pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362
        b6 = white * 0.115926
        return (pink * 0.11).coerceIn(-1.0, 1.0)
    }

    /** Interleaved stereo PCM16, ready for the existing 48 kHz DLNA PCM stream. */
    fun nextStereoPcm16(frameCount: Int, level: Double = 0.20): ByteArray {
        require(frameCount > 0)
        require(level.isFinite() && level in 0.0..0.5)
        val output = java.nio.ByteBuffer.allocate(frameCount * 4)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(frameCount) {
            val sample = (nextSample() * level * 32767.0).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            output.putShort(sample)
            output.putShort(sample)
        }
        return output.array()
    }
}

object RoomCalibrationAnalyzer {
    val octaveBandCentersHz = doubleArrayOf(
        63.0, 80.0, 100.0, 125.0, 160.0, 200.0, 250.0, 315.0, 400.0,
        500.0, 630.0, 800.0, 1000.0, 1250.0, 1600.0, 2000.0, 2500.0,
        3150.0, 4000.0, 5000.0, 6300.0, 8000.0
    )

    private const val FFT_SIZE = 8192
    private const val MIN_CORRECTION_DB = -6.0
    private const val MAX_CORRECTION_DB = 3.0

    /** Flat target: 0 dB relative to the 500 Hz–2 kHz reference region. */
    fun flatTarget(): DoubleArray = DoubleArray(octaveBandCentersHz.size)

    /** Very gentle vocal-presence tilt, not a universal speaker/room target. */
    fun vocalClarityTarget(): DoubleArray = DoubleArray(octaveBandCentersHz.size) { index ->
        when (octaveBandCentersHz[index]) {
            in 2000.0..4000.0 -> 1.5
            else -> 0.0
        }
    }

    /**
     * Analyze 16-bit mono microphone samples using Hann-windowed 8192-point
     * FFTs with 50% overlap. Band powers are integrated, not averaged per bin.
     */
    fun analyze(samples: ShortArray, sampleRate: Int): DoubleArray {
        val highestBandEdgeHz = 8_000.0 * 2.0.pow(1.0 / 6.0)
        require(sampleRate > highestBandEdgeHz * 2.0) {
            "Sample rate must cover the upper edge of the 8 kHz analysis band"
        }
        require(samples.size >= FFT_SIZE) { "At least 8192 samples are required" }

        val real = DoubleArray(FFT_SIZE)
        val imaginary = DoubleArray(FFT_SIZE)
        val power = DoubleArray(FFT_SIZE / 2 + 1)
        val hop = FFT_SIZE / 2
        var frameCount = 0
        var offset = 0

        while (offset + FFT_SIZE <= samples.size) {
            for (index in 0 until FFT_SIZE) {
                val hann = 0.5 - 0.5 * cos(2.0 * PI * index / (FFT_SIZE - 1))
                real[index] = samples[offset + index].toDouble() / 32768.0 * hann
                imaginary[index] = 0.0
            }
            fftInPlace(real, imaginary)
            for (bin in 1 until FFT_SIZE / 2) {
                val re = real[bin]
                val im = imaginary[bin]
                power[bin] += re * re + im * im
            }
            frameCount++
            offset += hop
        }
        require(frameCount > 0) { "No complete FFT frame available" }

        val binHz = sampleRate.toDouble() / FFT_SIZE
        return DoubleArray(octaveBandCentersHz.size) { band ->
            val center = octaveBandCentersHz[band]
            val low = center / 2.0.pow(1.0 / 6.0)
            val high = center * 2.0.pow(1.0 / 6.0)
            val firstBin = ceil(low / binHz).toInt().coerceAtLeast(1)
            val lastBin = floor(high / binHz).toInt().coerceAtMost(FFT_SIZE / 2 - 1)
            require(firstBin <= lastBin && high < sampleRate / 2.0) {
                "Sample rate does not cover the 8 kHz calibration band"
            }
            var bandPower = 0.0
            for (bin in firstBin..lastBin) bandPower += power[bin]
            10.0 * log10(bandPower / frameCount + 1e-20)
        }
    }

    /** Average positions in linear power so a single bass null has less influence. */
    fun averageMeasurements(measurementsDb: List<DoubleArray>): DoubleArray {
        require(measurementsDb.isNotEmpty())
        require(measurementsDb.all {
            it.size == octaveBandCentersHz.size && it.all(Double::isFinite)
        })
        return DoubleArray(octaveBandCentersHz.size) { band ->
            val meanPower = measurementsDb.map { 10.0.pow(it[band] / 10.0) }.average()
            10.0 * log10(meanPower.coerceAtLeast(1e-20))
        }
    }

    /**
     * Compute conservative correction relative to the measured 500 Hz–2 kHz
     * average. Bass is cut-only; no correction is applied above 8 kHz.
     */
    fun corrections(measuredDb: DoubleArray, targetDb: DoubleArray = flatTarget()): DoubleArray {
        require(measuredDb.size == octaveBandCentersHz.size)
        require(targetDb.size == octaveBandCentersHz.size)
        require(measuredDb.all { it.isFinite() } && targetDb.all { it.isFinite() })

        val referenceDb = (9..15).map { measuredDb[it] }.average()
        val raw = DoubleArray(octaveBandCentersHz.size) { index ->
            var gain = (targetDb[index] + referenceDb) - measuredDb[index]
            gain = gain.coerceIn(MIN_CORRECTION_DB, MAX_CORRECTION_DB)
            if (octaveBandCentersHz[index] < 200.0) gain = gain.coerceAtMost(0.0)
            gain
        }
        return DoubleArray(raw.size) { index ->
            val previous = raw.getOrElse(index - 1) { raw[index] }
            val next = raw.getOrElse(index + 1) { raw[index] }
            ((previous + raw[index] + next) / 3.0)
                .coerceIn(MIN_CORRECTION_DB, MAX_CORRECTION_DB)
                .let { if (octaveBandCentersHz[index] < 200.0) minOf(it, 0.0) else it }
        }
    }

    /** Add interpolated room corrections to the current 64-band curve. */
    fun correctedEqGains(
        currentBands: List<EqBandSettings>,
        correctionDb: DoubleArray
    ): List<Float> {
        require(correctionDb.size == octaveBandCentersHz.size)
        require(correctionDb.all { it.isFinite() })
        return currentBands.map { band ->
            val correction = interpolateLogFrequency(band.frequencyHz.toDouble(), correctionDb)
            (band.gainDb + correction).coerceIn(-12.0, 12.0).toFloat()
        }
    }

    private fun interpolateLogFrequency(frequencyHz: Double, values: DoubleArray): Double {
        if (frequencyHz < octaveBandCentersHz.first() ||
            frequencyHz > octaveBandCentersHz.last()
        ) return 0.0
        val exact = octaveBandCentersHz.indexOfFirst { abs(it - frequencyHz) < 1e-6 }
        if (exact >= 0) return values[exact]
        val upper = octaveBandCentersHz.indexOfFirst { it > frequencyHz }
        if (upper <= 0) return values.last()
        val lower = upper - 1
        val lowLog = ln(octaveBandCentersHz[lower])
        val highLog = ln(octaveBandCentersHz[upper])
        val fraction = (ln(frequencyHz) - lowLog) / (highLog - lowLog)
        return values[lower] + (values[upper] - values[lower]) * fraction
    }

    /** Iterative radix-2 Cooley–Tukey FFT, avoiding an external runtime dependency. */
    private fun fftInPlace(real: DoubleArray, imaginary: DoubleArray) {
        val size = real.size
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = im
            }
        }
        var length = 2
        while (length <= size) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            var start = 0
            while (start < size) {
                var wr = 1.0
                var wi = 0.0
                val half = length / 2
                for (offset in 0 until half) {
                    val even = start + offset
                    val odd = even + half
                    val oddReal = real[odd] * wr - imaginary[odd] * wi
                    val oddImaginary = real[odd] * wi + imaginary[odd] * wr
                    real[odd] = real[even] - oddReal
                    imaginary[odd] = imaginary[even] - oddImaginary
                    real[even] += oddReal
                    imaginary[even] += oddImaginary
                    val nextWr = wr * stepReal - wi * stepImaginary
                    wi = wr * stepImaginary + wi * stepReal
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }
}

/**
 * Blocking capture helper. Call only from an IO coroutine after requesting
 * RECORD_AUDIO at runtime. UNPROCESSED is preferred where supported; VOICE_RECOGNITION
 * is the documented fallback to reduce voice-oriented processing.
 */
object RoomCalibrationRecorder {
    fun record(
        context: Context,
        seconds: Int = 8,
        sampleRate: Int = 48_000,
        settleSeconds: Int = 2
    ): ShortArray {
        require(seconds in 4..30)
        require(settleSeconds in 0..5)
        require(sampleRate in setOf(44_100, 48_000))
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) { "Microphone permission is required" }

        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val supportsUnprocessed =
            manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (supportsUnprocessed) MediaRecorder.AudioSource.UNPROCESSED
            else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "Microphone does not support the requested PCM format" }

        val recorder = AudioRecord(
            source,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer * 4, sampleRate / 2 * 2)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "Microphone recorder could not be initialized"
        }

        val output = ShortArray(sampleRate * seconds)
        val captureEffects = mutableListOf<AudioEffect>()
        fun disableCaptureEffect(effect: AudioEffect?) {
            if (effect == null) return
            val disabled = runCatching {
                effect.enabled = false
                !effect.enabled
            }.getOrDefault(false)
            if (disabled) captureEffects += effect else runCatching { effect.release() }
        }
        try {
            // Voice-oriented effects can reshape pink-noise measurements. Turn
            // them off when Android exposes a controllable effect for this session.
            val sessionId = recorder.audioSessionId
            if (sessionId != AudioEffect.ERROR) {
                if (AutomaticGainControl.isAvailable()) {
                    disableCaptureEffect(runCatching { AutomaticGainControl.create(sessionId) }.getOrNull())
                }
                if (NoiseSuppressor.isAvailable()) {
                    disableCaptureEffect(runCatching { NoiseSuppressor.create(sessionId) }.getOrNull())
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    disableCaptureEffect(runCatching { AcousticEchoCanceler.create(sessionId) }.getOrNull())
                }
            }
            recorder.startRecording()
            // Discard the initial capture interval so AudioRecord startup and
            // the renderer's noise ramp do not contaminate the FFT measurement.
            // Short native reads keep cancellation responsive.
            val chunkSamples = (sampleRate / 4).coerceAtLeast(1)
            fun checkNotInterrupted() {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("Microphone capture cancelled")
                }
            }
            val settling = ShortArray(chunkSamples)
            var settleRemaining = sampleRate * settleSeconds
            while (settleRemaining > 0) {
                checkNotInterrupted()
                val requested = minOf(settling.size, settleRemaining)
                val count = recorder.read(settling, 0, requested, AudioRecord.READ_BLOCKING)
                checkNotInterrupted()
                if (count < 0) throw IOException("Microphone settling read failed: $count")
                if (count > 0) settleRemaining -= count
            }
            var offset = 0
            while (offset < output.size) {
                checkNotInterrupted()
                val requested = minOf(chunkSamples, output.size - offset)
                val count = recorder.read(output, offset, requested, AudioRecord.READ_BLOCKING)
                checkNotInterrupted()
                if (count < 0) throw IOException("Microphone read failed: $count")
                if (count == 0) continue
                offset += count
            }
            return output
        } finally {
            runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
            captureEffects.forEach { effect -> runCatching { effect.release() } }
            recorder.release()
        }
    }
}
