package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test

@OptIn(UnstableApi::class)
class ParametricEqAudioProcessorSafetyTest {
    @Test
    fun nonFiniteDynamicsSettingsFallBackToSafeDefaults() {
        val processor = ParametricEqAudioProcessor()

        processor.updatePreampDb(Float.NaN)
        processor.updateCompressor(Float.POSITIVE_INFINITY, Float.NaN, true)
        processor.updateLimiter(Float.NEGATIVE_INFINITY, true)

        assertEquals(0f, processor.preampDb, 0f)
        assertEquals(-18f, processor.compressorThresholdDb, 0f)
        assertEquals(2f, processor.compressorRatio, 0f)
        assertEquals(-1f, processor.limiterCeilingDb, 0f)
        assertTrue(processor.compressorEnabled)
        assertTrue(processor.limiterEnabled)
    }

    @Test
    fun directPublicDynamicsAssignmentsAreAlsoSanitized() {
        val processor = ParametricEqAudioProcessor()

        processor.preampDb = Float.POSITIVE_INFINITY
        processor.compressorThresholdDb = Float.NaN
        processor.compressorRatio = Float.NEGATIVE_INFINITY
        processor.limiterCeilingDb = Float.POSITIVE_INFINITY

        assertEquals(0f, processor.preampDb, 0f)
        assertEquals(-18f, processor.compressorThresholdDb, 0f)
        assertEquals(2f, processor.compressorRatio, 0f)
        assertEquals(-1f, processor.limiterCeilingDb, 0f)

        processor.preampDb = 99f
        processor.compressorThresholdDb = -99f
        processor.compressorRatio = 99f
        processor.limiterCeilingDb = 99f

        assertEquals(6f, processor.preampDb, 0f)
        assertEquals(-36f, processor.compressorThresholdDb, 0f)
        assertEquals(10f, processor.compressorRatio, 0f)
        assertEquals(0f, processor.limiterCeilingDb, 0f)
    }

    @Test
    fun nonFiniteEqBandValuesDoNotEnterTheCoefficientCurve() {
        val processor = ParametricEqAudioProcessor()
        val original = processor.bandSettings(0)

        processor.setBand(0, Float.NaN, Float.POSITIVE_INFINITY, Float.NaN)

        val updated = processor.bandSettings(0)
        assertEquals(original.frequencyHz, updated.frequencyHz, 0f)
        assertEquals(0f, updated.gainDb, 0f)
        assertEquals(original.q, updated.q, 0f)
        assertTrue(updated.frequencyHz.isFinite())
        assertTrue(updated.gainDb.isFinite())
        assertTrue(updated.q.isFinite())
    }

    @Test
    fun nonFiniteFloatSamplesAreSilencedWithoutPoisoningFollowingAudio() {
        val processor = ParametricEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))

        val invalid = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        invalid.putFloat(Float.NaN).putFloat(Float.POSITIVE_INFINITY).flip()
        processor.queueInput(invalid)
        val invalidOutput = processor.output
        assertEquals(0f, invalidOutput.float, 0f)
        assertEquals(0f, invalidOutput.float, 0f)

        val valid = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        valid.putFloat(0.25f).putFloat(-0.25f).flip()
        processor.queueInput(valid)
        val validOutput = processor.output
        assertTrue(validOutput.float.isFinite())
        assertTrue(validOutput.float.isFinite())
    }


    @Test
    fun disabledDspStillSilencesNonFiniteFloatSamplesAndPreservesFiniteSamples() {
        val processor = ParametricEqAudioProcessor()
        processor.enabled = false
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))

        val input = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder())
        input.putFloat(Float.NaN).putFloat(0.375f)
            .putFloat(Float.NEGATIVE_INFINITY).putFloat(-0.625f).flip()

        processor.queueInput(input)
        val output = processor.output
        assertEquals(0f, output.float, 0f)
        assertEquals(0.375f, output.float, 0f)
        assertEquals(0f, output.float, 0f)
        assertEquals(-0.625f, output.float, 0f)
    }

    @Test
    fun nonFiniteBulkGainValuesAreReplacedWithFlatGain() {
        val processor = ParametricEqAudioProcessor()

        processor.setBandGains(List(64) { if (it == 7) Float.NaN else 3f })

        assertEquals(0f, processor.bandSettings(7).gainDb, 0f)
        assertEquals(3f, processor.bandSettings(6).gainDb, 0f)
    }
    @Test
    fun rejectsNonPositivePcmFormatDimensions() {
        val invalidFormats = listOf(
            AudioProcessor.AudioFormat(0, 2, C.ENCODING_PCM_FLOAT),
            AudioProcessor.AudioFormat(48_000, 0, C.ENCODING_PCM_FLOAT)
        )
        invalidFormats.forEach { format ->
            val processor = ParametricEqAudioProcessor()
            var rejected = false
            try {
                processor.configure(format)
            } catch (_: AudioProcessor.UnhandledAudioFormatException) {
                rejected = true
            }
            assertTrue("Invalid PCM format must be rejected: $format", rejected)
        }
    }

}
