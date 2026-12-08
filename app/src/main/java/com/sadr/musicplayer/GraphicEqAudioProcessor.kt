@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")
package com.sadr.musicplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A genuine 64-control graphic equalizer. Its center frequencies are fixed on a
 * logarithmic 20 Hz–20 kHz grid; every slider owns one independent peaking biquad.
 *
 * It is deliberately an AudioProcessor in Nova's existing Media3 sink chain,
 * before the parametric EQ, visualizer and DLNA PCM tap. It is not a second player
 * or a replacement for ParametricEqAudioProcessor.
 */
@UnstableApi
class GraphicEqAudioProcessor : AudioProcessor {
    private data class Coefficients(
        val b0: Double, val b1: Double, val b2: Double,
        val a1: Double, val a2: Double,
        val active: Boolean
    )

    private data class FilterBank(
        val coefficients: Array<Coefficients>,
        val activeIndices: IntArray
    )

    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var reusableOutputBuffer: ByteBuffer? = null
    private var ended = false
    private var sampleRate = 0
    private var channelCount = 0

    @Volatile private var gains = FloatArray(BAND_COUNT)
    @Volatile var enabled: Boolean = false

    @Volatile private var filterBank = FilterBank(emptyArray(), IntArray(0))
    @Volatile private var oldFilterBank: FilterBank? = null
    private var transitionFramePosition = 0
    private var transitionFrameCount = 1

    private var x1 = Array(BAND_COUNT) { DoubleArray(0) }
    private var x2 = Array(BAND_COUNT) { DoubleArray(0) }
    private var y1 = Array(BAND_COUNT) { DoubleArray(0) }
    private var y2 = Array(BAND_COUNT) { DoubleArray(0) }
    private var oldX1 = Array(BAND_COUNT) { DoubleArray(0) }
    private var oldX2 = Array(BAND_COUNT) { DoubleArray(0) }
    private var oldY1 = Array(BAND_COUNT) { DoubleArray(0) }
    private var oldY2 = Array(BAND_COUNT) { DoubleArray(0) }

    val bandCount: Int get() = BAND_COUNT

    fun bandFrequencyHz(index: Int): Float {
        require(index in 0 until BAND_COUNT)
        val maxFrequency = if (sampleRate > 0) minOf(20_000.0, sampleRate * 0.49) else 20_000.0
        val low = ln(20.0)
        val high = ln(maxFrequency.coerceAtLeast(20.01))
        return exp(low + (high - low) * index / (BAND_COUNT - 1)).toFloat()
    }

    fun bandGainDb(index: Int): Float {
        require(index in 0 until BAND_COUNT)
        return gains[index]
    }

    @Synchronized
    fun setGain(index: Int, gainDb: Float) {
        require(index in 0 until BAND_COUNT)
        val next = gains.copyOf()
        next[index] = (if (gainDb.isFinite()) gainDb else 0f).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        gains = next
        rebuildCoefficients()
    }

    @Synchronized
    fun setGains(gainsDb: List<Float>) {
        require(gainsDb.size == BAND_COUNT) { "Expected exactly $BAND_COUNT graphic EQ gains" }
        gains = FloatArray(BAND_COUNT) { index ->
            (if (gainsDb[index].isFinite()) gainsDb[index] else 0f)
                .coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        }
        rebuildCoefficients()
    }

    fun allGainsDb(): List<Float> = gains.toList()

    /**
     * Returns the actual cascaded magnitude response of the current coefficient
     * bank at a frequency. This is also used by DSP regression tests.
     */
    fun frequencyResponseDb(frequencyHz: Float): Float {
        val rate = sampleRate.takeIf { it > 0 } ?: 48_000
        val frequency = frequencyHz.toDouble().coerceIn(1.0, rate * 0.499)
        val bank = filterBank
        var totalDb = 0.0
        val omega = 2.0 * PI * frequency / rate
        val realZ1 = cos(omega)
        val imagZ1 = -sin(omega)
        val realZ2 = cos(2.0 * omega)
        val imagZ2 = -sin(2.0 * omega)
        for (index in bank.activeIndices) {
            val c = bank.coefficients[index]
            val nr = c.b0 + c.b1 * realZ1 + c.b2 * realZ2
            val ni = c.b1 * imagZ1 + c.b2 * imagZ2
            val dr = 1.0 + c.a1 * realZ1 + c.a2 * realZ2
            val di = c.a1 * imagZ1 + c.a2 * imagZ2
            val numerator = nr * nr + ni * ni
            val denominator = dr * dr + di * di
            if (numerator > 0.0 && denominator > 0.0) {
                totalDb += 10.0 * kotlin.math.log10(numerator / denominator)
            }
        }
        return totalDb.toFloat()
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        inputFormat = inputAudioFormat
        // Promote integer PCM to float before any boost so the following DSP
        // limiter can protect peaks without an earlier 16-bit clipping stage.
        outputFormat = if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            AudioProcessor.AudioFormat(
                inputAudioFormat.sampleRate,
                inputAudioFormat.channelCount,
                C.ENCODING_PCM_FLOAT
            )
        } else inputAudioFormat
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        allocateFilterState()
        transitionFrameCount = (sampleRate * TRANSITION_SECONDS).toInt().coerceAtLeast(1)
        filterBank = buildFilterBank(gains, sampleRate)
        oldFilterBank = null
        return outputFormat
    }

    override fun isActive(): Boolean = outputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return

        val inputBytesPerSample = if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) {
            Float.SIZE_BYTES
        } else Short.SIZE_BYTES
        val outputBytesPerSample = if (outputFormat.encoding == C.ENCODING_PCM_FLOAT) {
            Float.SIZE_BYTES
        } else Short.SIZE_BYTES
        val sampleCount = bytes / inputBytesPerSample
        val outputBytes = sampleCount * outputBytesPerSample

        if (!enabled) {
            resetSignalState()
            oldFilterBank = null
            transitionFramePosition = 0
            val bypass = obtainOutputBuffer(outputBytes, inputBuffer.order())
            if (inputFormat.encoding == C.ENCODING_PCM_16BIT &&
                outputFormat.encoding == C.ENCODING_PCM_FLOAT
            ) {
                val source = inputBuffer.duplicate().order(inputBuffer.order())
                repeat(sampleCount) { bypass.putFloat(source.short.toFloat() / 32768f) }
                inputBuffer.position(inputBuffer.limit())
            } else {
                bypass.put(inputBuffer)
            }
            bypass.flip()
            outputBuffer = bypass
            return
        }

        val output = obtainOutputBuffer(outputBytes, inputBuffer.order())
        val source = inputBuffer.duplicate().order(inputBuffer.order())
        val oldBank = oldFilterBank

        for (sampleIndex in 0 until sampleCount) {
            val channel = sampleIndex % channelCount
            val input = if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) {
                source.float.toDouble()
            } else {
                source.short.toDouble() / 32768.0
            }.let { if (it.isFinite()) it else 0.0 }

            val current = processSample(input, channel, filterBank, x1, x2, y1, y2)
            val rendered = if (oldBank != null) {
                val previous = processSample(input, channel, oldBank, oldX1, oldX2, oldY1, oldY2)
                val mix = ((transitionFramePosition + 1).toDouble() / transitionFrameCount)
                    .coerceIn(0.0, 1.0)
                previous + (current - previous) * mix
            } else {
                current
            }

            if (outputFormat.encoding == C.ENCODING_PCM_FLOAT) {
                output.putFloat(rendered.toFloat())
            } else {
                val quantized = (rendered.coerceIn(-1.0, 0.999969482421875) * 32768.0)
                    .roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                output.putShort(quantized.toShort())
            }

            if (channel == channelCount - 1 && oldBank != null) {
                transitionFramePosition++
                if (transitionFramePosition >= transitionFrameCount) {
                    this.oldFilterBank = null
                }
            }
        }

        inputBuffer.position(inputBuffer.limit())
        output.flip()
        outputBuffer = output
    }

    override fun queueEndOfStream() {
        ended = true
    }

    override fun getOutput(): ByteBuffer {
        val result = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        if (result !== AudioProcessor.EMPTY_BUFFER) reusableOutputBuffer = result
        return result
    }

    override fun isEnded(): Boolean = ended && outputBuffer === AudioProcessor.EMPTY_BUFFER

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        reusableOutputBuffer = null
        ended = false
        oldFilterBank = null
        transitionFramePosition = 0
        resetSignalState()
        if (sampleRate > 0) filterBank = buildFilterBank(gains, sampleRate)
    }

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
        sampleRate = 0
        channelCount = 0
        filterBank = FilterBank(emptyArray(), IntArray(0))
        x1 = Array(BAND_COUNT) { DoubleArray(0) }
        x2 = Array(BAND_COUNT) { DoubleArray(0) }
        y1 = Array(BAND_COUNT) { DoubleArray(0) }
        y2 = Array(BAND_COUNT) { DoubleArray(0) }
        oldX1 = Array(BAND_COUNT) { DoubleArray(0) }
        oldX2 = Array(BAND_COUNT) { DoubleArray(0) }
        oldY1 = Array(BAND_COUNT) { DoubleArray(0) }
        oldY2 = Array(BAND_COUNT) { DoubleArray(0) }
    }

    @Synchronized
    private fun rebuildCoefficients() {
        if (sampleRate <= 0) return
        val next = buildFilterBank(gains, sampleRate)
        oldFilterBank = filterBank.takeIf { it.coefficients.isNotEmpty() }
        copyState(x1, oldX1)
        copyState(x2, oldX2)
        copyState(y1, oldY1)
        copyState(y2, oldY2)
        filterBank = next
        transitionFramePosition = 0
    }

    private fun allocateFilterState() {
        x1 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        x2 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        y1 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        y2 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        oldX1 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        oldX2 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        oldY1 = Array(BAND_COUNT) { DoubleArray(channelCount) }
        oldY2 = Array(BAND_COUNT) { DoubleArray(channelCount) }
    }

    private fun resetSignalState() {
        for (band in 0 until BAND_COUNT) {
            for (channel in 0 until channelCount) {
                x1[band][channel] = 0.0
                x2[band][channel] = 0.0
                y1[band][channel] = 0.0
                y2[band][channel] = 0.0
                oldX1[band][channel] = 0.0
                oldX2[band][channel] = 0.0
                oldY1[band][channel] = 0.0
                oldY2[band][channel] = 0.0
            }
        }
    }

    private fun processSample(
        input: Double,
        channel: Int,
        bank: FilterBank,
        stateX1: Array<DoubleArray>,
        stateX2: Array<DoubleArray>,
        stateY1: Array<DoubleArray>,
        stateY2: Array<DoubleArray>
    ): Double {
        var value = input
        for (index in bank.activeIndices) {
            val c = bank.coefficients[index]
            val out = c.b0 * value + c.b1 * stateX1[index][channel] +
                c.b2 * stateX2[index][channel] - c.a1 * stateY1[index][channel] -
                c.a2 * stateY2[index][channel]
            stateX2[index][channel] = stateX1[index][channel]
            stateX1[index][channel] = value
            stateY2[index][channel] = stateY1[index][channel]
            stateY1[index][channel] = if (out.isFinite()) out else 0.0
            value = stateY1[index][channel]
        }
        return if (value.isFinite()) value else 0.0
    }

    private fun obtainOutputBuffer(bytes: Int, byteOrder: ByteOrder): ByteBuffer {
        val reusable = reusableOutputBuffer
        if (reusable != null && !reusable.hasRemaining() && reusable.capacity() >= bytes) {
            reusable.clear()
            reusable.limit(bytes)
            reusable.order(byteOrder)
            reusableOutputBuffer = null
            return reusable
        }
        return ByteBuffer.allocateDirect(bytes).order(byteOrder)
    }

    private fun copyState(source: Array<DoubleArray>, target: Array<DoubleArray>) {
        for (index in source.indices) {
            if (source[index].size == target[index].size) {
                source[index].copyInto(target[index])
            }
        }
    }

    private fun buildFilterBank(gainsDb: FloatArray, rate: Int): FilterBank {
        if (rate <= 0) return FilterBank(emptyArray(), IntArray(0))
        val maxFrequency = minOf(20_000.0, rate * 0.49)
        val lowLog = ln(20.0)
        val highLog = ln(maxFrequency.coerceAtLeast(20.01))
        val coefficients = Array(BAND_COUNT) { index ->
            val frequency = exp(lowLog + (highLog - lowLog) * index / (BAND_COUNT - 1))
            val gain = gainsDb[index].toDouble().coerceIn(MIN_GAIN_DB.toDouble(), MAX_GAIN_DB.toDouble())
            val amplitude = 10.0.pow(gain / 40.0)
            val omega = 2.0 * PI * frequency / rate
            val alpha = sin(omega) / (2.0 * GRAPHIC_Q)
            val cosine = cos(omega)
            val a0 = 1.0 + alpha / amplitude
            Coefficients(
                b0 = (1.0 + alpha * amplitude) / a0,
                b1 = (-2.0 * cosine) / a0,
                b2 = (1.0 - alpha * amplitude) / a0,
                a1 = (-2.0 * cosine) / a0,
                a2 = (1.0 - alpha / amplitude) / a0,
                active = kotlin.math.abs(gain) >= ACTIVE_GAIN_EPSILON_DB
            )
        }
        return FilterBank(coefficients, coefficients.indices.filter { coefficients[it].active }.toIntArray())
    }

    companion object {
        const val BAND_COUNT = 64
        const val MIN_GAIN_DB = -12f
        const val MAX_GAIN_DB = 12f
        private const val GRAPHIC_Q = 8.6
        private const val ACTIVE_GAIN_EPSILON_DB = 0.0001
        private const val TRANSITION_SECONDS = 0.020
    }
}
