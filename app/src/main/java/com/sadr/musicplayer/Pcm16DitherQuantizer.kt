package com.sadr.musicplayer

import kotlin.math.roundToInt

/**
 * Converts processed double-precision samples to PCM16 with TPDF dither and
 * first-order error-feedback noise shaping. The state is owned by the audio
 * processor and must only be touched on its audio thread.
 */
internal class Pcm16DitherQuantizer(
    private val noiseShapingEnabled: Boolean = true,
    private val noiseShapingAmount: Double = 0.85
) {
    private var errors = DoubleArray(0)
    private var randomStates = LongArray(0)

    init {
        require(noiseShapingAmount.isFinite() && noiseShapingAmount in 0.0..0.95)
    }

    fun configure(channelCount: Int) {
        require(channelCount > 0)
        errors = DoubleArray(channelCount)
        // Each channel gets a reproducible but independent dither sequence.
        // Independent TPDF noise avoids correlating quantization noise between
        // stereo channels; the source audio's channel balance remains untouched.
        randomStates = LongArray(channelCount) { initialRandomState(it) }
    }

    fun reset() {
        errors.fill(0.0)
        randomStates.indices.forEach { channel ->
            randomStates[channel] = initialRandomState(channel)
        }
    }

    fun quantize(sample: Double, channel: Int): Short {
        require(channel in errors.indices)
        if (!sample.isFinite()) {
            errors[channel] = 0.0
            return 0
        }

        val bounded = sample.coerceIn(-1.0, 1.0)
        if (sample <= -1.0 || sample >= 1.0) {
            errors[channel] = 0.0
            return if (sample < 0.0) Short.MIN_VALUE else Short.MAX_VALUE
        }

        val ditherLsb = nextUnit(channel) - nextUnit(channel)
        val shaped = bounded * 32768.0 +
            (if (noiseShapingEnabled) errors[channel] * noiseShapingAmount else 0.0) +
            ditherLsb
        val quantized = shaped.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        errors[channel] = if (quantized == Short.MIN_VALUE.toInt() ||
            quantized == Short.MAX_VALUE.toInt()
        ) 0.0 else (shaped - quantized).coerceIn(-2.0, 2.0)
        return quantized.toShort()
    }

    private fun initialRandomState(channel: Int): Long =
        INITIAL_RANDOM_STATE xor (channel.toLong() * CHANNEL_SEED_STEP)

    private fun nextUnit(channel: Int): Double {
        var state = randomStates[channel]
        state = state xor (state ushr 12)
        state = state xor (state shl 25)
        state = state xor (state ushr 27)
        randomStates[channel] = state
        val bits = (state * 0x2545F4914F6CDD1DL) ushr 11
        return bits.toDouble() * (1.0 / 9_007_199_254_740_992.0)
    }

    private companion object {
        const val INITIAL_RANDOM_STATE = 0x4D595DF4D0F33173L
        const val CHANNEL_SEED_STEP = 0x1F123BB5L
    }
}
