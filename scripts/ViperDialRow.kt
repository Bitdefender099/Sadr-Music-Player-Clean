/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package chromahub.rhythm.app.shared.presentation.components.viper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.shared.presentation.components.common.ArcProgressSlider
import java.util.Locale

/** Compact rotary control with direct numeric entry, backed by the same persisted DSP setting. */
@Composable
fun ViperDialRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueFormatted: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(formatDialValue(value)) }

    LaunchedEffect(value, editing) {
        if (!editing) text = formatDialValue(value)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                ArcProgressSlider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = { next ->
                        onValueChange(next.coerceIn(valueRange.start, valueRange.endInclusive))
                    },
                    enabled = enabled,
                    valueRange = valueRange,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { nextText ->
                        text = nextText
                        nextText.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                            onValueChange(it.coerceIn(valueRange.start, valueRange.endInclusive))
                        }
                    },
                    modifier = Modifier.width(112.dp).onFocusChanged { focus ->
                        editing = focus.isFocused
                        if (!focus.isFocused) text = formatDialValue(value)
                    },
                    enabled = enabled,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyMedium
                )
                Text(valueFormatted, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun formatDialValue(value: Float): String = String.format(Locale.US, "%.2f", value)
