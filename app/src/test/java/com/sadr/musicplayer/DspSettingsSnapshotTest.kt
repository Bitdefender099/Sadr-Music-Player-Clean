package com.sadr.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DspSettingsSnapshotTest {
    private fun sample() = DspSettingsSnapshot(
        eqEnabled = true,
        preampDb = -3.5f,
        compressorEnabled = true,
        compressorThresholdDb = -21f,
        compressorRatio = 2.5f,
        limiterEnabled = true,
        limiterCeilingDb = -1.5f,
        selectedPreset = "artist_ebi",
        bands = List(64) { index ->
            EqBandSettings(
                frequencyHz = 20f * Math.pow(1000.0, index / 63.0).toFloat(),
                gainDb = (index % 7 - 3) * 0.5f,
                q = 1f + (index % 4) * 0.1f
            )
        }
    )

    @Test
    fun completeDspSnapshotRoundTripsAllSettingsAndBands() {
        val original = sample()
        assertEquals(original, DspSettingsSnapshot.decode(original.encode(), 64))
    }

    @Test
    fun roundTripsAllFilterTypesAndEnabledFlags() {
        val original = sample().copy(
            bands = sample().bands.mapIndexed { index, band ->
                band.copy(
                    filterType = EqFilterType.values()[index % EqFilterType.values().size],
                    enabled = index % 2 == 0
                )
            }
        )
        assertEquals(original, DspSettingsSnapshot.decode(original.encode(), 64))
    }

    @Test
    fun readsLegacyDsp2SnapshotAsEnabledPeakingFilters() {
        val original = sample()
        val legacyBands = original.bands.joinToString(";") { "${it.frequencyHz},${it.gainDb},${it.q}" }
        val legacy = listOf(
            "dsp2",
            if (original.eqEnabled) "1" else "0",
            original.preampDb.toString(),
            if (original.compressorEnabled) "1" else "0",
            original.compressorThresholdDb.toString(),
            original.compressorRatio.toString(),
            if (original.limiterEnabled) "1" else "0",
            original.limiterCeilingDb.toString(),
            original.selectedPreset,
            legacyBands
        ).joinToString("|")
        val decoded = DspSettingsSnapshot.decode(legacy, 64)!!
        assertEquals(
            original.bands.map { it.copy(filterType = EqFilterType.PEAKING, enabled = true) },
            decoded.bands
        )
    }

    @Test
    fun rejectsWrongVersionMissingBandsAndPartialOrCorruptData() {
        val encoded = sample().encode()
        assertNull(DspSettingsSnapshot.decode(null, 64))
        assertNull(DspSettingsSnapshot.decode("dsp1" + encoded.drop(4), 64))
        assertNull(DspSettingsSnapshot.decode(encoded.substringBeforeLast('|'), 64))
        assertNull(DspSettingsSnapshot.decode(encoded.replaceFirst("artist_ebi", "bad|preset"), 64))
        assertNull(DspSettingsSnapshot.decode(encoded, 63))
        val corruptLastBand = encoded.substringBeforeLast(';') + ";20000,NaN,1"
        assertNull(DspSettingsSnapshot.decode(corruptLastBand, 64))
    }

    @Test
    fun rejectsOutOfRangeAndNonFiniteDspValues() {
        val encoded = sample().encode()
        assertNull(DspSettingsSnapshot.decode(encoded.replace("-3.5", "NaN"), 64))
        assertNull(DspSettingsSnapshot.decode(encoded.replace("2.5", "99.0"), 64))
        assertNull(DspSettingsSnapshot.decode(encoded.replace("artist_ebi", "../preset"), 64))
    }

    @Test
    fun legacyBandMigrationIsAllOrNothing() {
        val valid = sample().bands.joinToString(";") { "${it.frequencyHz},${it.gainDb},${it.q}" }
        assertEquals(sample().bands, DspSettingsSnapshot.decodeLegacyBands(valid, 64))
        assertNull(DspSettingsSnapshot.decodeLegacyBands(valid.substringBeforeLast(';'), 64))
        assertNull(DspSettingsSnapshot.decodeLegacyBands(valid.replaceFirst("20.0,", "NaN,"), 64))
    }

    @Test
    fun acceptsValidBoundaryValues() {
        val value = sample().copy(
            preampDb = -18f,
            compressorThresholdDb = 0f,
            compressorRatio = 1f,
            limiterCeilingDb = -6f,
            bands = sample().bands.mapIndexed { index, band ->
                when (index) {
                    0 -> band.copy(frequencyHz = 20f, gainDb = -12f, q = 0.1f)
                    63 -> band.copy(frequencyHz = 20000f, gainDb = 12f, q = 10f)
                    else -> band
                }
            }
        )
        assertTrue(DspSettingsSnapshot.decode(value.encode(), 64) != null)
    }
}
