package com.sadr.musicplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.exp
import kotlin.math.ln

@Composable
internal fun ParametricEqResponseGraph(
    uiLanguage: String,
    responseDbAt: (Float) -> Float
) {
    val title = when (uiLanguage) {
        "fa" -> "پاسخ فرکانسی ترکیبی"
        "ru" -> "Суммарная АЧХ"
        "ar" -> "منحنى الاستجابة الترددية الكلي"
        else -> "Combined frequency response"
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
        Canvas(modifier = Modifier.fillMaxWidth().height(112.dp)) {
            val centerY = size.height / 2f
            val zeroColor = Color(0xFF667085)
            drawLine(zeroColor, Offset(0f, centerY), Offset(size.width, centerY), 1.dp.toPx())
            drawLine(zeroColor.copy(alpha = 0.35f), Offset(0f, size.height * 0.17f), Offset(size.width, size.height * 0.17f), 0.7.dp.toPx())
            drawLine(zeroColor.copy(alpha = 0.35f), Offset(0f, size.height * 0.83f), Offset(size.width, size.height * 0.83f), 0.7.dp.toPx())

            val path = Path()
            val steps = 160
            for (step in 0..steps) {
                val fraction = step.toDouble() / steps
                val frequency = (20.0 * exp(ln(1_000.0) * fraction)).toFloat()
                val response = responseDbAt(frequency).takeIf { it.isFinite() }?.coerceIn(-18f, 18f) ?: 0f
                val x = size.width * step / steps
                val y = centerY - response / 36f * size.height
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, Color(0xFF55D8D0), style = Stroke(width = 2.dp.toPx()))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("20 Hz", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
            Text("1 kHz", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
            Text("20 kHz", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
        }
    }
}

internal fun eqFilterTypeLabel(type: EqFilterType, language: String): String = when (language) {
    "fa" -> when (type) {
        EqFilterType.PEAKING -> "قله‌ای"
        EqFilterType.LOW_SHELF -> "طبقه پایین"
        EqFilterType.HIGH_SHELF -> "طبقه بالا"
        EqFilterType.LOW_PASS -> "گذرپایین"
        EqFilterType.HIGH_PASS -> "گذر‌بالا"
        EqFilterType.NOTCH -> "حذف باند"
    }
    "ru" -> when (type) {
        EqFilterType.PEAKING -> "Пиковый"
        EqFilterType.LOW_SHELF -> "НЧ-полка"
        EqFilterType.HIGH_SHELF -> "ВЧ-полка"
        EqFilterType.LOW_PASS -> "ФНЧ"
        EqFilterType.HIGH_PASS -> "ФВЧ"
        EqFilterType.NOTCH -> "Режекторный"
    }
    "ar" -> when (type) {
        EqFilterType.PEAKING -> "ذروة"
        EqFilterType.LOW_SHELF -> "رف منخفض"
        EqFilterType.HIGH_SHELF -> "رف مرتفع"
        EqFilterType.LOW_PASS -> "تمرير منخفض"
        EqFilterType.HIGH_PASS -> "تمرير مرتفع"
        EqFilterType.NOTCH -> "رفض نطاق"
    }
    else -> when (type) {
        EqFilterType.PEAKING -> "Peaking"
        EqFilterType.LOW_SHELF -> "Low Shelf"
        EqFilterType.HIGH_SHELF -> "High Shelf"
        EqFilterType.LOW_PASS -> "Low Pass"
        EqFilterType.HIGH_PASS -> "High Pass"
        EqFilterType.NOTCH -> "Notch"
    }
}

internal fun eqFilterUsesGain(type: EqFilterType): Boolean =
    type == EqFilterType.PEAKING || type == EqFilterType.LOW_SHELF || type == EqFilterType.HIGH_SHELF
