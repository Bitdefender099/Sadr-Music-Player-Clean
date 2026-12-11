package chromahub.rhythm.app.features.local.presentation.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.features.local.presentation.viewmodel.MusicViewModel
import chromahub.rhythm.app.infrastructure.audio.peq.PeqFilter
import chromahub.rhythm.app.infrastructure.audio.peq.PeqFilterType
import chromahub.rhythm.app.infrastructure.audio.peq.PeqMath
import chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings
import chromahub.rhythm.app.util.GsonUtils
import com.google.gson.reflect.TypeToken
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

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
    val graphicEnabled by viewModel.appSettings.presetsPrefs.graphicEqEnabled.collectAsState()
    val parametricEnabled by viewModel.appSettings.presetsPrefs.parametricEqEnabled.collectAsState()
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
    var workingFilters by remember(saved) { mutableStateOf(filters) }
    var activeFilterCount by remember(saved) {
        mutableIntStateOf(
            (saved?.filters?.withIndex()?.lastOrNull { indexed ->
                val i = indexed.index
                val band = indexed.value
                val defaultFrequency = 20.0 * (20_000.0 / 20.0).pow(i / 63.0)
                abs(band.gainDb) > 0.001 ||
                    abs(band.q - 1.0) > 0.001 ||
                    abs(ln((band.frequencyHz / defaultFrequency).coerceAtLeast(0.000001))) > 0.002 ||
                    band.type.name !in setOf("PEAK", "PEAKING", "BELL")
            }?.index?.plus(1) ?: 1).coerceIn(1, 64)
        )
    }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var showSavePreset by rememberSaveable { mutableStateOf(false) }
    var showLoadPreset by rememberSaveable { mutableStateOf(false) }
    var presetName by rememberSaveable { mutableStateOf("") }
    var frequency by remember { mutableStateOf("") }
    var gain by remember { mutableStateOf("") }
    var qValue by remember { mutableStateOf("") }
    var graphicPreamp by remember(savedGraphic) {
        mutableStateOf(String.format(java.util.Locale.ROOT, "%.1f", savedGraphic?.preampDb ?: 0.0))
    }
    var parametricPreamp by remember(saved) {
        mutableStateOf(String.format(java.util.Locale.ROOT, "%.1f", saved?.preampDb ?: 0.0))
    }
    var filterTypeExpanded by rememberSaveable { mutableStateOf(false) }
    val filterTypes = PeqFilterType.values().toList()
    val filter = workingFilters[selected]

    LaunchedEffect(selected, filter) {
        frequency = String.format(java.util.Locale.ROOT, "%.1f", filter.frequencyHz)
        gain = String.format(java.util.Locale.ROOT, "%.1f", filter.gainDb)
        qValue = String.format(java.util.Locale.ROOT, "%.2f", filter.q)
    }

    fun persistAt(index: Int, updated: PeqFilter) {
        val next = workingFilters.toMutableList().also { it[index] = updated }
        workingFilters = next
        val settings = (saved ?: PeqSettings()).copy(
            preampDb = saved?.preampDb ?: 0.0,
            filters = next.take(activeFilterCount),
            sourceName = "Nova Custom EQ"
        ).sanitized()
        viewModel.appSettings.presetsPrefs.setParametricEqJson(PeqSettings.toJson(settings))
        viewModel.appSettings.presetsPrefs.setDoublePrecisionPeqEnabled(true)
    }
    fun persist(updated: PeqFilter) = persistAt(selected, updated)
    fun persistParametricPreamp(value: Double) {
        val settings = (saved ?: PeqSettings()).copy(
            preampDb = value,
            filters = workingFilters.take(activeFilterCount),
            sourceName = "Nova Custom EQ"
        ).sanitized()
        viewModel.appSettings.presetsPrefs.setParametricEqJson(PeqSettings.toJson(settings))
    }
    fun persistGraphicPreamp(value: Double) {
        val settings = (savedGraphic ?: PeqSettings()).copy(
            preampDb = value,
            filters = graphicFilters,
            sourceName = "Nova 64-band Graphic EQ"
        ).sanitized()
        viewModel.appSettings.presetsPrefs.setGraphicEqJson(PeqSettings.toJson(settings))
    }
    fun persistGraphicAt(index: Int, updated: PeqFilter) {
        val next = graphicFilters.toMutableList().also { it[index] = updated }
        val settings = (savedGraphic ?: PeqSettings()).copy(
            preampDb = savedGraphic?.preampDb ?: 0.0,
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
                    Text("Edit the selected filter and watch the live frequency-response curve.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (parametricEnabled) "64-bit PEQ active" else "64-bit PEQ bypassed",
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
                        OutlinedTextField(value = presetName, onValueChange = { presetName = it.take(48) }, label = { Text("Preset name") }, singleLine = true)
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
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Graphic Equalizer • 64 bands", style = MaterialTheme.typography.titleSmall)
                    Text("Fixed-frequency sliders. Enabling this bypasses Parametric EQ.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = graphicEnabled, onCheckedChange = { enabled ->
                    if (enabled) viewModel.appSettings.presetsPrefs.setParametricEqEnabled(false)
                    viewModel.appSettings.presetsPrefs.setGraphicEqEnabled(enabled)
                })
            }
            if (graphicEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    NovaNumericField("Preamp dB", graphicPreamp, Modifier.weight(1f)) { value ->
                        graphicPreamp = value
                        value.toDoubleOrNull()?.let { parsed ->
                            val safe = parsed.coerceIn(-24.0, 24.0)
                            persistGraphicPreamp(safe)
                        }
                    }
                    Text("Auto headroom prevents clipping", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.2f))
                }
                Text("64 fixed-frequency bands • swipe horizontally to reach every fader", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    graphicFilters.forEachIndexed { index, band ->
                        NovaVerticalGraphicBand(
                            index = index,
                            frequencyHz = band.frequencyHz,
                            gainDb = band.gainDb,
                            onGainChange = { gain -> persistGraphicAt(index, band.copy(gainDb = gain.toDouble())) }
                        )
                    }
                }
                Text("Band 1–64 • range −12 to +12 dB • all bands remain independently adjustable", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Parametric Equalizer • 64 filters", style = MaterialTheme.typography.titleSmall)
                    Text("Adjust frequency, gain, Q and filter shape. Enabling this bypasses Graphic EQ.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = parametricEnabled, onCheckedChange = { enabled ->
                    if (enabled) viewModel.appSettings.presetsPrefs.setGraphicEqEnabled(false)
                    viewModel.appSettings.presetsPrefs.setParametricEqEnabled(enabled)
                })
            }
            if (parametricEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    NovaNumericField("Preamp dB", parametricPreamp, Modifier.weight(1f)) { value ->
                        parametricPreamp = value
                        value.toDoubleOrNull()?.let { parsed ->
                            val safe = parsed.coerceIn(-24.0, 24.0)
                            persistParametricPreamp(safe)
                        }
                    }
                    Text("Auto headroom prevents clipping", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.2f))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { selected = (selected - 1).coerceAtLeast(0) }, enabled = selected > 0) { Text("‹") }
                    Text("Band ${selected + 1} / $activeFilterCount", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { selected = (selected + 1).coerceAtMost(activeFilterCount - 1) }, enabled = selected < activeFilterCount - 1) { Text("›") }
                    OutlinedButton(
                        onClick = {
                            if (activeFilterCount < 64) {
                                val newIndex = activeFilterCount
                                val previous = workingFilters[newIndex - 1]
                                val nextFrequency = (previous.frequencyHz * 2.0).let {
                                    if (it > 20_000.0) (previous.frequencyHz / 2.0).coerceAtLeast(20.0) else it
                                }.coerceIn(20.0, 20_000.0)
                                val newBand = workingFilters[newIndex].copy(
                                    frequencyHz = nextFrequency,
                                    gainDb = 0.0,
                                    q = 1.0,
                                    enabled = true
                                )
                                activeFilterCount = newIndex + 1
                                persistAt(newIndex, newBand)
                                selected = newIndex
                            }
                        },
                        enabled = activeFilterCount < 64
                    ) { Text("+") }
                }

                NovaResponseGraph(filters = workingFilters.take(activeFilterCount), selectedIndex = selected, modifier = Modifier.fillMaxWidth().height(210.dp))

                Text("SELECTED FILTER", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    NovaRotaryControl(
                        label = "Frequency",
                        valueText = String.format(java.util.Locale.ROOT, "%.0f Hz", filter.frequencyHz),
                        fraction = ((ln(filter.frequencyHz.coerceIn(20.0, 20_000.0) / 20.0) / ln(1000.0)).toFloat()).coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f),
                        onDelta = { delta ->
                            val f = (filter.frequencyHz * 2.0.pow(delta * 0.012)).coerceIn(20.0, 20_000.0)
                            frequency = String.format(java.util.Locale.ROOT, "%.1f", f)
                            persist(filter.copy(frequencyHz = f))
                        }
                    )
                    NovaRotaryControl(
                        label = "Gain",
                        valueText = if (filter.type.hasGain) String.format(java.util.Locale.ROOT, "%+.1f dB", filter.gainDb) else "N/A",
                        fraction = ((filter.gainDb + 24.0) / 48.0).toFloat(),
                        modifier = Modifier.weight(1f),
                        onDelta = { delta ->
                            if (filter.type.hasGain) {
                                val g = (filter.gainDb + delta * 0.18).coerceIn(-24.0, 24.0)
                                gain = String.format(java.util.Locale.ROOT, "%.1f", g)
                                persist(filter.copy(gainDb = g))
                            }
                        }
                    )
                    NovaRotaryControl(
                        label = "Q",
                        valueText = String.format(java.util.Locale.ROOT, "%.2f", filter.q),
                        fraction = ((ln(filter.q.coerceIn(0.05, 16.0) / 0.05) / ln(320.0))).toFloat().coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f),
                        onDelta = { delta ->
                            val q = (filter.q * 2.0.pow(delta * 0.012)).coerceIn(0.05, 16.0)
                            qValue = String.format(java.util.Locale.ROOT, "%.2f", q)
                            persist(filter.copy(q = q))
                        }
                    )
                    ExposedDropdownMenuBox(
                        expanded = filterTypeExpanded,
                        onExpandedChange = { filterTypeExpanded = it },
                        modifier = Modifier.weight(1f)
                    ) {
                        OutlinedTextField(
                            value = filter.type.name.replace("_", " "),
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            label = { Text("Filter type") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = filterTypeExpanded)
                            },
                            modifier = Modifier
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = filterTypeExpanded,
                            onDismissRequest = { filterTypeExpanded = false }
                        ) {
                            filterTypes.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(type.name.replace("_", " ")) },
                                    onClick = {
                                        persist(filter.copy(type = type))
                                        filterTypeExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NovaNumericField("Frequency Hz", frequency, Modifier.weight(1.2f)) { value ->
                        frequency = value
                        value.toDoubleOrNull()?.let { persist(filter.copy(frequencyHz = it.coerceIn(20.0, 20_000.0))) }
                    }
                    NovaNumericField("Gain dB", gain, Modifier.weight(1f), enabled = filter.type.hasGain) { value ->
                        gain = value
                        value.toDoubleOrNull()?.let { persist(filter.copy(gainDb = it.coerceIn(-24.0, 24.0))) }
                    }
                    NovaNumericField("Q", qValue, Modifier.weight(0.8f)) { value ->
                        qValue = value
                        value.toDoubleOrNull()?.let { persist(filter.copy(q = it.coerceIn(0.05, 16.0))) }
                    }
                }

                Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = filter.enabled, onCheckedChange = { persist(filter.copy(enabled = it)) })
                        Text("Filter enabled", style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = {
                        val reset = filter.copy(gainDb = 0.0, q = 1.0, enabled = true)
                        persist(reset)
                    }) { Text("Reset filter") }
                }
                Text("Add bands with +. Previous bands stay visible and combine in the response curve. Up to 64 bands. Changes are saved automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Parametric EQ is bypassed. Your saved filters remain unchanged.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NovaVerticalGraphicBand(
    index: Int,
    frequencyHz: Double,
    gainDb: Double,
    onGainChange: (Float) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val currentOnGainChange by rememberUpdatedState(onGainChange)
    Column(
        modifier = Modifier.width(38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(String.format(java.util.Locale.ROOT, "%+.0f", gainDb), style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 1)
        Canvas(
            modifier = Modifier.width(34.dp).height(148.dp).pointerInput(index) {
                fun updateFromY(y: Float) {
                    val top = 10.dp.toPx()
                    val bottom = size.height - top
                    val fraction = (1f - ((y - top) / (bottom - top))).coerceIn(0f, 1f)
                    currentOnGainChange(-12f + fraction * 24f)
                }
                detectDragGestures(
                    onDragStart = { updateFromY(it.y) },
                    onDrag = { change, _ -> updateFromY(change.position.y); change.consume() }
                )
            }
        ) {
            val centerX = size.width / 2f
            val top = 10.dp.toPx()
            val bottom = size.height - top
            val zeroY = bottom - 0.5f * (bottom - top)
            val thumbY = bottom - (((gainDb.toFloat() + 12f) / 24f).coerceIn(0f, 1f)) * (bottom - top)
            drawLine(colors.outline.copy(alpha = 0.7f), Offset(centerX, top), Offset(centerX, bottom), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(colors.primary.copy(alpha = 0.45f), Offset(centerX, zeroY), Offset(centerX, thumbY), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(colors.primary, radius = 7.dp.toPx(), center = Offset(centerX, thumbY))
        }
        Text(
            if (frequencyHz >= 1000.0) String.format(java.util.Locale.ROOT, "%.1fk", frequencyHz / 1000.0) else String.format(java.util.Locale.ROOT, "%.0f", frequencyHz),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1
        )
        Text("B${index + 1}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun NovaNumericField(label: String, value: String, modifier: Modifier, enabled: Boolean = true, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier,
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    )
}

@Composable
private fun NovaRotaryControl(
    label: String,
    valueText: String,
    fraction: Float,
    modifier: Modifier = Modifier,
    onDelta: (Float) -> Unit
) {
    var lastY by remember { mutableFloatStateOf(0f) }
    val dialColors = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier.size(76.dp).pointerInput(label) {
                detectDragGestures(
                    onDragStart = { lastY = it.y },
                    onDrag = { change, _ ->
                        val dy = lastY - change.position.y
                        lastY = change.position.y
                        onDelta(dy.coerceIn(-12f, 12f))
                        change.consume()
                    }
                )
            }
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension * 0.39f
            drawCircle(dialColors.surfaceVariant, radius = radius, center = center)
            drawCircle(dialColors.outline.copy(alpha = 0.65f), radius = radius, center = center, style = Stroke(width = 2.dp.toPx()))
            val start = 135f
            val sweep = 270f * fraction.coerceIn(0f, 1f)
            drawArc(
                color = dialColors.primary,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(center.x - radius - 5.dp.toPx(), center.y - radius - 5.dp.toPx()),
                size = androidx.compose.ui.geometry.Size((radius + 5.dp.toPx()) * 2, (radius + 5.dp.toPx()) * 2),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )
            val angle = (135.0 + 270.0 * fraction).toDouble() * PI / 180.0
            val needleEnd = Offset(center.x + cos(angle).toFloat() * radius * 0.68f, center.y + sin(angle).toFloat() * radius * 0.68f)
            drawLine(dialColors.primary, center, needleEnd, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(dialColors.primary, radius = 3.dp.toPx(), center = center)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Text(valueText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}

@Composable
private fun NovaResponseGraph(filters: List<PeqFilter>, selectedIndex: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val totalColor = colors.primary
    val bandColor = colors.secondary
    val selectedColor = colors.tertiary
    val graphFrequencies = remember {
        DoubleArray(241) { i -> 20.0 * (20_000.0 / 20.0).pow(i.toDouble() / 240.0) }
    }
    val bandResponses = remember(filters) {
        filters.map { band ->
            DoubleArray(graphFrequencies.size) { i -> PeqMath.filterDb(band, graphFrequencies[i]) }
        }
    }
    val combinedResponse = remember(filters) {
        DoubleArray(graphFrequencies.size) { i -> PeqMath.filtersDb(filters, graphFrequencies[i]) }
    }
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant.copy(alpha = 0.35f))) {
            val left = 38.dp.toPx()
            val right = size.width - 10.dp.toPx()
            val top = 10.dp.toPx()
            val bottom = size.height - 22.dp.toPx()
            val width = right - left
            val height = bottom - top
            fun xFor(frequency: Double): Float {
                val ratio = ln(frequency.coerceIn(20.0, 20_000.0) / 20.0) / ln(1000.0)
                return left + width * ratio.toFloat()
            }
            fun yFor(db: Double): Float =
                bottom - (((db.coerceIn(-24.0, 24.0) + 24.0) / 48.0).toFloat() * height)

            for (db in listOf(-24, -12, 0, 12, 24)) {
                val y = yFor(db.toDouble())
                drawLine(
                    colors.outline.copy(alpha = if (db == 0) 0.8f else 0.28f),
                    Offset(left, y), Offset(right, y),
                    strokeWidth = if (db == 0) 1.5.dp.toPx() else 1.dp.toPx()
                )
            }
            for (hz in listOf(20.0, 100.0, 1_000.0, 10_000.0, 20_000.0)) {
                val x = xFor(hz)
                drawLine(colors.outline.copy(alpha = 0.25f), Offset(x, top), Offset(x, bottom), strokeWidth = 1.dp.toPx())
            }

            // Keep every configured band's individual curve on screen when another band is added.
            bandResponses.forEachIndexed { index, response ->
                if (index != selectedIndex && filters[index].enabled) {
                    val path = Path()
                    response.forEachIndexed { point, db ->
                        val x = xFor(graphFrequencies[point])
                        val y = yFor(db)
                        if (point == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, bandColor.copy(alpha = 0.58f), style = Stroke(width = 1.35.dp.toPx()))
                }
            }

            val selectedResponse = bandResponses.getOrNull(selectedIndex)
            if (selectedResponse != null && filters[selectedIndex].enabled) {
                val selectedPath = Path()
                selectedResponse.forEachIndexed { point, db ->
                    val x = xFor(graphFrequencies[point])
                    val y = yFor(db)
                    if (point == 0) selectedPath.moveTo(x, y) else selectedPath.lineTo(x, y)
                }
                drawPath(selectedPath, selectedColor, style = Stroke(width = 2.dp.toPx()))
            }

            val totalPath = Path()
            combinedResponse.forEachIndexed { point, db ->
                val x = xFor(graphFrequencies[point])
                val y = yFor(db)
                if (point == 0) totalPath.moveTo(x, y) else totalPath.lineTo(x, y)
            }
            drawPath(totalPath, totalColor, style = Stroke(width = 2.8.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("20 Hz", style = MaterialTheme.typography.labelSmall)
            Text("100 Hz", style = MaterialTheme.typography.labelSmall)
            Text("1 kHz", style = MaterialTheme.typography.labelSmall)
            Text("10 kHz", style = MaterialTheme.typography.labelSmall)
            Text("20 kHz", style = MaterialTheme.typography.labelSmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(bandColor))
                Text("Other bands", style = MaterialTheme.typography.labelSmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(selectedColor))
                Text("Selected band", style = MaterialTheme.typography.labelSmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(totalColor))
                Text("Combined", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
