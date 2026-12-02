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
import kotlin.math.sin

data class EqBandSettings(
    val frequencyHz: Float,
    val gainDb: Float = 0f,
    val q: Float = 1f
)

@UnstableApi
class ParametricEqAudioProcessor : AudioProcessor {
    private data class Coefficients(
        val b0: Double, val b1: Double, val b2: Double,
        val a1: Double, val a2: Double,
        val active: Boolean
    )

    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var ended = false
    private var sampleRate = 0
    private var channelCount = 0
    private var x1 = Array(0) { DoubleArray(0) }
    private var x2 = Array(0) { DoubleArray(0) }
    private var y1 = Array(0) { DoubleArray(0) }
    private var y2 = Array(0) { DoubleArray(0) }
    // A second, preallocated state bank lets coefficient updates crossfade
    // without allocating filter state on the audio thread.
    private var oldX1 = Array(0) { DoubleArray(0) }
    private var oldX2 = Array(0) { DoubleArray(0) }
    private var oldY1 = Array(0) { DoubleArray(0) }
    private var oldY2 = Array(0) { DoubleArray(0) }

    @Volatile private var settings: Array<EqBandSettings> = createDefaultBands()
    @Volatile private var coefficients: Array<Coefficients> = emptyArray()
    private var activeCoefficients: Array<Coefficients> = emptyArray()
    private var transitionOldCoefficients: Array<Coefficients>? = null
    private var transitionFramePosition = 0
    private var transitionFrameCount = 1
    private var transitionMix = 0.0

    @Volatile var enabled: Boolean = true

    // Validate every public assignment, not only calls through update* methods.
    @Volatile private var preampDbValue: Float = 0f
    var preampDb: Float
        get() = preampDbValue
        set(value) { preampDbValue = (if (value.isFinite()) value else 0f).coerceIn(-18f, 6f) }

    // Optional dynamics stages run after the EQ.
    @Volatile var compressorEnabled: Boolean = false
    @Volatile private var compressorThresholdDbValue: Float = -18f
    var compressorThresholdDb: Float
        get() = compressorThresholdDbValue
        set(value) { compressorThresholdDbValue = (if (value.isFinite()) value else -18f).coerceIn(-36f, 0f) }

    @Volatile private var compressorRatioValue: Float = 2f
    var compressorRatio: Float
        get() = compressorRatioValue
        set(value) { compressorRatioValue = (if (value.isFinite()) value else 2f).coerceIn(1f, 10f) }

    @Volatile var limiterEnabled: Boolean = true
    @Volatile private var limiterCeilingDbValue: Float = -1f
    var limiterCeilingDb: Float
        get() = limiterCeilingDbValue
        set(value) { limiterCeilingDbValue = (if (value.isFinite()) value else -1f).coerceIn(-6f, 0f) }
    private var dynamicsEnvelope = DoubleArray(0)
    private var limiterEnvelope = DoubleArray(0)
    private var dynamicsSampleRate = 0
    // Audio-thread-owned gain state. UI updates only change preampDbValue;
    // the actual gain follows it smoothly over roughly 15 ms.
    private var currentPreampGain = 1.0

    fun updatePreampDb(value: Float) {
        preampDb = value
    }

    fun updateCompressor(thresholdDb: Float, ratio: Float, enabled: Boolean) {
        compressorThresholdDb = thresholdDb
        compressorRatio = ratio
        compressorEnabled = enabled
    }

    fun updateLimiter(ceilingDb: Float, enabled: Boolean) {
        limiterCeilingDb = ceilingDb
        limiterEnabled = enabled
    }

    private fun processDynamics(
        input: Double,
        channel: Int,
        compressorActive: Boolean,
        compressorThreshold: Double,
        compressorRatioInverse: Double,
        limiterActive: Boolean,
        limiterCeiling: Double,
        envelopeRelease: Double
    ): Double {
        // Never allow a malformed decoder sample to poison filter/envelope state.
        val safeInput = if (input.isFinite()) input else 0.0
        val absInput = kotlin.math.abs(safeInput)
        val compEnv = maxOf(absInput, dynamicsEnvelope[channel] * envelopeRelease)
        dynamicsEnvelope[channel] = compEnv
        var value = safeInput
        if (compressorActive && compEnv > compressorThreshold) {
            val compressed = compressorThreshold *
                (compEnv / compressorThreshold).pow(compressorRatioInverse)
            value *= compressed / compEnv
        }
        if (limiterActive) {
            val peak = maxOf(kotlin.math.abs(value), limiterEnvelope[channel] * envelopeRelease)
            limiterEnvelope[channel] = peak
            if (peak > limiterCeiling && peak > 0.0) value *= limiterCeiling / peak
        }
        return if (value.isFinite()) value else 0.0
    }
    val bandCount: Int get() = settings.size

    fun bandSettings(index: Int): EqBandSettings = settings[index]

    /** Update a complete EQ curve in one coefficient rebuild. */
    @Synchronized
    fun setBandGains(gainsDb: List<Float>) {
        require(gainsDb.size == settings.size) { "Expected ${settings.size} EQ gains" }
        settings = Array(settings.size) { index ->
            settings[index].copy(
                gainDb = (if (gainsDb[index].isFinite()) gainsDb[index] else 0f).coerceIn(-12f, 12f)
            )
        }
        rebuildCoefficients()
    }

    @Synchronized
    fun setBand(index: Int, frequencyHz: Float, gainDb: Float, q: Float) {
        require(index in settings.indices)
        val nyquistLimit = if (sampleRate > 0) sampleRate * 0.49f else 20000f
        val updated = settings.copyOf()
        val previous = settings[index]
        updated[index] = EqBandSettings(
            frequencyHz = (if (frequencyHz.isFinite()) frequencyHz else previous.frequencyHz)
                .coerceIn(20f, nyquistLimit.coerceAtLeast(20f)),
            gainDb = (if (gainDb.isFinite()) gainDb else 0f).coerceIn(-12f, 12f),
            q = (if (q.isFinite()) q else previous.q).coerceIn(0.1f, 10f)
        )
        settings = updated
        rebuildCoefficients()
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        inputFormat = inputAudioFormat
        outputFormat = inputAudioFormat
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        dynamicsSampleRate = sampleRate
        currentPreampGain = 10.0.pow(preampDb.toDouble() / 20.0)
        dynamicsEnvelope = DoubleArray(channelCount)
        limiterEnvelope = DoubleArray(channelCount)
        x1 = Array(bandCount) { DoubleArray(channelCount) }
        x2 = Array(bandCount) { DoubleArray(channelCount) }
        y1 = Array(bandCount) { DoubleArray(channelCount) }
        y2 = Array(bandCount) { DoubleArray(channelCount) }
        oldX1 = Array(bandCount) { DoubleArray(channelCount) }
        oldX2 = Array(bandCount) { DoubleArray(channelCount) }
        oldY1 = Array(bandCount) { DoubleArray(channelCount) }
        oldY2 = Array(bandCount) { DoubleArray(channelCount) }
        transitionFrameCount = (sampleRate * 0.020).toInt().coerceAtLeast(1)
        rebuildCoefficients()
        activeCoefficients = coefficients
        transitionOldCoefficients = null
        return outputFormat
    }

    override fun isActive(): Boolean =
        outputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        if (!enabled) {
            val bypass = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            bypass.put(inputBuffer)
            bypass.flip()
            outputBuffer = bypass
            return
        }
        val output = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        val latestCoefficients = coefficients
        if (latestCoefficients !== activeCoefficients && transitionOldCoefficients == null) {
            // A new immutable coefficient snapshot arrived from the UI.
            // Preserve the currently audible bank as the old side of a short
            // crossfade; the active state bank becomes the new side.
            for (band in 0 until bandCount) {
                for (channel in 0 until channelCount) {
                    oldX1[band][channel] = x1[band][channel]
                    oldX2[band][channel] = x2[band][channel]
                    oldY1[band][channel] = y1[band][channel]
                    oldY2[band][channel] = y2[band][channel]
                    if (latestCoefficients[band].active != activeCoefficients[band].active) {
                        // A band entering or leaving bypass starts with clean state.
                        x1[band][channel] = 0.0
                        x2[band][channel] = 0.0
                        y1[band][channel] = 0.0
                        y2[band][channel] = 0.0
                    }
                }
            }
            transitionOldCoefficients = activeCoefficients
            activeCoefficients = latestCoefficients
            transitionFramePosition = 0
        }
        var oldFilterSnapshot = transitionOldCoefficients
        val filterSnapshot = activeCoefficients
        val targetPreampGain = 10.0.pow(preampDb.toDouble() / 20.0)
        // Snapshot dynamics controls and precompute transcendental values once
        // per buffer, not once for every audio sample.
        val compressorActive = compressorEnabled
        val compressorThreshold = 10.0.pow(compressorThresholdDb.toDouble() / 20.0)
        val compressorRatioInverse = 1.0 /
            compressorRatio.toDouble().coerceIn(1.0, 10.0)
        val limiterActive = limiterEnabled
        val limiterCeiling = 10.0.pow(limiterCeilingDb.toDouble() / 20.0)
        val envelopeRelease = exp(-1.0 /
            (dynamicsSampleRate.coerceAtLeast(8000) * 0.080))
        // Gain is advanced once per audio frame (left/right share one value),
        // preserving stereo balance while smoothing over roughly 15 ms.
        val smoothing = exp(-1.0 / (sampleRate.coerceAtLeast(1) * 0.015))
        val gainStep = 1.0 - smoothing
        val bands = minOf(filterSnapshot.size, bandCount)
        if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
            while (inputBuffer.remaining() >= 2) {
                val sample = inputBuffer.short.toDouble() / 32768.0
                val channel = ((output.position() / 2) % channelCount)
                // One gain step per complete frame for both PCM16 and float.
                if (channel == 0) currentPreampGain += (targetPreampGain - currentPreampGain) * gainStep
                val preFiltered = sample * currentPreampGain
                var value = processFilter(
                    preFiltered, channel, filterSnapshot, bands, x1, x2, y1, y2
                )
                if (oldFilterSnapshot != null) {
                    if (channel == 0) {
                        transitionMix = (transitionFramePosition.toDouble() /
                            transitionFrameCount).coerceIn(0.0, 1.0)
                    }
                    val oldValue = processFilter(
                        preFiltered, channel, oldFilterSnapshot!!, bands,
                        oldX1, oldX2, oldY1, oldY2
                    )
                    value = oldValue * (1.0 - transitionMix) + value * transitionMix
                    if (channel == channelCount - 1) {
                        transitionFramePosition++
                        if (transitionFramePosition >= transitionFrameCount) {
                            transitionOldCoefficients = null
                            oldFilterSnapshot = null
                        }
                    }
                }
                val processed = processDynamics(
                    value, channel, compressorActive, compressorThreshold,
                    compressorRatioInverse, limiterActive, limiterCeiling, envelopeRelease
                )
                output.putShort((processed.coerceIn(-1.0, 0.999969) * 32768.0).toInt().toShort())
            }
        } else {
            while (inputBuffer.remaining() >= 4) {
                val rawSample = inputBuffer.float.toDouble()
                val sample = if (rawSample.isFinite()) rawSample else 0.0
                val channel = ((output.position() / 4) % channelCount)
                // Advance gain once per frame, not once per channel, so a live
                // preamp ramp cannot skew the stereo image.
                if (channel == 0) {
                    currentPreampGain += (targetPreampGain - currentPreampGain) * gainStep
                }
                val preFiltered = sample * currentPreampGain
                var value = processFilter(
                    preFiltered, channel, filterSnapshot, bands, x1, x2, y1, y2
                )
                if (oldFilterSnapshot != null) {
                    if (channel == 0) {
                        transitionMix = (transitionFramePosition.toDouble() /
                            transitionFrameCount).coerceIn(0.0, 1.0)
                    }
                    val oldValue = processFilter(
                        preFiltered, channel, oldFilterSnapshot!!, bands,
                        oldX1, oldX2, oldY1, oldY2
                    )
                    value = oldValue * (1.0 - transitionMix) + value * transitionMix
                    if (channel == channelCount - 1) {
                        transitionFramePosition++
                        if (transitionFramePosition >= transitionFrameCount) {
                            transitionOldCoefficients = null
                            oldFilterSnapshot = null
                        }
                    }
                }
                val processed = processDynamics(value, channel)
                output.putFloat(processed.coerceIn(-1.0, 1.0).toFloat())
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
        outputBuffer = output
    }

    override fun queueEndOfStream() { ended = true }

    override fun getOutput(): ByteBuffer {
        val result = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return result
    }

    override fun isEnded(): Boolean = ended && !outputBuffer.hasRemaining()

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        ended = false
        activeCoefficients = coefficients
        transitionOldCoefficients = null
        transitionFramePosition = 0
        transitionMix = 0.0
        // Start each flushed playback segment at the selected gain. Live
        // parameter changes after playback begins are smoothed in queueInput.
        currentPreampGain = 10.0.pow(preampDb.toDouble() / 20.0)
        dynamicsEnvelope.fill(0.0)
        limiterEnvelope.fill(0.0)
        for (band in 0 until bandCount) {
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

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
        sampleRate = 0
        dynamicsSampleRate = 0
        dynamicsEnvelope = DoubleArray(0)
        limiterEnvelope = DoubleArray(0)
        channelCount = 0
        coefficients = emptyArray()
        activeCoefficients = emptyArray()
        transitionOldCoefficients = null
        x1 = Array(0) { DoubleArray(0) }
        x2 = Array(0) { DoubleArray(0) }
        y1 = Array(0) { DoubleArray(0) }
        y2 = Array(0) { DoubleArray(0) }
        oldX1 = Array(0) { DoubleArray(0) }
        oldX2 = Array(0) { DoubleArray(0) }
        oldY1 = Array(0) { DoubleArray(0) }
        oldY2 = Array(0) { DoubleArray(0) }
    }

    private fun processFilter(
        input: Double,
        channel: Int,
        filterCoefficients: Array<Coefficients>,
        bands: Int,
        stateX1: Array<DoubleArray>,
        stateX2: Array<DoubleArray>,
        stateY1: Array<DoubleArray>,
        stateY2: Array<DoubleArray>
    ): Double {
        var value = input
        for (band in 0 until minOf(bands, filterCoefficients.size)) {
            val c = filterCoefficients[band]
            if (!c.active) continue
            val out = c.b0 * value + c.b1 * stateX1[band][channel] +
                c.b2 * stateX2[band][channel] - c.a1 * stateY1[band][channel] -
                c.a2 * stateY2[band][channel]
            stateX2[band][channel] = stateX1[band][channel]
            stateX1[band][channel] = value
            stateY2[band][channel] = stateY1[band][channel]
            stateY1[band][channel] = out
            value = out
        }
        return value
    }

    @Synchronized
    private fun rebuildCoefficients() {
        if (sampleRate <= 0) return
        coefficients = settings.map { band ->
            val frequency = band.frequencyHz.coerceIn(20f, sampleRate * 0.49f).toDouble()
            val qValue = band.q.toDouble().coerceIn(0.1, 10.0)
            val a = 10.0.pow(band.gainDb.toDouble() / 40.0)
            val omega = 2.0 * PI * frequency / sampleRate
            val alpha = sin(omega) / (2.0 * qValue)
            val cosOmega = cos(omega)
            val a0 = 1.0 + alpha / a
            Coefficients(
                b0 = (1.0 + alpha * a) / a0,
                b1 = (-2.0 * cosOmega) / a0,
                b2 = (1.0 - alpha * a) / a0,
                a1 = (-2.0 * cosOmega) / a0,
                a2 = (1.0 - alpha / a) / a0,
                active = kotlin.math.abs(band.gainDb) >= 0.0001f
            )
        }.toTypedArray()
    }

    companion object {
        private fun createDefaultBands(): Array<EqBandSettings> {
            val low = ln(20.0)
            val high = ln(20000.0)
            return Array(64) { index ->
                val fraction = index / 63.0
                EqBandSettings(exp(low + (high - low) * fraction).toFloat())
            }
        }
    }
}
