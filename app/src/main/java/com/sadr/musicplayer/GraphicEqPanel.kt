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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
internal fun GraphicEqPanel(
    uiLanguage: String,
    enabled: Boolean,
    gainsDb: List<Float>,
    frequenciesHz: List<Float>,
    onEnabledChange: (Boolean) -> Unit,
    onGainChange: (Int, Float) -> Unit
) {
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
                Text(
                    if (uiLanguage == "fa") "اکولایزر گرافیکی ۶۴ بانده" else "64-band Graphic EQ",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    if (uiLanguage == "fa") "۶۴ کنترل مستقل با فرکانس‌های ثابت و توزیع لگاریتمی" else "64 independent sliders on a fixed logarithmic frequency grid",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        if (enabled) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(300.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(gainsDb) { index, gain ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatGraphicFrequency(frequenciesHz[index]),
                            modifier = Modifier.weight(0.23f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                        Slider(
                            value = gain,
                            onValueChange = { onGainChange(index, it) },
                            valueRange = -12f..12f,
                            steps = 47,
                            modifier = Modifier.weight(0.62f)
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
            Text(
                if (uiLanguage == "fa") "برای اعمال تنظیمات این اکولایزر را روشن کن." else "Enable this equalizer to apply its 64 independent bands.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.height(2.dp))
    }
}

private fun formatGraphicFrequency(value: Float): String =
    if (value >= 1_000f) String.format(Locale.ROOT, "%.2f kHz", value / 1_000f)
    else String.format(Locale.ROOT, "%.0f Hz", value)
