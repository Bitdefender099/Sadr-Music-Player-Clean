@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")
package com.sadr.musicplayer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.util.Locale

@Composable
fun DlnaRoomCalibrationPanel(
    renderer: DlnaRenderer,
    dsp: ParametricEqAudioProcessor,
    onApplied: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var positions by remember { mutableIntStateOf(3) }
    var running by remember { mutableStateOf(false) }
    var calibrationJob by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("برای شروع، گوشی را در محل گوش‌دادن قرار بده.") }
    var currentPosition by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<DlnaRoomCalibrationResult?>(null) }
    var previewReady by remember { mutableStateOf(false) }
    var profileName by remember { mutableStateOf("") }
    var profiles by remember { mutableStateOf(RoomCalibrationProfileStore.load(context)) }
    var profileMenuExpanded by remember { mutableStateOf(false) }
    var selectedProfileId by remember { mutableStateOf<String?>(null) }
    var pendingProfileEqGains by remember { mutableStateOf<List<Float>?>(null) }
    var baselineBands by remember {
        mutableStateOf((0 until dsp.bandCount).map(dsp::bandSettings))
    }
    val preview = remember(result, baselineBands) {
        result?.let {
            RoomCalibrationEqPreview(
                baselineBands,
                dsp::setBandGains
            ) { (0 until dsp.bandCount).map { index -> dsp.bandSettings(index).gainDb } }
        }
    }
    DisposableEffect(preview) {
        onDispose {
            if (preview?.state == RoomCalibrationEqPreview.State.PREVIEWING) {
                runCatching { preview.cancel() }
            }
        }
    }

    val runCalibration: suspend () -> Unit = {
        running = true
        if (preview?.state == RoomCalibrationEqPreview.State.PREVIEWING) runCatching { preview.cancel() }
        result = null
        pendingProfileEqGains = null
        previewReady = false
        baselineBands = (0 until dsp.bandCount).map(dsp::bandSettings)
        currentPosition = 0
        status = "در حال آماده‌سازی پخش آزمایشی روی گیرنده..."
        try {
            val session = DlnaRoomCalibrationSession(renderer)
            val measured = session.measure(
                context = context,
                positions = positions,
                onPositionStarted = { index, total ->
                    currentPosition = index
                    status = "موقعیت $index از $total: نویز پخش می‌شود؛ گوشی را ثابت نگه دار."
                }
            )
            result = measured
            status = "اندازه‌گیری کامل شد. منحنی پیشنهادی را بررسی کن."
        } catch (cancelled: CancellationException) {
            status = "کالیبراسیون لغو شد."
            throw cancelled
        } catch (failure: SecurityException) {
            status = "دسترسی میکروفون داده نشد."
        } catch (failure: Throwable) {
            status = "کالیبراسیون ناموفق بود: ${failure.message ?: "خطای نامشخص"}"
        } finally {
            running = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) calibrationJob = scope.launch { runCalibration() }
        else status = "برای اندازه‌گیری، مجوز میکروفون لازم است."
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF171B29))
    ) {
        Column(
            Modifier.padding(14.dp).fillMaxWidth().heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text("کالیبراسیون آکوستیک اتاق", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Text(
                "در هر موقعیت دو ضبط مستقل انجام می‌شود تا ناپایداری اندازه‌گیری شناسایی شود. نویز صورتی از گیرنده پخش و با میکروفون گوشی اندازه‌گیری می‌شود؛ نتیجه SPL آزمایشگاهی نیست.",
                color = Color(0xFF9BA4BA), fontSize = 11.sp
            )
            Text("تعداد موقعیت‌های اندازه‌گیری: $positions", color = Color.White, fontSize = 12.sp)
            Slider(
                value = positions.toFloat(),
                onValueChange = { positions = it.toInt().coerceIn(1, 5) },
                valueRange = 1f..5f,
                steps = 3,
                enabled = !running
            )
            Button(
                onClick = {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    ) calibrationJob = scope.launch { runCalibration() }
                    else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                enabled = !running,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (running) "در حال اندازه‌گیری..." else "شروع کالیبراسیون با ${renderer.friendlyName}")
            }
            if (running) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("موقعیت $currentPosition از $positions", color = Color(0xFF69D8D0), fontSize = 11.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { calibrationJob?.cancel() }) { Text("لغو اندازه‌گیری") }
                }
            }
            Text(status, color = if (status.contains("ناموفق") || status.contains("لازم")) Color(0xFFFFC078) else Color(0xFF9BE3CE), fontSize = 11.sp)
            result?.let { measured ->
                Divider(color = Color(0xFF343241))
                Text("مقایسه پاسخ اتاق قبل و بعد از اصلاح", color = Color.White)
                Text("نرخ نمونه‌برداری: ${measured.sampleRate} Hz • موقعیت‌ها: ${measured.positionsMeasured} • دو ضبط برای هر موقعیت", color = Color(0xFF9BA4BA), fontSize = 10.sp)
                measured.repeatabilityRmsDb.takeIf { it.isNotEmpty() }?.let { deviations ->
                    val worst = deviations.maxOrNull() ?: 0.0
                    Text(
                        "پایداری ضبط‌ها: بیشترین اختلاف RMS ${String.format(Locale.US, "%.1f", worst)} dB",
                        color = if (worst <= RoomCalibrationRepeatability.DEFAULT_MAX_RMS_DEVIATION_DB) Color(0xFF9BE3CE) else Color(0xFFFFC078),
                        fontSize = 10.sp
                    )
                }
                RoomCalibrationResponseGraph(
                    measuredDb = measured.averagedResponseDb,
                    correctionDb = measured.correctionDb,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "منحنی دوم برآورد ریاضی پاسخ پس از اعمال اصلاحات است، نه اندازه‌گیری مجدد اتاق. برای تأیید اثر واقعی، باید پس از اعمال EQ دوباره اندازه‌گیری شود.",
                    color = Color(0xFF9BA4BA),
                    fontSize = 10.sp
                )
                Text("میزان اصلاح پیشنهادی هر باند", color = Color(0xFFB8C0D4), fontSize = 11.sp)
                measured.correctionDb.forEachIndexed { index, correction ->
                    val center = RoomCalibrationAnalyzer.octaveBandCentersHz[index]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(String.format(Locale.US, "%.0f Hz", center), color = Color(0xFF9BA4BA), fontSize = 9.sp, modifier = Modifier.width(54.dp))
                        Box(Modifier.weight(1f).height(7.dp).background(Color(0xFF30364A), RoundedCornerShape(8.dp))) {
                            val fraction = ((correction + 6.0) / 9.0).toFloat().coerceIn(0f, 1f)
                            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color(0xFF69D8D0), RoundedCornerShape(8.dp)))
                        }
                        Text(String.format(Locale.US, "%+.1f", correction), color = Color.White, fontSize = 9.sp, modifier = Modifier.width(36.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            preview?.apply()
                            previewReady = false
                            onApplied()
                            status = "اصلاحات کالیبراسیون روی اکولایزر اعمال شد."
                        },
                        enabled = previewReady && preview?.state == RoomCalibrationEqPreview.State.PREVIEWING,
                        modifier = Modifier.weight(1f)
                    ) { Text("تأیید اصلاحات") }
                    OutlinedButton(
                        onClick = {
                            preview?.cancel()
                            previewReady = false
                            result = null
                            status = "منحنی قبلی اکولایزر بازگردانده شد."
                        },
                        enabled = previewReady && preview?.state == RoomCalibrationEqPreview.State.PREVIEWING,
                        modifier = Modifier.weight(1f)
                    ) { Text("بازگردانی") }
                }
                LaunchedEffect(measured) {
                    val savedCurve = pendingProfileEqGains
                    runCatching {
                        if (savedCurve != null) preview?.previewAbsolute(savedCurve, baselineBands)
                        else preview?.preview(measured.correctionDb, baselineBands)
                    }
                        .onSuccess {
                            pendingProfileEqGains = null
                            previewReady = preview?.state == RoomCalibrationEqPreview.State.PREVIEWING
                        }
                        .onFailure {
                            pendingProfileEqGains = null
                            status = "اکولایزر تغییر کرده یا ساختار باندهای پروفایل سازگار نیست؛ پیش‌نمایش اعمال نشد."
                        }
                }
                Text("اصلاحات ابتدا به‌صورت پیش‌نمایش اعمال شده‌اند؛ با تأیید، آن‌ها را نگه دار.", color = Color(0xFF9BA4BA), fontSize = 10.sp)
            }
            Divider(color = Color(0xFF343241))
            Text("پروفایل‌های کالیبراسیون", color = Color.White, style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = profileName,
                onValueChange = { profileName = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("نام پروفایل") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
            )
            Button(
                onClick = {
                    result?.let { measured ->
                        runCatching {
                            val profile = RoomCalibrationProfile(
                                name = profileName.trim(),
                                rendererName = renderer.friendlyName,
                                sampleRate = measured.sampleRate,
                                positionsMeasured = measured.positionsMeasured,
                                measuredByPositionDb = measured.measuredByPositionDb.map(DoubleArray::copyOf),
                                averagedResponseDb = measured.averagedResponseDb.copyOf(),
                                correctionDb = measured.correctionDb.copyOf(),
                                eqFrequenciesHz = (0 until dsp.bandCount).map { dsp.bandSettings(it).frequencyHz },
                                calibratedEqGainsDb = (0 until dsp.bandCount).map { dsp.bandSettings(it).gainDb }
                            )
                            profiles = RoomCalibrationProfileStore.save(context, profile)
                            selectedProfileId = profile.id
                            status = "پروفایل «${profile.name}» ذخیره شد."
                        }.onFailure { failure ->
                            status = "ذخیره پروفایل انجام نشد: ${failure.message ?: "خطای نامشخص"}"
                        }
                    }
                },
                enabled = result != null && (previewReady || preview?.state == RoomCalibrationEqPreview.State.APPLIED) && profileName.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("ذخیره این اندازه‌گیری") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { profileMenuExpanded = true },
                        enabled = profiles.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (profiles.isEmpty()) "پروفایلی ذخیره نشده" else "بارگذاری پروفایل (${profiles.size})") }
                    DropdownMenu(
                        expanded = profileMenuExpanded,
                        onDismissRequest = { profileMenuExpanded = false }
                    ) {
                        profiles.forEach { saved ->
                            DropdownMenuItem(
                                text = { Text("${saved.name} • ${saved.rendererName}") },
                                onClick = {
                                    val currentFrequencies = (0 until dsp.bandCount).map { dsp.bandSettings(it).frequencyHz }
                                    if (saved.eqFrequenciesHz != currentFrequencies) {
                                        status = "ساختار باندهای اکولایزر با این پروفایل سازگار نیست؛ پروفایل بدون تغییر اکولایزر بارگذاری نشد."
                                    } else {
                                        if (preview?.state == RoomCalibrationEqPreview.State.PREVIEWING) {
                                            runCatching { preview.cancel() }
                                        }
                                        baselineBands = (0 until dsp.bandCount).map(dsp::bandSettings)
                                        pendingProfileEqGains = saved.calibratedEqGainsDb
                                        profileName = saved.name
                                        selectedProfileId = saved.id
                                        result = saved.toResult()
                                        previewReady = false
                                        status = "پروفایل «${saved.name}» بارگذاری شد؛ منحنی ذخیره‌شده بدون انباشته‌شدن اصلاحات پیش‌نمایش می‌شود."
                                    }
                                    profileMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        selectedProfileId?.let { id ->
                            profiles = RoomCalibrationProfileStore.delete(context, id)
                            selectedProfileId = null
                            status = "پروفایل انتخاب‌شده حذف شد."
                        }
                    },
                    enabled = selectedProfileId != null
                ) { Text("حذف") }
            }
        }
    }
}
