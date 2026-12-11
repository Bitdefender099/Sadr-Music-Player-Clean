package com.sadr.musicplayer

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.ceil

/**
 * Stateful polyphase windowed-sinc resampler for the network-only DLNA path.
 *
 * Input is interleaved, normalized stereo float PCM. Output is always
 * little-endian signed 16-bit stereo at 48 kHz. A 32-tap low-pass FIR with
 * 1024 fractional phases suppresses images and aliases during rate conversion.
 * The local playback path is deliberately outside this class.
 */
internal class DlnaPcmResampler {
    companion object {
        const val OUTPUT_SAMPLE_RATE = 48_000
        const val OUTPUT_CHANNELS = 2
        private const val TAPS = 32
        private const val HALF_TAPS = TAPS / 2
        private const val PHASES = 1024
        private const val RING_SIZE = 128
    }

    private val ringLeft = FloatArray(RING_SIZE)
    private val ringRight = FloatArray(RING_SIZE)
    private var firstLeft = 0f
    private var firstRight = 0f
    private var lastLeft = 0f
    private var lastRight = 0f
    private var hasInput = false
    private var totalInputFrames = 0L
    private var totalOutputFrames = 0L
    private var nextOutputFrame = 0L
    private var previousInputRate = 0
    // Keep the most recently built phase table across stream resets. A new
    // playback session commonly uses the same decoder rate, so rebuilding
    // 32 x 1024 FIR coefficients on the audio thread is unnecessary.
    private var coefficients: FloatArray? = null
    private var coefficientSampleRate = 0
    private var step = 1.0
    // Neutron-style TPDF dither with first-order noise shaping at the final PCM16 boundary.
    private val ditherQuantizer = Pcm16DitherQuantizer(noiseShapingEnabled = true)

    init {
        ditherQuantizer.configure(OUTPUT_CHANNELS)
    }

    fun reset() {
        ringLeft.fill(0f)
        ringRight.fill(0f)
        firstLeft = 0f
        firstRight = 0f
        lastLeft = 0f
        lastRight = 0f
        hasInput = false
        totalInputFrames = 0L
        totalOutputFrames = 0L
        nextOutputFrame = 0L
        previousInputRate = 0
        ditherQuantizer.reset()
        // Coefficients depend only on the source sample rate, not stream state.
        // Retain the last table to avoid a costly rebuild on the next session.
        step = 1.0
    }

    fun process(
        stereoFrames: FloatArray,
        inputSampleRate: Int,
        frameCount: Int = stereoFrames.size / OUTPUT_CHANNELS
    ): ByteArray {
        require(inputSampleRate > 0) { "Input sample rate must be positive" }
        require(stereoFrames.size % OUTPUT_CHANNELS == 0) {
            "Interleaved stereo input must contain complete frames"
        }
        require(frameCount >= 0 && frameCount <= stereoFrames.size / OUTPUT_CHANNELS) {
            "Frame count must fit the supplied stereo buffer"
        }
        if (frameCount == 0) return ByteArray(0)

        // A decoder format transition can happen without ending the WAV response.
        // Flush the old filter segment before resetting its history and beginning
        // the new rate segment, otherwise the previous segment's delayed FIR tail
        // would be silently discarded.
        val previousSegmentTail = if (
            previousInputRate != 0 && previousInputRate != inputSampleRate
        ) {
            finish().also { reset() }
        } else {
            ByteArray(0)
        }

        if (previousInputRate != inputSampleRate) {
            previousInputRate = inputSampleRate
            step = inputSampleRate.toDouble() / OUTPUT_SAMPLE_RATE
            if (coefficientSampleRate != inputSampleRate || coefficients == null) {
                coefficients = buildCoefficients(inputSampleRate)
                coefficientSampleRate = inputSampleRate
            }
        }

        // The FIR emits exactly the integer output positions whose source
        // centers have enough future input. Calculate that count up front so
        // the returned packet can own an exactly-sized array without trimming.
        val finalInputFrames = totalInputFrames + frameCount
        val outputFrameLimit = ceil(
            (finalInputFrames - HALF_TAPS).toDouble() / step
        ).toLong()
        val outputCapacityFrames = (outputFrameLimit - nextOutputFrame).coerceAtLeast(0L)
        require(outputCapacityFrames <= Int.MAX_VALUE.toLong() / 4) {
            "Resampled decoder buffer is too large"
        }
        val output = ByteArray(outputCapacityFrames.toInt() * 4)
        var outputBytesWritten = 0

        var frame = 0
        while (frame < frameCount) {
            val left = finiteSample(stereoFrames[frame * 2])
            val right = finiteSample(stereoFrames[frame * 2 + 1])
            val absoluteIndex = totalInputFrames
            if (!hasInput) {
                firstLeft = left
                firstRight = right
                hasInput = true
            }
            lastLeft = left
            lastRight = right
            val slot = (absoluteIndex % RING_SIZE).toInt()
            ringLeft[slot] = left
            ringRight[slot] = right
            totalInputFrames++

            while (canProduceWithoutPadding()) {
                writeOutput(output, outputBytesWritten, paddedAtEnd = false)
                outputBytesWritten += 4
            }
            frame++
        }

        check(outputBytesWritten == output.size) {
            "FIR output capacity mismatch: wrote $outputBytesWritten bytes into ${output.size}"
        }
        totalOutputFrames += (outputBytesWritten / 4).toLong()
        val currentSegmentOutput = output
        if (previousSegmentTail.isEmpty()) return currentSegmentOutput
        return ByteArray(previousSegmentTail.size + currentSegmentOutput.size).also {
            previousSegmentTail.copyInto(it)
            currentSegmentOutput.copyInto(it, previousSegmentTail.size)
        }
    }

    /**
     * Flushes the FIR's delayed output using edge extension at the end of the
     * finite signal, producing exactly round(inputFrames * outputRate / inputRate)
     * output frames. Edge extension avoids an artificial zero tail.
     */
    fun finish(): ByteArray {
        if (!hasInput || previousInputRate <= 0) return ByteArray(0)
        val targetFrames = round(
            totalInputFrames.toDouble() * OUTPUT_SAMPLE_RATE / previousInputRate
        ).toLong()
        val remaining = (targetFrames - totalOutputFrames).coerceAtLeast(0L)
        if (remaining == 0L) return ByteArray(0)

        val safeCount = remaining.coerceAtMost(Int.MAX_VALUE.toLong() / 4).toInt()
        val output = ByteArray(safeCount * 4)
        var outputBytesWritten = 0
        repeat(safeCount) {
            writeOutput(output, outputBytesWritten, paddedAtEnd = true)
            outputBytesWritten += 4
        }
        totalOutputFrames += safeCount.toLong()
        return output
    }

    private fun canProduceWithoutPadding(): Boolean {
        if (!hasInput) return false
        val sourcePosition = nextOutputFrame * step
        val center = floor(sourcePosition).toLong()
        return center + HALF_TAPS < totalInputFrames
    }

    private fun writeOutput(output: ByteArray, outputOffset: Int, paddedAtEnd: Boolean) {
        val sourcePosition = nextOutputFrame * step
        val center = floor(sourcePosition).toLong()
        val fraction = sourcePosition - center
        val phase = (fraction * PHASES).toInt().coerceIn(0, PHASES - 1)
        val phaseOffset = phase * TAPS
        val phaseCoefficients = coefficients!!
        var left = 0.0
        var right = 0.0

        for (tap in 0 until TAPS) {
            val sourceIndex = center + tap - HALF_TAPS + 1
            val sampleLeft: Float
            val sampleRight: Float
            when {
                sourceIndex < 0L -> {
                    sampleLeft = firstLeft
                    sampleRight = firstRight
                }
                sourceIndex >= totalInputFrames -> {
                    if (!paddedAtEnd) error("FIR attempted to read unavailable future input")
                    sampleLeft = lastLeft
                    sampleRight = lastRight
                }
                else -> {
                    val slot = (sourceIndex % RING_SIZE).toInt()
                    sampleLeft = ringLeft[slot]
                    sampleRight = ringRight[slot]
                }
            }
            val coefficient = phaseCoefficients[phaseOffset + tap].toDouble()
            left += sampleLeft * coefficient
            right += sampleRight * coefficient
        }

        val leftPcm = ditherQuantizer.quantize(left, 0).toInt()
        val rightPcm = ditherQuantizer.quantize(right, 1).toInt()
        output[outputOffset] = leftPcm.toByte()
        output[outputOffset + 1] = (leftPcm ushr 8).toByte()
        output[outputOffset + 2] = rightPcm.toByte()
        output[outputOffset + 3] = (rightPcm ushr 8).toByte()
        nextOutputFrame++
    }

    private fun buildCoefficients(inputRate: Int): FloatArray {
        // A flat table avoids 1,024 small arrays and improves coefficient locality
        // in the per-output-frame FIR loop.
        val table = FloatArray(PHASES * TAPS)
        // Nyquist is 0.5 cycles/input-sample. Scale it by the output/input ratio.
        val cutoff = minOf(1.0, OUTPUT_SAMPLE_RATE.toDouble() / inputRate) * 0.5 * 0.94
        for (phase in 0 until PHASES) {
            val fraction = phase.toDouble() / PHASES
            val phaseOffset = phase * TAPS
            var sum = 0.0
            for (tap in 0 until TAPS) {
                val offset = tap - HALF_TAPS + 1
                val distance = offset - fraction
                val normalized = distance / HALF_TAPS
                val window = if (kotlin.math.abs(normalized) >= 1.0) 0.0
                    else 0.5 + 0.5 * cos(PI * normalized)
                val x = 2.0 * cutoff * distance
                val sinc = if (kotlin.math.abs(x) < 1e-12) 1.0
                    else sin(PI * x) / (PI * x)
                val coefficient = 2.0 * cutoff * sinc * window
                table[phaseOffset + tap] = coefficient.toFloat()
                sum += coefficient
            }
            if (sum != 0.0) {
                for (tap in 0 until TAPS) {
                    val index = phaseOffset + tap
                    table[index] = (table[index] / sum).toFloat()
                }
            }
        }
        return table
    }

    private fun finiteSample(value: Float): Float =
        if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
}
