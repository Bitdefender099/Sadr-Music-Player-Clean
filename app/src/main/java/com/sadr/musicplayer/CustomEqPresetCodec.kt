package com.sadr.musicplayer

import java.nio.charset.StandardCharsets
import java.util.Base64

/** Portable, versioned storage format for user-created EQ curves. */
internal data class CustomEqPreset(
    val name: String,
    val bands: List<EqBandSettings>
)

internal object CustomEqPresetCodec {
    private const val VERSION = "eqp1"
    private const val MAX_NAME_LENGTH = 40

    fun encode(preset: CustomEqPreset): String {
        require(isValidName(preset.name))
        require(preset.bands.isNotEmpty() && preset.bands.size <= 64)
        require(preset.bands.all(::isValidBand))
        val encodedName = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(preset.name.trim().toByteArray(StandardCharsets.UTF_8))
        val encodedBands = preset.bands.joinToString(";") {
            "${it.frequencyHz},${it.gainDb},${it.q}"
        }
        return "$VERSION|$encodedName|$encodedBands"
    }

    fun decode(encoded: String?, expectedBandCount: Int): CustomEqPreset? {
        if (encoded.isNullOrBlank() || expectedBandCount !in 1..64) return null
        return runCatching {
            val parts = encoded.split('|')
            require(parts.size == 3 && parts[0] == VERSION)
            val name = String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
            require(isValidName(name))
            val entries = parts[2].split(';')
            require(entries.size == expectedBandCount)
            val bands = entries.map { entry ->
                val values = entry.split(',')
                require(values.size == 3)
                EqBandSettings(values[0].toFloat(), values[1].toFloat(), values[2].toFloat())
                    .also { require(isValidBand(it)) }
            }
            CustomEqPreset(name.trim(), bands)
        }.getOrNull()
    }

    fun isValidName(name: String): Boolean {
        val normalized = name.trim()
        return normalized.isNotEmpty() &&
            normalized.length <= MAX_NAME_LENGTH &&
            normalized.none { it.isISOControl() }
    }

    private fun isValidBand(band: EqBandSettings): Boolean =
        band.frequencyHz.isFinite() && band.frequencyHz in 20f..20000f &&
            band.gainDb.isFinite() && band.gainDb in -12f..12f &&
            band.q.isFinite() && band.q in 0.1f..10f
}
