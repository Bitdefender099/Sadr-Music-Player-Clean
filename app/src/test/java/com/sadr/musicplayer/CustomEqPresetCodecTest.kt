package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class CustomEqPresetCodecTest {
    private fun sample(name: String = "ابی | تنظیم شب") = CustomEqPreset(
        name = name,
        bands = List(64) { index ->
            EqBandSettings(
                frequencyHz = 20f * Math.pow(1000.0, index / 63.0).toFloat(),
                gainDb = (index % 9 - 4) * 0.5f,
                q = 0.8f + (index % 5) * 0.2f,
                filterType = EqFilterType.values()[index % EqFilterType.values().size],
                enabled = index % 2 == 0
            )
        }
    )

    @Test
    fun roundTripsUnicodeNameAndAllParametricFilterSettings() {
        val original = sample()
        assertEquals(original, CustomEqPresetCodec.decode(CustomEqPresetCodec.encode(original), 64))
    }

    @Test
    fun roundTripsGraphicEqGainsAndEnableState() {
        val original = sample().copy(
            graphicGainsDb = List(64) { index -> (index % 13 - 6) * 0.5f },
            graphicEqEnabled = true
        )
        assertEquals(original, CustomEqPresetCodec.decode(CustomEqPresetCodec.encode(original), 64))
    }

    @Test
    fun readsLegacyEqp1PresetsWithoutLosingTheirParametricCurve() {
        val original = sample()
        val name = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(original.name.toByteArray(StandardCharsets.UTF_8))
        val legacyBands = original.bands.joinToString(";") {
            "\${it.frequencyHz},\${it.gainDb},\${it.q}"
        }
        val legacy = "eqp1|$name|$legacyBands"
        val decoded = CustomEqPresetCodec.decode(legacy, 64)!!
        assertEquals(original.bands.map { it.copy(filterType = EqFilterType.PEAKING, enabled = true) }, decoded.bands)
        assertNull(decoded.graphicGainsDb)
        assertNull(decoded.graphicEqEnabled)
    }

    @Test
    fun rejectsMalformedVersionPartialAndWrongBandCount() {
        val encoded = CustomEqPresetCodec.encode(sample())
        assertNull(CustomEqPresetCodec.decode(null, 64))
        assertNull(CustomEqPresetCodec.decode("eqp0" + encoded.drop(4), 64))
        assertNull(CustomEqPresetCodec.decode(encoded.substringBeforeLast('|'), 64))
        assertNull(CustomEqPresetCodec.decode(encoded, 63))
    }

    @Test
    fun rejectsInvalidNamesAndOutOfRangeOrNonFiniteBands() {
        val valid = sample()
        listOf("", "   ", "x".repeat(41), "bad\nname").forEach { name ->
            kotlin.runCatching { CustomEqPresetCodec.encode(valid.copy(name = name)) }
                .onSuccess { throw AssertionError("Invalid name was accepted") }
        }
        val invalidBands = valid.bands.toMutableList().also {
            it[0] = it[0].copy(gainDb = Float.NaN)
        }
        kotlin.runCatching { CustomEqPresetCodec.encode(valid.copy(bands = invalidBands)) }
            .onSuccess { throw AssertionError("Invalid band was accepted") }
        assertNull(CustomEqPresetCodec.decode(
            encodedWithBandReplacement(CustomEqPresetCodec.encode(valid), "20.0,NaN,1.0,PEAKING,1"), 64
        ))
        val invalidGraphic = valid.copy(graphicGainsDb = List(63) { 0f })
        kotlin.runCatching { CustomEqPresetCodec.encode(invalidGraphic) }
            .onSuccess { throw AssertionError("Invalid Graphic EQ curve was accepted") }
    }

    private fun encodedWithBandReplacement(encoded: String, replacement: String): String {
        val parts = encoded.split('|')
        val first = parts[2].substringBefore(';')
        return encoded.replaceFirst(first, replacement)
    }
}
