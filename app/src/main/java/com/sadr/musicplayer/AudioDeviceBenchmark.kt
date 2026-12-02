package com.sadr.musicplayer

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager

/**
 * Reports capabilities exposed by Android for currently connected output routes.
 * This is not an acoustic quality test and does not identify hidden hardware chips.
 */
data class AudioRouteReport(
    val name: String,
    val type: String,
    val sampleRates: List<Int>,
    val encodings: List<String>,
    val channelCounts: List<Int>,
    val capabilityScore: Int?,
    val scoreNote: String
)

object AudioDeviceBenchmark {
    fun inspect(context: Context): List<AudioRouteReport> {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            .map { device ->
                val rates = device.sampleRates.filter { it > 0 }.distinct().sorted()
                val channels = device.channelCounts.filter { it > 0 }.distinct().sorted()
                val encodings = device.encodings.map { encodingName(it) }.filterNotNull().distinct()
                val type = when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                    AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE headset"
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE speaker"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
                    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
                    AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI"
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
                    else -> "Other output (type ${device.type})"
                }
                val maxRate = rates.maxOrNull()
                val maxBits = when {
                    "PCM 32-bit" in encodings || "PCM float" in encodings -> 32
                    "PCM 24-bit" in encodings -> 24
                    "PCM 16-bit" in encodings -> 16
                    else -> null
                }
                // A limited capability index based only on Android-reported metadata.
                // It must never be interpreted as sound quality or amplifier performance.
                val score = if (maxRate != null && maxBits != null && channels.isNotEmpty()) {
                    val ratePoints = when {
                        maxRate >= 96000 -> 40
                        maxRate >= 48000 -> 32
                        maxRate >= 44100 -> 25
                        else -> 12
                    }
                    val bitPoints = when {
                        maxBits >= 32 -> 30
                        maxBits >= 24 -> 25
                        else -> 18
                    }
                    val channelPoints = if (channels.maxOrNull()!! >= 2) 20 else 8
                    (ratePoints + bitPoints + channelPoints).coerceAtMost(90)
                } else null
                AudioRouteReport(
                    name = device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Unnamed audio device",
                    type = type,
                    sampleRates = rates,
                    encodings = encodings,
                    channelCounts = channels,
                    capabilityScore = score,
                    scoreNote = if (score == null) "Android did not expose enough format details for a score." else
                        "Metadata capability index only. Not a sound-quality score."
                )
            }
    }

    private fun encodingName(encoding: Int): String? = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
        AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
        else -> null
    }
}
