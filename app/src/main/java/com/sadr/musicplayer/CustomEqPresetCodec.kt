@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sadr.musicplayer

import java.nio.charset.StandardCharsets
import java.util.Base64

/** Portable, versioned storage format for user-created EQ curves and optional Graphic EQ state. */
internal data class CustomEqPreset(
    val name: String,
    val bands: List<EqBandSettings>,
    val graphicGainsDb: List<Float>? = null,
    val graphicEqEnabled: Boolean? = null
)

internal object CustomEqPresetCodec {
    private const val VERSION = "eqp2"
    private const val LEGACY_VERSION = "eqp1"
    private const val MAX_NAME_LENGTH = 40

    fun encode(preset: CustomEqPreset): String {
        require(isValidName(preset.name))
        require(preset.bands.isNotEmpty() && preset.bands.size <= 64)
        require(preset.bands.all(::isValidBand))
        require(preset.graphicGainsDb == null || (
            preset.graphicGainsDb.size == GraphicEqAudioProcessor.BAND_COUNT &&
                preset.graphicGainsDb.all { it.isFinite() && it in -12f..12f }
        ))
        val encodedName = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(preset.name.trim().toByteArray(StandardCharsets.UTF_8))
        val encodedBands = preset.bands.joinToString(";") {
            "${it.frequencyHz},${it.gainDb},${it.q},${it.filterType.name},${if (it.enabled) 1 else 0}"
        }
        val graphicGains = preset.graphicGainsDb?.joinToString(",") ?: "-"
        val graphicEnabled = preset.graphicEqEnabled?.let { if (it) "1" else "0" } ?: "-"
        return "$VERSION|$encodedName|$encodedBands|$graphicGains|$graphicEnabled"
    }

    fun decode(encoded: String?, expectedBandCount: Int): CustomEqPreset? {
        if (encoded.isNullOrBlank() || expectedBandCount !in 1..64) return null
        return runCatching {
            val parts = encoded.split('|')
            require(
                (parts.size == 3 && parts[0] == LEGACY_VERSION) ||
                    (parts.size == 5 && parts[0] == VERSION)
            )
            val name = String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
            require(isValidName(name))
            val entries = parts[2].split(';')
            require(entries.size == expectedBandCount)
            val bands = entries.map { entry ->
                val values = entry.split(',')
                require(values.size == if (parts[0] == LEGACY_VERSION) 3 else 5)
                val type = if (values.size == 5) EqFilterType.valueOf(values[3]) else EqFilterType.PEAKING
                val enabled = if (values.size == 5) when (values[4]) {
                    "0" -> false
                    "1" -> true
                    else -> error("Invalid filter switch")
                } else true
                EqBandSettings(
                    values[0].toFloat(),
                    values[1].toFloat(),
                    values[2].toFloat(),
                    type,
                    enabled
                ).also { require(isValidBand(it)) }
            }
            val graphicGains = if (parts[0] == VERSION && parts[3] != "-") {
                parts[3].split(',').map(String::toFloat).also { values ->
                    require(values.size == GraphicEqAudioProcessor.BAND_COUNT)
                    require(values.all { it.isFinite() && it in -12f..12f })
                }
            } else null
            val graphicEnabled = if (parts[0] == VERSION) when (parts[4]) {
                "-" -> null
                "0" -> false
                "1" -> true
                else -> error("Invalid Graphic EQ switch")
            } else null
            CustomEqPreset(name.trim(), bands, graphicGains, graphicEnabled)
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
