package com.sadr.musicplayer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
internal fun GraphicEqPanel(
    uiLanguage: String,
    masterEnabled: Boolean,
    enabled: Boolean,
    gainsDb: List<Float>,
    frequenciesHz: List<Float>,
    onEnabledChange: (Boolean) -> Unit,
    onGainChange: (Int, Float) -> Unit,
    onReset: () -> Unit
) {
    val title = when (uiLanguage) {
        "fa" -> "اکولایزر گرافیکی ۶۴ بانده"
        "ru" -> "64-полосный графический эквалайзер"
        "ar" -> "معادل رسومي من 64 نطاقًا"
        else -> "64-band Graphic EQ"
    }
    val subtitle = when (uiLanguage) {
        "fa" -> "۶۴ کنترل مستقل با فرکانس‌های ثابت و توزیع لگاریتمی"
        "ru" -> "64 независимых регулятора с логарифмической сеткой частот"
        "ar" -> "64 منزلقًا مستقلًا بترددات ثابتة موزعة لوغاريتميًا"
        else -> "64 independent sliders on a fixed logarithmic frequency grid"
    }
    val resetLabel = when (uiLanguage) {
        "fa" -> "تخت‌کردن همه باندها"
        "ru" -> "Сбросить все полосы"
        "ar" -> "تصفير جميع النطاقات"
        else -> "Reset all bands"
    }
    val masterOff = when (uiLanguage) {
        "fa" -> "پردازش DSP اصلی خاموش است؛ برای شنیدن اثر اکولایزر، ابتدا DSP را روشن کن."
        "ru" -> "Основной DSP выключен. Включите DSP, чтобы применить эквалайзер."
        "ar" -> "معالجة DSP الرئيسية متوقفة. فعّل DSP لتطبيق المعادل."
        else -> "The DSP master switch is off. Enable DSP to apply this equalizer."
    }
    val disabledHint = when (uiLanguage) {
        "fa" -> "برای اعمال تنظیمات این اکولایزر را روشن کن."
        "ru" -> "Включите эквалайзер, чтобы применить его настройки."
        "ar" -> "فعّل المعادل لتطبيق إعداداته."
        else -> "Enable this equalizer to apply its 64 independent bands."
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
            Switch(checked = enabled, enabled = masterEnabled, onCheckedChange = onEnabledChange)
        }
        if (!masterEnabled) {
            Text(masterOff, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        } else if (enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onReset) { Text(resetLabel) }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(300.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(gainsDb) { index, gain ->
                    val frequency = formatGraphicFrequency(frequenciesHz[index])
                    val bandDescription = when (uiLanguage) {
                        "fa" -> "باند \${index + 1}، $frequency، بهره \${String.format(Locale.ROOT, "%+.1f", gain)} دسی‌بل"
                        "ru" -> "Полоса \${index + 1}, $frequency, усиление \${String.format(Locale.ROOT, "%+.1f", gain)} дБ"
                        "ar" -> "النطاق \${index + 1}، $frequency، الكسب \${String.format(Locale.ROOT, "%+.1f", gain)} ديسيبل"
                        else -> "Band \${index + 1}, $frequency, gain \${String.format(Locale.ROOT, "%+.1f", gain)} dB"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = frequency,
                            modifier = Modifier.weight(0.23f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                        Slider(
                            value = gain,
                            onValueChange = { onGainChange(index, it) },
                            valueRange = -12f..12f,
                            steps = 47,
                            enabled = masterEnabled && enabled,
                            modifier = Modifier.weight(0.62f).semantics {
                                contentDescription = bandDescription
                            }
                        )
                        Text(
                            text = String.format(Locale.ROOT, "%+.1f", gain),
                            modifier = Modifier.weight(0.15f),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        } else {
            Text(disabledHint, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }
        Spacer(Modifier.height(2.dp))
    }
}

private fun formatGraphicFrequency(value: Float): String =
    if (value >= 1_000f) String.format(Locale.ROOT, "%.2f kHz", value / 1_000f)
    else String.format(Locale.ROOT, "%.0f Hz", value)
