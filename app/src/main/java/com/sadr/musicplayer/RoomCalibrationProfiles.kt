package com.sadr.musicplayer

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.ln

private const val PROFILE_SCHEMA_VERSION = 2
private const val PROFILE_PREFERENCES = "nova_ai_room_calibration_profiles"
private const val PROFILE_KEY = "profiles"
private const val MAX_SAVED_PROFILES = 20

data class RoomCalibrationProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val rendererName: String,
    val sampleRate: Int,
    val positionsMeasured: Int,
    val measuredByPositionDb: List<DoubleArray>,
    val averagedResponseDb: DoubleArray,
    val correctionDb: DoubleArray,
    val eqFrequenciesHz: List<Float>,
    val calibratedEqGainsDb: List<Float>,
    val repeatabilityRmsDb: List<Double> = emptyList()
) {
    fun validate(): Boolean {
        val bandCount = RoomCalibrationAnalyzer.octaveBandCentersHz.size
        return id.isNotBlank() && name.isNotBlank() && name.length <= 40 &&
            createdAtEpochMs > 0 && rendererName.isNotBlank() &&
            sampleRate in setOf(44_100, 48_000) &&
            positionsMeasured in 1..5 &&
            measuredByPositionDb.size == positionsMeasured &&
            measuredByPositionDb.all { it.size == bandCount && it.all(Double::isFinite) } &&
            averagedResponseDb.size == bandCount && averagedResponseDb.all(Double::isFinite) &&
            correctionDb.size == bandCount && correctionDb.all(Double::isFinite) &&
            eqFrequenciesHz.isNotEmpty() && eqFrequenciesHz.size == calibratedEqGainsDb.size &&
            eqFrequenciesHz.all { it.isFinite() && it > 0f } && calibratedEqGainsDb.all(Float::isFinite) &&
            (repeatabilityRmsDb.isEmpty() ||
                (repeatabilityRmsDb.size == positionsMeasured && repeatabilityRmsDb.all { it.isFinite() && it >= 0.0 }))
    }

    fun toResult() = DlnaRoomCalibrationResult(
        measuredByPositionDb = measuredByPositionDb.map(DoubleArray::copyOf),
        averagedResponseDb = averagedResponseDb.copyOf(),
        correctionDb = correctionDb.copyOf(),
        sampleRate = sampleRate,
        positionsMeasured = positionsMeasured,
        repeatabilityRmsDb = repeatabilityRmsDb.toList()
    )
}

object RoomCalibrationProfileStore {
    fun load(context: Context): List<RoomCalibrationProfile> {
        val raw = context.applicationContext
            .getSharedPreferences(PROFILE_PREFERENCES, Context.MODE_PRIVATE)
            .getString(PROFILE_KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    runCatching { decode(array.getJSONObject(index)) }
                        .getOrNull()
                        ?.takeIf(RoomCalibrationProfile::validate)
                        ?.let { add(it) }
                }
            }.sortedByDescending { it.createdAtEpochMs }.take(MAX_SAVED_PROFILES)
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, profile: RoomCalibrationProfile): List<RoomCalibrationProfile> {
        require(profile.validate()) { "Invalid room calibration profile" }
        val profiles = load(context).filterNot { it.id == profile.id }
            .plus(profile).sortedByDescending { it.createdAtEpochMs }
            .take(MAX_SAVED_PROFILES)
        persist(context, profiles)
        return profiles
    }

    fun delete(context: Context, profileId: String): List<RoomCalibrationProfile> {
        val profiles = load(context).filterNot { it.id == profileId }
        persist(context, profiles)
        return profiles
    }

    private fun persist(context: Context, profiles: List<RoomCalibrationProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(encode(it)) }
        check(context.applicationContext
            .getSharedPreferences(PROFILE_PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(PROFILE_KEY, array.toString()).commit()) {
            "Could not persist room calibration profiles"
        }
    }

    private fun encode(profile: RoomCalibrationProfile) = JSONObject().apply {
        put("schemaVersion", PROFILE_SCHEMA_VERSION)
        put("id", profile.id)
        put("name", profile.name)
        put("createdAtEpochMs", profile.createdAtEpochMs)
        put("rendererName", profile.rendererName)
        put("sampleRate", profile.sampleRate)
        put("positionsMeasured", profile.positionsMeasured)
        put("measuredByPositionDb", JSONArray().apply {
            profile.measuredByPositionDb.forEach { put(doubleArrayToJson(it)) }
        })
        put("averagedResponseDb", doubleArrayToJson(profile.averagedResponseDb))
        put("correctionDb", doubleArrayToJson(profile.correctionDb))
        put("eqFrequenciesHz", floatListToJson(profile.eqFrequenciesHz))
        put("calibratedEqGainsDb", floatListToJson(profile.calibratedEqGainsDb))
        put("repeatabilityRmsDb", doubleArrayToJson(profile.repeatabilityRmsDb.toDoubleArray()))
        put("bandCentersHz", doubleArrayToJson(RoomCalibrationAnalyzer.octaveBandCentersHz))
    }

    private fun decode(json: JSONObject): RoomCalibrationProfile {
        require(json.optInt("schemaVersion") == PROFILE_SCHEMA_VERSION) {
            "Unsupported calibration profile version"
        }
        val expectedCenters = RoomCalibrationAnalyzer.octaveBandCentersHz
        val storedCenters = json.getJSONArray("bandCentersHz").toDoubleArray()
        require(storedCenters.contentEquals(expectedCenters)) { "Calibration band layout changed" }
        val positions = json.getJSONArray("measuredByPositionDb")
        val measured = buildList {
            for (index in 0 until positions.length()) add(positions.getJSONArray(index).toDoubleArray())
        }
        return RoomCalibrationProfile(
            id = json.getString("id"),
            name = json.getString("name"),
            createdAtEpochMs = json.getLong("createdAtEpochMs"),
            rendererName = json.getString("rendererName"),
            sampleRate = json.getInt("sampleRate"),
            positionsMeasured = json.getInt("positionsMeasured"),
            measuredByPositionDb = measured,
            averagedResponseDb = json.getJSONArray("averagedResponseDb").toDoubleArray(),
            correctionDb = json.getJSONArray("correctionDb").toDoubleArray(),
            eqFrequenciesHz = json.getJSONArray("eqFrequenciesHz").toFloatList(),
            calibratedEqGainsDb = json.getJSONArray("calibratedEqGainsDb").toFloatList(),
            repeatabilityRmsDb = json.optJSONArray("repeatabilityRmsDb")?.toDoubleArray()?.toList() ?: emptyList()
        )
    }

    private fun doubleArrayToJson(values: DoubleArray) = JSONArray().apply {
        values.forEach { put(it) }
    }

    private fun JSONArray.toDoubleArray() = DoubleArray(length()) { getDouble(it) }
    private fun floatListToJson(values: List<Float>) = JSONArray().apply { values.forEach { put(it.toDouble()) } }
    private fun JSONArray.toFloatList() = List(length()) { getDouble(it).toFloat() }
}

@Composable
fun RoomCalibrationResponseGraph(
    measuredDb: DoubleArray,
    correctionDb: DoubleArray,
    modifier: Modifier = Modifier
) {
    val centers = RoomCalibrationAnalyzer.octaveBandCentersHz
    val reference = (9..15).map { measuredDb[it] }.average()
    val measured = DoubleArray(centers.size) { measuredDb[it] - reference }
    val corrected = DoubleArray(centers.size) { measuredDb[it] + correctionDb[it] - reference }
    val minDb = -12.0
    val maxDb = 12.0

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("●", color = Color(0xFFB69CFF), fontSize = 11.sp)
                Text("اندازه‌گیری‌شده", color = Color(0xFFB8C0D4), fontSize = 10.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("●", color = Color(0xFF69D8D0), fontSize = 11.sp)
                Text("برآورد پس از اصلاح", color = Color(0xFFB8C0D4), fontSize = 10.sp)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(190.dp)) {
            val left = 30.dp.toPx()
            val right = size.width - 8.dp.toPx()
            val top = 8.dp.toPx()
            val bottom = size.height - 20.dp.toPx()
            val width = right - left
            val height = bottom - top
            fun x(index: Int): Float {
                val fraction = (ln(centers[index]) - ln(centers.first())) /
                    (ln(centers.last()) - ln(centers.first()))
                return left + width * fraction.toFloat()
            }
            fun y(value: Double): Float =
                bottom - ((value.coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb)).toFloat() * height

            for (tick in -12..12 step 6) {
                val py = y(tick.toDouble())
                drawLine(
                    color = if (tick == 0) Color(0xFF68728A) else Color(0xFF30364A),
                    start = Offset(left, py),
                    end = Offset(right, py),
                    strokeWidth = if (tick == 0) 1.4.dp.toPx() else 0.7.dp.toPx()
                )
            }
            val measuredPath = Path()
            val correctedPath = Path()
            centers.indices.forEach { index ->
                val px = x(index)
                val my = y(measured[index])
                val cy = y(corrected[index])
                if (index == 0) {
                    measuredPath.moveTo(px, my)
                    correctedPath.moveTo(px, cy)
                } else {
                    measuredPath.lineTo(px, my)
                    correctedPath.lineTo(px, cy)
                }
            }
            drawPath(measuredPath, Color(0xFFB69CFF), style = Stroke(width = 2.2.dp.toPx()))
            drawPath(correctedPath, Color(0xFF69D8D0), style = Stroke(width = 2.2.dp.toPx()))
            centers.indices.forEach { index ->
                drawCircle(Color(0xFFB69CFF), radius = 2.2.dp.toPx(), center = Offset(x(index), y(measured[index])))
                drawCircle(Color(0xFF69D8D0), radius = 2.2.dp.toPx(), center = Offset(x(index), y(corrected[index])))
            }
        }
        Text("63 Hz                                      فرکانس                                      8 kHz", color = Color(0xFF8F9AB2), fontSize = 9.sp)
    }
}
