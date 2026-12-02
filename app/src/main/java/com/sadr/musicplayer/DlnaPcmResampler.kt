package com.sadr.musicplayer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Stateful linear resampler for the network-only DLNA path.
 *
 * Input is interleaved, normalized stereo float PCM. Output is always
 * little-endian signed 16-bit stereo at [OUTPUT_SAMPLE_RATE]. The fractional
 * source position and previous frame survive buffer boundaries, preventing
 * each decoder buffer from restarting interpolation at an arbitrary phase.
 */
internal class DlnaPcmResampler {
    companion object {
        const val OUTPUT_SAMPLE_RATE = 48_000
        const val OUTPUT_CHANNELS = 2
    }

    private var previousLeft = 0f
    private var previousRight = 0f
    private var hasPreviousFrame = false
    private var fractionalPosition = 0.0
    private var previousInputRate = 0

    fun reset() {
        previousLeft = 0f
        previousRight = 0f
        hasPreviousFrame = false
        fractionalPosition = 0.0
        previousInputRate = 0
    }

    /**
     * @param stereoFrames interleaved L/R samples, one float per channel.
     * @param inputSampleRate source PCM sample rate.
     * @return zero or more output PCM16 frames, little-endian.
     */
    fun process(stereoFrames: FloatArray, inputSampleRate: Int): ByteArray {
        require(inputSampleRate > 0) { "Input sample rate must be positive" }
        require(stereoFrames.size % OUTPUT_CHANNELS == 0) {
            "Input must contain complete stereo frames"
        }
        val frameCount = stereoFrames.size / OUTPUT_CHANNELS
        if (frameCount == 0) return ByteArray(0)

        if (previousInputRate != 0 && previousInputRate != inputSampleRate) {
            // A source-rate transition starts a new interpolation segment.
            hasPreviousFrame = false
            fractionalPosition = 0.0
        }
        previousInputRate = inputSampleRate

        val firstChunk = !hasPreviousFrame
        if (firstChunk) {
            previousLeft = finiteSample(stereoFrames[0])
            previousRight = finiteSample(stereoFrames[1])
            hasPreviousFrame = true
            if (frameCount == 1) return ByteArray(0)
            fractionalPosition = 0.0
        }

        // The virtual input sequence is [previous frame] + all new frames.
        // On the first chunk, its first frame initializes the previous sample,
        // so only the remaining frames form new intervals.
        val inputFrameOffset = if (firstChunk) 1 else 0
        val intervalCount = frameCount - inputFrameOffset
        if (intervalCount <= 0) return ByteArray(0)

        val step = inputSampleRate.toDouble() / OUTPUT_SAMPLE_RATE.toDouble()
        val estimatedFrames = (intervalCount / step).toInt() + 2
        val output = ByteBuffer.allocate(estimatedFrames * 4).order(ByteOrder.LITTLE_ENDIAN)

        while (fractionalPosition < intervalCount.toDouble()) {
            val leftIndex = floor(fractionalPosition).toInt()
            val fraction = (fractionalPosition - leftIndex).toFloat()
            val leftA = frameLeft(leftIndex, stereoFrames, inputFrameOffset)
            val rightA = frameRight(leftIndex, stereoFrames, inputFrameOffset)
            val leftB = frameLeft(leftIndex + 1, stereoFrames, inputFrameOffset)
            val rightB = frameRight(leftIndex + 1, stereoFrames, inputFrameOffset)

            val left = leftA + (leftB - leftA) * fraction
            val right = rightA + (rightB - rightA) * fraction
            output.putShort(toPcm16(left))
            output.putShort(toPcm16(right))
            fractionalPosition += step
        }

        fractionalPosition -= intervalCount.toDouble()
        previousLeft = finiteSample(stereoFrames[stereoFrames.size - 2])
        previousRight = finiteSample(stereoFrames[stereoFrames.size - 1])

        return ByteArray(output.position()).also { bytes ->
            output.flip()
            output.get(bytes)
        }
    }

    private fun frameLeft(index: Int, input: FloatArray, offset: Int): Float =
        if (index == 0) previousLeft else finiteSample(input[(index - 1 + offset) * 2])

    private fun frameRight(index: Int, input: FloatArray, offset: Int): Float =
        if (index == 0) previousRight else finiteSample(input[(index - 1 + offset) * 2 + 1])

    private fun finiteSample(value: Float): Float =
        if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f

    private fun toPcm16(value: Float): Short {
        val safe = finiteSample(value).coerceIn(-1f, 0.9999695f)
        return (safe * 32768f).toInt().toShort()
    }
}
