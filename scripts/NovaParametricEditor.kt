package chromahub.rhythm.app.features.local.presentation.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings
import chromahub.rhythm.app.util.GsonUtils
import com.google.gson.reflect.TypeToken
import kotlin.math.pow

private data class NovaEqPreset(val name: String, val graphicJson: String, val parametricJson: String)

private fun parseNovaEqPresets(json: String): List<NovaEqPreset> = try {
    val type = object : TypeToken<List<NovaEqPreset>>() {}.type
    GsonUtils.gson.fromJson<List<NovaEqPreset>>(json, type) ?: emptyList()
} catch (_: Exception) {
    emptyList()
}

@Composable
internal fun NovaParametricEditor(viewModel: MusicViewModel) {
    val json by viewModel.appSettings.presetsPrefs.parametricEqJson.collectAsState()
    val peqEnabled by viewModel.appSettings.presetsPrefs.doublePrecisionPeqEnabled.collectAsState()
    val graphicJson by viewModel.appSettings.presetsPrefs.graphicEqJson.collectAsState()
    val presetsJson by viewModel.appSettings.presetsPrefs.novaEqPresetsJson.collectAsState()
    val presets = remember(presetsJson) { parseNovaEqPresets(presetsJson) }
    val saved = remember(json) { PeqSettings.fromJson(json) }
    val savedGraphic = remember(graphicJson) { PeqSettings.fromJson(graphicJson) }
    val filters = remember(saved) {
        List(64) { i ->
            saved?.filters?.getOrNull(i) ?: PeqFilter(
                frequencyHz = 20.0 * (20_000.0 / 20.0).pow(i / 63.0),
                gainDb = 0.0,
                q = 1.0
            )
        }
    }
    val graphicFilters = remember(savedGraphic) {
        List(64) { i ->
            savedGraphic?.filters?.getOrNull(i) ?: PeqFilter(
                frequencyHz = 20.0 * (20_000.0 / 20.0).pow(i / 63.0),
                gainDb = 0.0,
                q = 8.65
            )
        }
    }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var mode by rememberSaveable { mutableStateOf("Graphic") }
    var showSavePreset by rememberSaveable { mutableStateOf(false) }
    var showLoadPreset by rememberSaveable { mutableStateOf(false) }
    var presetName by rememberSaveable { mutableStateOf("") }
    var frequency by remember { mutableStateOf("") }
    var gain by remember { mutableStateOf("") }
    var qValue by remember { mutableStateOf("") }
    val filter = filters[selected]

    LaunchedEffect(selected) {
        frequency = filter.frequencyHz.toInt().toString()
        gain = String.format(java.util.Locale.ROOT, "%.1f", filter.gainDb)
        qValue = String.format(java.util.Locale.ROOT, "%.2f", filter.q)
    }

    fun persistAt(index: Int, updated: PeqFilter) {
        val next = filters.toMutableList().also { it[index] = updated }
        val settings = (saved ?: PeqSettings()).copy(preampDb = 0.0, filters = next, sourceName = "Nova Custom EQ").sanitized()
        viewModel.appSettings.presetsPrefs.setParametricEqJson(PeqSettings.toJson(settings))
        viewModel.appSettings.presetsPrefs.setDoublePrecisionPeqEnabled(true)
    }
    fun persist(updated: PeqFilter) = persistAt(selected, updated)
    fun persistGraphicAt(index: Int, updated: PeqFilter) {
        val next = graphicFilters.toMutableList().also { it[index] = updated }
        val settings = (savedGraphic ?: PeqSettings()).copy(
            preampDb = 0.0,
            filters = next,
            sourceName = "Nova 64-band Graphic EQ"
        ).sanitized()
        viewModel.appSettings.presetsPrefs.setGraphicEqJson(PeqSettings.toJson(settings))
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
                    Text("Frequency, gain and Q affect playback. Positive boosts may trigger automatic negative preamp (headroom) to prevent clipping.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (peqEnabled) "64-bit PEQ active" else "64-bit PEQ is off in Nova AI settings",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { presetName = ""; showSavePreset = true }) { Text("Save preset") }
                TextButton(onClick = { showLoadPreset = true }, enabled = presets.isNotEmpty()) { Text("Load saved (" + presets.size + ")") }
            }
            if (showSavePreset) {
                AlertDialog(
                    onDismissRequest = { showSavePreset = false },
                    title = { Text("Save EQ preset") },
                    text = {
                        OutlinedTextField(
                            value = presetName,
                            onValueChange = { presetName = it.take(48) },
                            label = { Text("Preset name") },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val name = presetName.trim()
                            if (name.isNotEmpty()) {
                                val item = NovaEqPreset(name, graphicJson, json)
                                val updated = presets.filterNot { it.name.equals(name, ignoreCase = true) } + item
                                viewModel.appSettings.presetsPrefs.setNovaEqPresetsJson(GsonUtils.gson.toJson(updated))
                                showSavePreset = false
                            }
                        }, enabled = presetName.isNotBlank()) { Text("Save") }
                    },
                    dismissButton = { TextButton(onClick = { showSavePreset = false }) { Text("Cancel") } }
                )
            }
            if (showLoadPreset) {
                AlertDialog(
                    onDismissRequest = { showLoadPreset = false },
                    title = { Text("Load EQ preset") },
                    text = {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            itemsIndexed(presets) { _, item ->
                                TextButton(
                                    onClick = {
                                        viewModel.appSettings.presetsPrefs.setGraphicEqJson(item.graphicJson)
                                        viewModel.appSettings.presetsPrefs.setParametricEqJson(item.parametricJson)
                                        viewModel.appSettings.presetsPrefs.setDoublePrecisionPeqEnabled(true)
                                        showLoadPreset = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(item.name) }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showLoadPreset = false }) { Text("Close") } }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == "Graphic", onClick = { mode = "Graphic" }, label = { Text("64-band Graphic") })
                FilterChip(selected = mode == "Parametric", onClick = { mode = "Parametric" }, label = { Text("64-filter Parametric") })
            }
            if (mode == "Graphic") {
                Text("Fixed-frequency graphic bands", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(graphicFilters) { index, band ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(String.format(java.util.Locale.ROOT, "%.0f Hz", band.frequencyHz), modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            Slider(
                                value = band.gainDb.toFloat(),
                                onValueChange = { persistGraphicAt(index, band.copy(gainDb = it.toDouble())) },
                                valueRange = -12f..12f,
                                modifier = Modifier.weight(1.5f)
                            )
                            Text(String.format(java.util.Locale.ROOT, "%+.1f dB", band.gainDb), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else {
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
            Text("64 independent filters. Changes are saved automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
