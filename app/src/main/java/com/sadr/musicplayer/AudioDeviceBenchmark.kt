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
    val evidenceNote: String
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
                val hasMetadata = rates.isNotEmpty() || channels.isNotEmpty() || encodings.isNotEmpty()
                AudioRouteReport(
                    name = device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Unnamed audio device",
                    type = type,
                    sampleRates = rates,
                    encodings = encodings,
                    channelCounts = channels,
                    evidenceNote = audioRouteEvidenceNote(hasMetadata)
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


internal fun audioRouteEvidenceNote(hasMetadata: Boolean): String =
    if (hasMetadata) {
        "Android-reported capabilities only. Active negotiated format and measured sound quality are unknown."
    } else {
        "Android did not expose format capabilities. Active negotiated format is unknown."
    }


internal fun localizedAudioRouteType(type: String, language: String): String {
    val labels = when (language) {
        "fa" -> mapOf("Bluetooth A2DP" to "بلوتوث A2DP", "Bluetooth LE headset" to "هدست بلوتوث کم‌مصرف", "Bluetooth LE speaker" to "بلندگوی بلوتوث کم‌مصرف", "Bluetooth SCO" to "بلوتوث SCO", "Wired headphones" to "هدفون سیمی", "Wired headset" to "هدست سیمی", "USB audio" to "صدای USB", "HDMI" to "HDMI", "Phone speaker" to "بلندگوی گوشی")
        "ru" -> mapOf("Bluetooth LE headset" to "Гарнитура Bluetooth LE", "Bluetooth LE speaker" to "Колонка Bluetooth LE", "Wired headphones" to "Проводные наушники", "Wired headset" to "Проводная гарнитура", "USB audio" to "USB-аудио", "Phone speaker" to "Динамик телефона")
        "ar" -> mapOf("Bluetooth LE headset" to "سماعة Bluetooth LE", "Bluetooth LE speaker" to "مكبر Bluetooth LE", "Wired headphones" to "سماعات سلكية", "Wired headset" to "سماعة رأس سلكية", "USB audio" to "صوت USB", "Phone speaker" to "مكبر الهاتف")
        else -> emptyMap()
    }
    return labels[type] ?: type
}


internal fun localizedDlnaSinkEvidenceNote(language: String): String = when (language) {
    "fa" -> "این‌ها فقط پروتکل‌های اعلام‌شده توسط گیرنده‌اند؛ مذاکره موفق و پخش واقعی هنوز تأیید نشده است."
    "ru" -> "Это только объявленные приёмником протоколы; успешное согласование и реальное воспроизведение ещё не проверены."
    "ar" -> "هذه البروتوكولات مُعلنة من جهاز الاستقبال فقط؛ لم يتم التحقق بعد من التفاوض الناجح أو التشغيل الفعلي."
    else -> "These are receiver-advertised protocols only; successful negotiation and actual playback are not yet verified."
}

internal fun localizedBenchmarkLimitNote(language: String): String = when (language) {
    "fa" -> "این گزارش امتیاز کیفیت صدا نمی‌دهد. مدل چیپ، توان آمپلی‌فایر، کیفیت درایورها و کیفیت واقعی صدا از اطلاعات اعلام‌شده قابل تعیین نیست."
    "ru" -> "Отчёт не оценивает качество звука. По заявленным данным нельзя определить чип, мощность усилителя, качество динамиков или реальное звучание."
    "ar" -> "لا يمنح هذا التقرير درجة لجودة الصوت. لا يمكن تحديد الشريحة أو قدرة المضخم أو جودة المشغلات أو الصوت الفعلي من البيانات المُعلنة."
    else -> "This report does not score sound quality. Chip model, amplifier power, driver quality and actual sound cannot be determined from advertised metadata."
}
