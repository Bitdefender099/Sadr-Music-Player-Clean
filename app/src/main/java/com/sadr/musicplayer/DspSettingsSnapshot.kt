package com.sadr.musicplayer

/**
 * Versioned, all-or-nothing snapshot of the active DSP configuration.
 * A corrupt or partially written snapshot is rejected instead of restoring
 * only some EQ bands and silently creating a hybrid curve.
 */
internal data class DspSettingsSnapshot(
    val eqEnabled: Boolean,
    val preampDb: Float,
    val compressorEnabled: Boolean,
    val compressorThresholdDb: Float,
    val compressorRatio: Float,
    val limiterEnabled: Boolean,
    val limiterCeilingDb: Float,
    val selectedPreset: String,
    val bands: List<EqBandSettings>
) {
    fun encode(): String {
        require(isValid())
        val encodedBands = bands.joinToString(";") { band ->
            "${band.frequencyHz},${band.gainDb},${band.q}"
        }
        return listOf(
            VERSION,
            flag(eqEnabled),
            preampDb.toString(),
            flag(compressorEnabled),
            compressorThresholdDb.toString(),
            compressorRatio.toString(),
            flag(limiterEnabled),
            limiterCeilingDb.toString(),
            selectedPreset,
            encodedBands
        ).joinToString("|")
    }

    private fun isValid(): Boolean =
        preampDb.isFinite() && preampDb in -18f..6f &&
            compressorThresholdDb.isFinite() && compressorThresholdDb in -36f..0f &&
            compressorRatio.isFinite() && compressorRatio in 1f..10f &&
            limiterCeilingDb.isFinite() && limiterCeilingDb in -6f..0f &&
            selectedPreset.matches(Regex("[A-Za-z0-9_.-]{1,128}")) &&
            bands.isNotEmpty() && bands.all(::isValidBand)

    companion object {
        private const val VERSION = "dsp2"

        private fun flag(value: Boolean) = if (value) "1" else "0"

        private fun parseFlag(value: String): Boolean? = when (value) {
            "0" -> false
            "1" -> true
            else -> null
        }

        private fun isValidBand(band: EqBandSettings): Boolean =
            band.frequencyHz.isFinite() && band.frequencyHz in 20f..20000f &&
                band.gainDb.isFinite() && band.gainDb in -12f..12f &&
                band.q.isFinite() && band.q in 0.1f..10f

        fun decode(encoded: String?, expectedBandCount: Int): DspSettingsSnapshot? {
            if (encoded.isNullOrBlank() || expectedBandCount <= 0) return null
            return runCatching {
                val parts = encoded.split('|')
                require(parts.size == 10 && parts[0] == VERSION)
                val bands = decodeBands(parts[9], expectedBandCount) ?: error("Invalid EQ bands")
                DspSettingsSnapshot(
                    eqEnabled = parseFlag(parts[1]) ?: error("Invalid EQ switch"),
                    preampDb = parts[2].toFloat(),
                    compressorEnabled = parseFlag(parts[3]) ?: error("Invalid compressor switch"),
                    compressorThresholdDb = parts[4].toFloat(),
                    compressorRatio = parts[5].toFloat(),
                    limiterEnabled = parseFlag(parts[6]) ?: error("Invalid limiter switch"),
                    limiterCeilingDb = parts[7].toFloat(),
                    selectedPreset = parts[8],
                    bands = bands
                ).also { require(it.isValid()) }
            }.getOrNull()
        }

        /** Reads the previous delimiter format only when every band is valid. */
        fun decodeLegacyBands(encoded: String?, expectedBandCount: Int): List<EqBandSettings>? {
            if (encoded.isNullOrBlank() || expectedBandCount <= 0) return null
            return decodeBands(encoded, expectedBandCount)
        }

        private fun decodeBands(encoded: String, expectedBandCount: Int): List<EqBandSettings>? =
            runCatching {
                val entries = encoded.split(';')
                require(entries.size == expectedBandCount)
                entries.map { entry ->
                    val values = entry.split(',')
                    require(values.size == 3)
                    EqBandSettings(
                        frequencyHz = values[0].toFloat(),
                        gainDb = values[1].toFloat(),
                        q = values[2].toFloat()
                    ).also { require(isValidBand(it)) }
                }
            }.getOrNull()
    }

    /**
     * Creates an independent audio-thread state machine for offline export.
     * Never share the live player's processor with Transformer.
     */
    @androidx.media3.common.util.UnstableApi
    fun createAudioProcessor(): ParametricEqAudioProcessor =
        ParametricEqAudioProcessor().apply {
            enabled = eqEnabled
            setBands(bands)
            preampDb = this@DspSettingsSnapshot.preampDb
            compressorEnabled = this@DspSettingsSnapshot.compressorEnabled
            compressorThresholdDb = this@DspSettingsSnapshot.compressorThresholdDb
            compressorRatio = this@DspSettingsSnapshot.compressorRatio
            limiterEnabled = this@DspSettingsSnapshot.limiterEnabled
            limiterCeilingDb = this@DspSettingsSnapshot.limiterCeilingDb
        }
}