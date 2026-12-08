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

enum class EqFilterType { PEAKING, LOW_SHELF, HIGH_SHELF, LOW_PASS, HIGH_PASS, NOTCH }

data class EqBandSettings(
    val frequencyHz: Float,
    val gainDb: Float = 0f,
    val q: Float = 1f,
    val filterType: EqFilterType = EqFilterType.PEAKING,
    val enabled: Boolean = true
)

@UnstableApi
class ParametricEqAudioProcessor : AudioProcessor {
    private data class Coefficients(
        val b0: Double, val b1: Double, val b2: Double,
        val a1: Double, val a2: Double,
        val active: Boolean
    )

    // Publish coefficients and their compact active-index list as one snapshot.
    private data class FilterBank(
        val coefficients: Array<Coefficients>,
        val activeIndices: IntArray
    )

    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    // Reuse the previous direct buffer once Media3 has consumed its output.
    private var reusableOutputBuffer: ByteBuffer? = null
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
    @Volatile private var filterBank = FilterBank(emptyArray(), IntArray(0))
    private var activeFilterBank = filterBank
    private var transitionOldFilterBank: FilterBank? = null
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
    private var compressorEnvelope = 0.0
    private var limiterEnvelope = 0.0
    private var frameSamples = DoubleArray(0)
    private var dynamicsSampleRate = 0
    private val pcm16Quantizer = Pcm16DitherQuantizer(noiseShapingEnabled = true)
    // ReplayGain and user preamp are independent gain stages. Both target values
    // are published safely and smoothed on the audio thread over roughly 15 ms.
    @Volatile private var replayGainTarget = 1.0
    private var currentReplayGainGain = 1.0
    private var currentPreampGain = 1.0

    fun setReplayGainGain(value: Float) {
        replayGainTarget = if (value.isFinite()) value.toDouble().coerceIn(0.0, 16.0) else 1.0
    }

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

    /**
     * Applies stereo-linked compressor and limiter gains to one complete PCM frame.
     * A common gain for every channel preserves the stereo image on transients.
     */
    private fun processDynamicsFrame(
        frame: DoubleArray,
        compressorActive: Boolean,
        compressorThreshold: Double,
        compressorRatioInverse: Double,
        limiterActive: Boolean,
        limiterCeiling: Double,
        envelopeRelease: Double
    ) {
        var framePeak = 0.0
        for (channel in frame.indices) {
            val value = if (frame[channel].isFinite()) frame[channel] else 0.0
            frame[channel] = value
            framePeak = maxOf(framePeak, kotlin.math.abs(value))
        }

        var commonGain = 1.0
        val compressorLevel = if (compressorActive) {
            maxOf(framePeak, compressorEnvelope * envelopeRelease)
        } else {
            0.0
        }
        compressorEnvelope = compressorLevel
        if (compressorActive && compressorLevel > compressorThreshold && compressorLevel > 0.0) {
            val compressed = compressorThreshold *
                (compressorLevel / compressorThreshold).pow(compressorRatioInverse)
            commonGain *= compressed / compressorLevel
        }

        val postCompressorPeak = framePeak * commonGain
        val limiterLevel = if (limiterActive) {
            maxOf(postCompressorPeak, limiterEnvelope * envelopeRelease)
        } else {
            0.0
        }
        limiterEnvelope = limiterLevel
        if (limiterActive && limiterLevel > limiterCeiling && limiterLevel > 0.0) {
            commonGain *= limiterCeiling / limiterLevel
        }

        for (channel in frame.indices) {
            val processed = frame[channel] * commonGain
            frame[channel] = if (processed.isFinite()) processed else 0.0
        }
    }

    val bandCount: Int get() = settings.size

    fun bandSettings(index: Int): EqBandSettings = settings[index]

    fun frequencyResponseDb(frequencyHz: Float): Float {
        val rate = sampleRate.takeIf { it > 0 }?.toDouble() ?: 48_000.0
        val frequency = frequencyHz.toDouble().coerceIn(1.0, rate * 0.499)
        val omega = 2.0 * PI * frequency / rate
        var totalDb = 0.0
        val bank = filterBank
        for (index in bank.activeIndices) {
            totalDb += coefficientMagnitudeDb(bank.coefficients[index], omega)
        }
        return totalDb.toFloat()
    }

    fun resetBand(index: Int) {
        require(index in settings.indices)
        setBands(settings.toMutableList().also { it[index] = createDefaultBands()[index] })
    }

    fun resetAllBands() {
        setBands(createDefaultBands().toList())
    }

    /** Presets are peaking-EQ curves; clear specialty filter modes before applying one. */
    fun resetFilterTypesToPeaking() {
        settings = Array(settings.size) { index ->
            settings[index].copy(filterType = EqFilterType.PEAKING, enabled = true)
        }
        rebuildCoefficients()
    }

    /**
     * Estimates the maximum magnitude response of the complete cascaded EQ.
     * Uses the same peaking-biquad coefficients as the audio path and evaluates
     * a logarithmic frequency grid plus every band center. This is a practical
     * headroom estimate, not a true-peak or inter-sample-peak measurement.
     */
    fun estimateMaximumEqBoostDb(
        sampleRateHz: Int = sampleRate.takeIf { it > 0 } ?: 48_000
    ): Float {
        val rate = sampleRateHz.coerceAtLeast(8_000).toDouble()
        val bands = settings
        val activeBands = bands.filter(::isFilterActive)
        if (activeBands.isEmpty()) return 0f

        val minFrequency = 20.0
        val maxFrequency = minOf(20_000.0, rate * 0.49)
        if (maxFrequency <= minFrequency) return 0f

        val candidates = ArrayList<Double>(2_200)
        val gridSteps = 2_048
        val logRange = ln(maxFrequency / minFrequency)
        for (step in 0..gridSteps) {
            candidates += minFrequency * exp(logRange * step / gridSteps)
        }
        activeBands.forEach { band ->
            val center = band.frequencyHz.toDouble().coerceIn(minFrequency, maxFrequency)
            candidates += center
            candidates += (center * 0.99).coerceAtLeast(minFrequency)
            candidates += (center * 1.01).coerceAtMost(maxFrequency)
        }

        val coefficients = activeBands.map { band -> buildCoefficients(band, rate) }

        var maximumDb = 0.0
        for (frequency in candidates) {
            val omega = 2.0 * PI * frequency / rate
            val cosine1 = cos(omega)
            val sine1 = sin(omega)
            val cosine2 = cos(2.0 * omega)
            val sine2 = sin(2.0 * omega)
            var cascadeDb = 0.0
            for (coefficient in coefficients) {
                cascadeDb += coefficientMagnitudeDb(coefficient, omega)
            }
            if (cascadeDb.isFinite()) maximumDb = maxOf(maximumDb, cascadeDb)
        }
        return maximumDb.toFloat().coerceAtLeast(0f)
    }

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

    /** Replace a complete validated EQ curve with one coefficient rebuild. */
    @Synchronized
    fun setBands(bands: List<EqBandSettings>) {
        require(bands.size == settings.size) { "Expected ${settings.size} EQ bands" }
        require(bands.all { band ->
            band.frequencyHz.isFinite() && band.gainDb.isFinite() && band.q.isFinite()
        }) { "EQ band values must be finite" }
        val nyquistLimit = if (sampleRate > 0) sampleRate * 0.49f else 20000f
        settings = Array(bands.size) { index ->
            val band = bands[index]
            EqBandSettings(
                frequencyHz = band.frequencyHz.coerceIn(20f, nyquistLimit.coerceAtLeast(20f)),
                gainDb = band.gainDb.coerceIn(-12f, 12f),
                q = band.q.coerceIn(0.1f, 10f),
                filterType = band.filterType,
                enabled = band.enabled
            )
        }
        rebuildCoefficients()
    }

    @Synchronized
    fun setBand(
        index: Int,
        frequencyHz: Float,
        gainDb: Float,
        q: Float,
        filterType: EqFilterType = settings[index].filterType,
        enabled: Boolean = settings[index].enabled
    ) {
        require(index in settings.indices)
        val nyquistLimit = if (sampleRate > 0) sampleRate * 0.49f else 20000f
        val updated = settings.copyOf()
        val previous = settings[index]
        updated[index] = EqBandSettings(
            frequencyHz = (if (frequencyHz.isFinite()) frequencyHz else previous.frequencyHz)
                .coerceIn(20f, nyquistLimit.coerceAtLeast(20f)),
            gainDb = (if (gainDb.isFinite()) gainDb else 0f).coerceIn(-12f, 12f),
            q = (if (q.isFinite()) q else previous.q).coerceIn(0.1f, 10f),
            filterType = filterType,
            enabled = enabled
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
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        inputFormat = inputAudioFormat
        outputFormat = inputAudioFormat
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        pcm16Quantizer.configure(channelCount)
        dynamicsSampleRate = sampleRate
        currentReplayGainGain = replayGainTarget
        currentPreampGain = 10.0.pow(preampDb.toDouble() / 20.0)
        compressorEnvelope = 0.0
        limiterEnvelope = 0.0
        frameSamples = DoubleArray(channelCount)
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
        activeFilterBank = filterBank
        transitionOldFilterBank = null
        return outputFormat
    }

    override fun isActive(): Boolean =
        outputFormat != AudioProcessor.AudioFormat.NOT_SET

    /**
     * A disabled processor is a true bypass. Discard old filter and dynamics
     * history so re-enabling DSP cannot resurrect stale state or create a
     * transient from audio processed before the bypass interval.
     */
    private fun resetSignalStateForBypass() {
        currentPreampGain = 1.0
        compressorEnvelope = 0.0
        limiterEnvelope = 0.0
        transitionOldFilterBank = null
        activeFilterBank = filterBank
        transitionFramePosition = 0
        transitionMix = 0.0
        frameSamples.fill(0.0)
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

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        if (!enabled) {
            resetSignalStateForBypass()
            val bypass = obtainOutputBuffer(bytes)
            if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) {
                // Disabling EQ must not turn the processor into a NaN/Infinity
                // passthrough. Preserve finite samples bit-for-bit.
                val samples = inputBuffer.duplicate().order(inputBuffer.order())
                while (samples.remaining() >= Float.SIZE_BYTES) {
                    val sample = samples.float
                    bypass.putFloat(if (sample.isFinite()) sample else 0f)
                }
                // Keep any malformed trailing bytes unchanged rather than
                // reading a partial float; Media3 normally supplies full frames.
                while (samples.hasRemaining()) bypass.put(samples.get())
            } else {
                bypass.put(inputBuffer)
            }
            bypass.flip()
            outputBuffer = bypass
            return
        }
        val bytesPerSample = if (inputFormat.encoding == C.ENCODING_PCM_16BIT) 2 else 4
        val bytesPerFrame = bytesPerSample * channelCount
        if (channelCount <= 0 || bytesPerFrame <= 0 || bytes % bytesPerFrame != 0) {
            // Preserve malformed/trailing data rather than indexing a partial PCM frame.
            val bypass = obtainOutputBuffer(bytes)
            bypass.put(inputBuffer)
            bypass.flip()
            outputBuffer = bypass
            return
        }

        val output = obtainOutputBuffer(bytes)
        val latestFilterBank = filterBank
        if (latestFilterBank !== activeFilterBank && transitionOldFilterBank == null) {
            // Snapshot the audible filter state before switching coefficient banks.
            for (band in 0 until bandCount) {
                for (channel in 0 until channelCount) {
                    oldX1[band][channel] = x1[band][channel]
                    oldX2[band][channel] = x2[band][channel]
                    oldY1[band][channel] = y1[band][channel]
                    oldY2[band][channel] = y2[band][channel]
                    if (latestFilterBank.coefficients[band].active != activeFilterBank.coefficients[band].active) {
                        x1[band][channel] = 0.0
                        x2[band][channel] = 0.0
                        y1[band][channel] = 0.0
                        y2[band][channel] = 0.0
                    }
                }
            }
            transitionOldFilterBank = activeFilterBank
            activeFilterBank = latestFilterBank
            transitionFramePosition = 0
        }

        var oldFilterSnapshot = transitionOldFilterBank
        val filterSnapshot = activeFilterBank
        val targetPreampDb = preampDb
        // Bit-perfect float bypass is safe only when every source sample is
        // finite. Otherwise NaN/Infinity would leak unchanged to the output.
        val finiteFloatInput = inputFormat.encoding != C.ENCODING_PCM_FLOAT ||
            inputBuffer.duplicate().order(inputBuffer.order()).let { samples ->
                var finite = true
                while (samples.remaining() >= Float.SIZE_BYTES && finite) {
                    finite = samples.float.isFinite()
                }
                finite && !samples.hasRemaining()
            }
        val canUseBitPerfectBypass =
            finiteFloatInput &&
                filterSnapshot.activeIndices.isEmpty() &&
                oldFilterSnapshot == null &&
                targetPreampDb == 0f &&
                replayGainTarget == 1.0 &&
                kotlin.math.abs(currentReplayGainGain - 1.0) <= 1e-6 &&
                kotlin.math.abs(currentPreampGain - 1.0) <= 1e-6 &&
                !compressorEnabled &&
                !limiterEnabled
        if (canUseBitPerfectBypass) {
            // With every DSP stage disabled, preserve the original PCM bytes.
            // Clear dynamics history exactly as the normal inactive stages do.
            currentPreampGain = 1.0
            compressorEnvelope = 0.0
            limiterEnvelope = 0.0
            output.put(inputBuffer)
            output.flip()
            outputBuffer = output
            return
        }
        val targetPreampGain = 10.0.pow(targetPreampDb.toDouble() / 20.0)
        // Snapshot controls and precompute transcendental values once per buffer.
        val compressorActive = compressorEnabled
        val compressorThreshold = 10.0.pow(compressorThresholdDb.toDouble() / 20.0)
        val compressorRatioInverse = 1.0 /
            compressorRatio.toDouble().coerceIn(1.0, 10.0)
        val limiterActive = limiterEnabled
        val limiterCeiling = 10.0.pow(limiterCeilingDb.toDouble() / 20.0)
        val envelopeRelease = exp(-1.0 /
            (dynamicsSampleRate.coerceAtLeast(8000) * 0.080))
        val smoothing = exp(-1.0 / (sampleRate.coerceAtLeast(1) * 0.015))
        val gainStep = 1.0 - smoothing
        val targetReplayGain = replayGainTarget
        while (inputBuffer.remaining() >= bytesPerFrame) {
            for (channel in 0 until channelCount) {
                val sample = if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
                    inputBuffer.short.toDouble() / 32768.0
                } else {
                    val raw = inputBuffer.float.toDouble()
                    if (raw.isFinite()) raw else 0.0
                }
                if (channel == 0) {
                    currentReplayGainGain += (targetReplayGain - currentReplayGainGain) * gainStep
                    currentPreampGain += (targetPreampGain - currentPreampGain) * gainStep
                    if (oldFilterSnapshot != null) {
                        transitionMix = (transitionFramePosition.toDouble() /
                            transitionFrameCount).coerceIn(0.0, 1.0)
                    }
                }
                val preFiltered = sample * currentReplayGainGain * currentPreampGain
                var value = processFilter(
                    preFiltered, channel, filterSnapshot, x1, x2, y1, y2
                )
                if (oldFilterSnapshot != null) {
                    val oldValue = processFilter(
                        preFiltered, channel, oldFilterSnapshot!!,
                        oldX1, oldX2, oldY1, oldY2
                    )
                    value = oldValue * (1.0 - transitionMix) + value * transitionMix
                }
                frameSamples[channel] = value
            }

            processDynamicsFrame(
                frameSamples, compressorActive, compressorThreshold,
                compressorRatioInverse, limiterActive, limiterCeiling, envelopeRelease
            )

            for (channel in 0 until channelCount) {
                val processed = frameSamples[channel]
                if (inputFormat.encoding == C.ENCODING_PCM_16BIT) {
                    output.putShort(pcm16Quantizer.quantize(processed, channel))
                } else {
                    output.putFloat(processed.coerceIn(-1.0, 1.0).toFloat())
                }
            }

            if (oldFilterSnapshot != null) {
                transitionFramePosition++
                if (transitionFramePosition >= transitionFrameCount) {
                    transitionOldFilterBank = null
                    oldFilterSnapshot = null
                }
            }
        }

        inputBuffer.position(inputBuffer.limit())
        output.flip()
        outputBuffer = output
    }

    private fun obtainOutputBuffer(requiredBytes: Int): ByteBuffer {
        val reusable = reusableOutputBuffer
        val buffer = if (
            reusable == null || reusable.capacity() < requiredBytes || reusable.hasRemaining()
        ) {
            ByteBuffer.allocateDirect(requiredBytes).order(ByteOrder.nativeOrder())
        } else {
            reusable
        }
        buffer.clear()
        buffer.order(ByteOrder.nativeOrder())
        buffer.limit(requiredBytes)
        reusableOutputBuffer = buffer
        return buffer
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
        reusableOutputBuffer = null
        ended = false
        activeFilterBank = filterBank
        transitionOldFilterBank = null
        transitionFramePosition = 0
        transitionMix = 0.0
        // Start each flushed playback segment at the selected gain. Live
        // parameter changes after playback begins are smoothed in queueInput.
        currentPreampGain = 10.0.pow(preampDb.toDouble() / 20.0)
        compressorEnvelope = 0.0
        limiterEnvelope = 0.0
        pcm16Quantizer.reset()
        frameSamples.fill(0.0)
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
        compressorEnvelope = 0.0
        limiterEnvelope = 0.0
        frameSamples = DoubleArray(0)
        channelCount = 0
        reusableOutputBuffer = null
        filterBank = FilterBank(emptyArray(), IntArray(0))
        activeFilterBank = filterBank
        transitionOldFilterBank = null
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
        filterBank: FilterBank,
        stateX1: Array<DoubleArray>,
        stateX2: Array<DoubleArray>,
        stateY1: Array<DoubleArray>,
        stateY2: Array<DoubleArray>
    ): Double {
        var value = input
        for (band in filterBank.activeIndices) {
            val c = filterBank.coefficients[band]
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
        val rebuilt = settings.map { band -> buildCoefficients(band, sampleRate.toDouble()) }.toTypedArray()
        val activeIndices = rebuilt.indices.filter { rebuilt[it].active }.toIntArray()
        filterBank = FilterBank(rebuilt, activeIndices)
    }

    private fun isFilterActive(band: EqBandSettings): Boolean =
        band.enabled && when (band.filterType) {
            EqFilterType.PEAKING, EqFilterType.LOW_SHELF, EqFilterType.HIGH_SHELF ->
                kotlin.math.abs(band.gainDb) >= 0.0001f
            EqFilterType.LOW_PASS, EqFilterType.HIGH_PASS, EqFilterType.NOTCH -> true
        }

    private fun buildCoefficients(band: EqBandSettings, rate: Double): Coefficients {
        if (!isFilterActive(band)) {
            return Coefficients(1.0, 0.0, 0.0, 0.0, 0.0, false)
        }
        val frequency = band.frequencyHz.toDouble().coerceIn(20.0, rate * 0.49)
        val qValue = band.q.toDouble().coerceIn(0.1, 10.0)
        val amplitude = 10.0.pow(band.gainDb.toDouble().coerceIn(-12.0, 12.0) / 40.0)
        val omega = 2.0 * PI * frequency / rate
        val cosine = cos(omega)
        val sine = sin(omega)
        val alpha = sine / (2.0 * qValue)
        var b0: Double
        var b1: Double
        var b2: Double
        var a0: Double
        var a1: Double
        var a2: Double
        when (band.filterType) {
            EqFilterType.PEAKING -> {
                a0 = 1.0 + alpha / amplitude
                b0 = 1.0 + alpha * amplitude
                b1 = -2.0 * cosine
                b2 = 1.0 - alpha * amplitude
                a1 = -2.0 * cosine
                a2 = 1.0 - alpha / amplitude
            }
            EqFilterType.NOTCH -> {
                a0 = 1.0 + alpha
                b0 = 1.0
                b1 = -2.0 * cosine
                b2 = 1.0
                a1 = -2.0 * cosine
                a2 = 1.0 - alpha
            }
            EqFilterType.LOW_PASS -> {
                a0 = 1.0 + alpha
                b0 = (1.0 - cosine) / 2.0
                b1 = 1.0 - cosine
                b2 = (1.0 - cosine) / 2.0
                a1 = -2.0 * cosine
                a2 = 1.0 - alpha
            }
            EqFilterType.HIGH_PASS -> {
                a0 = 1.0 + alpha
                b0 = (1.0 + cosine) / 2.0
                b1 = -(1.0 + cosine)
                b2 = (1.0 + cosine) / 2.0
                a1 = -2.0 * cosine
                a2 = 1.0 - alpha
            }
            EqFilterType.LOW_SHELF, EqFilterType.HIGH_SHELF -> {
                val shelfAlpha = sine / 2.0 * kotlin.math.sqrt(2.0)
                val beta = 2.0 * kotlin.math.sqrt(amplitude) * shelfAlpha
                if (band.filterType == EqFilterType.LOW_SHELF) {
                    a0 = (amplitude + 1.0) + (amplitude - 1.0) * cosine + beta
                    b0 = amplitude * ((amplitude + 1.0) - (amplitude - 1.0) * cosine + beta)
                    b1 = 2.0 * amplitude * ((amplitude - 1.0) - (amplitude + 1.0) * cosine)
                    b2 = amplitude * ((amplitude + 1.0) - (amplitude - 1.0) * cosine - beta)
                    a1 = -2.0 * ((amplitude - 1.0) + (amplitude + 1.0) * cosine)
                    a2 = (amplitude + 1.0) + (amplitude - 1.0) * cosine - beta
                } else {
                    a0 = (amplitude + 1.0) - (amplitude - 1.0) * cosine + beta
                    b0 = amplitude * ((amplitude + 1.0) + (amplitude - 1.0) * cosine + beta)
                    b1 = -2.0 * amplitude * ((amplitude - 1.0) + (amplitude + 1.0) * cosine)
                    b2 = amplitude * ((amplitude + 1.0) + (amplitude - 1.0) * cosine - beta)
                    a1 = 2.0 * ((amplitude - 1.0) - (amplitude + 1.0) * cosine)
                    a2 = (amplitude + 1.0) - (amplitude - 1.0) * cosine - beta
                }
            }
        }
        if (!a0.isFinite() || kotlin.math.abs(a0) < 1e-12) {
            return Coefficients(1.0, 0.0, 0.0, 0.0, 0.0, false)
        }
        val normalized = doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        if (normalized.any { !it.isFinite() }) {
            return Coefficients(1.0, 0.0, 0.0, 0.0, 0.0, false)
        }
        return Coefficients(
            normalized[0], normalized[1], normalized[2], normalized[3], normalized[4], true
        )
    }

    private fun coefficientMagnitudeDb(coefficient: Coefficients, omega: Double): Double {
        val cosine1 = cos(omega)
        val sine1 = sin(omega)
        val cosine2 = cos(2.0 * omega)
        val sine2 = sin(2.0 * omega)
        val numeratorReal = coefficient.b0 + coefficient.b1 * cosine1 + coefficient.b2 * cosine2
        val numeratorImaginary = -coefficient.b1 * sine1 - coefficient.b2 * sine2
        val denominatorReal = 1.0 + coefficient.a1 * cosine1 + coefficient.a2 * cosine2
        val denominatorImaginary = -coefficient.a1 * sine1 - coefficient.a2 * sine2
        val numerator = numeratorReal * numeratorReal + numeratorImaginary * numeratorImaginary
        val denominator = denominatorReal * denominatorReal + denominatorImaginary * denominatorImaginary
        return if (numerator > 0.0 && denominator > 0.0) {
            10.0 * kotlin.math.log10(numerator / denominator)
        } else 0.0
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
