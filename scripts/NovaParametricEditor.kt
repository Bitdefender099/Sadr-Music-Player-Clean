package chromahub.rhythm.app.features.local.presentation.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.features.local.presentation.viewmodel.MusicViewModel
import chromahub.rhythm.app.infrastructure.audio.peq.PeqFilter
import chromahub.rhythm.app.infrastructure.audio.peq.PeqFilterType
import chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings
import kotlin.math.pow

@Composable
internal fun NovaParametricEditor(viewModel: MusicViewModel) {
    val json by viewModel.appSettings.presetsPrefs.parametricEqJson.collectAsState()
    val peqEnabled by viewModel.appSettings.presetsPrefs.doublePrecisionPeqEnabled.collectAsState()
    val saved = remember(json) { PeqSettings.fromJson(json) }
    val filters = remember(saved) {
        List(PeqSettings.MAX_FILTERS) { i ->
            saved?.filters?.getOrNull(i) ?: PeqFilter(
                frequencyHz = 20.0 * (20_000.0 / 20.0).pow(i / 63.0),
                gainDb = 0.0,
                q = 1.0
            )
        }
    }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var frequency by remember { mutableStateOf("") }
    var gain by remember { mutableStateOf("") }
    var qValue by remember { mutableStateOf("") }
    val filter = filters[selected]

    LaunchedEffect(selected, filter) {
        frequency = filter.frequencyHz.toInt().toString()
        gain = String.format(java.util.Locale.ROOT, "%.1f", filter.gainDb)
        qValue = String.format(java.util.Locale.ROOT, "%.2f", filter.q)
    }

    fun persist(updated: PeqFilter) {
        val next = filters.toMutableList().also { it[selected] = updated }
        val settings = (saved ?: PeqSettings()).copy(filters = next, sourceName = "Nova Custom PEQ").sanitized()
        viewModel.appSettings.presetsPrefs.setParametricEqJson(PeqSettings.toJson(settings))
        viewModel.appSettings.presetsPrefs.setDoublePrecisionPeqEnabled(true)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Parametric EQ • 64 filters", style = MaterialTheme.typography.titleMedium)
                    Text("Frequency, gain and Q are applied to playback audio.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = peqEnabled, onCheckedChange = { viewModel.appSettings.presetsPrefs.setDoublePrecisionPeqEnabled(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { selected = (selected - 1).coerceAtLeast(0) }, enabled = selected > 0) { Text("‹") }
                Text("Filter ${selected + 1} / 64", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { selected = (selected + 1).coerceAtMost(63) }, enabled = selected < 63) { Text("›") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = frequency, onValueChange = { value ->
                        frequency = value
                        value.toDoubleOrNull()?.let { persist(filter.copy(frequencyHz = it.coerceIn(10.0, 24_000.0))) }
                    }, label = { Text("Frequency Hz") }, modifier = Modifier.weight(1.2f),
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = gain, onValueChange = { value ->
                        gain = value
                        value.toDoubleOrNull()?.let { persist(filter.copy(gainDb = it.coerceIn(-24.0, 24.0))) }
                    }, label = { Text("Gain dB") }, modifier = Modifier.weight(1f),
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = qValue, onValueChange = { value ->
                        qValue = value
                        value.toDoubleOrNull()?.let { persist(filter.copy(q = it.coerceIn(0.05, 16.0))) }
                    }, label = { Text("Q") }, modifier = Modifier.weight(0.8f),
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }
            Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = filter.enabled, onCheckedChange = { persist(filter.copy(enabled = it)) })
                    Text("Filter enabled", style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = { persist(filter.copy(gainDb = 0.0, enabled = true)) }) { Text("Reset filter") }
            }
            Text("۶۴ فیلتر مستقل، با ذخیرهٔ خودکار تنظیمات", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
