#!/usr/bin/env python3
"""Apply the minimal Nova AI identity/language patch to the pinned Rhythm checkout."""
from pathlib import Path
import re
import shutil

root = Path(".")
gradle = root / "app/build.gradle.kts"
text = gradle.read_text()
package_ids = re.findall(r'applicationId\s*=\s*"([^"]+)"', text)
if not package_ids or any(value != "chromahub.rhythm.app" for value in package_ids):
    raise SystemExit(f"Unexpected upstream package ID: {package_ids}")
text, package_count = re.subn(
    r'(applicationId\s*=\s*")[^"]+(")',
    r'\1com.novaai.musicplayer\2',
    text
)
if package_count != len(package_ids):
    raise SystemExit("Nova application ID replacement count mismatch.")
gradle.write_text(text)


# Keep the original Rhythm UI and resources. Change only the visible app name.
for path in (root / "app/src/main/res").glob("values*/strings.xml"):
    data = path.read_text()
    data, count = re.subn(r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
                          r'\1Nova AI\2', data, count=1)
    if count:
        path.write_text(data)

# Expand the shared processor to 128 filters: 64 graphic + 64 parametric.
peq_model = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/audio/peq/PeqModel.kt"
peq_data = peq_model.read_text()
old_limit = "const val MAX_FILTERS = 20"
new_limits = "const val MAX_FILTERS = 160\n        const val MAX_PARAMETRIC_FILTERS = 64"
if old_limit in peq_data:
    peq_data = peq_data.replace(old_limit, new_limits, 1)
elif "const val MAX_FILTERS = 128" not in peq_data or "const val MAX_PARAMETRIC_FILTERS = 64" not in peq_data:
    raise SystemExit("Expected PEQ filter limit not found; refusing an unsafe patch.")
# Use a dense log-frequency grid for AutoPreamp so narrow, high-Q boosts
# between the display grid points cannot escape the headroom calculation.
coarse_grid_anchor = '    val LOG_GRID: DoubleArray = DoubleArray(121) { 20.0 * 2.0.pow(it / 12.0) }'
if "val AUTO_PREAMP_GRID" not in peq_data:
    if coarse_grid_anchor not in peq_data:
        raise SystemExit("PEQ response grid anchor missing; refusing an unsafe AutoPreamp change.")
    peq_data = peq_data.replace(
        coarse_grid_anchor,
        coarse_grid_anchor + '\n\n    /** 1/192-octave grid for reliable headroom detection with narrow high-Q filters. */\n    val AUTO_PREAMP_GRID: DoubleArray = DoubleArray(1921) { 20.0 * 2.0.pow(it / 192.0) }',
        1
    )
peq_data = peq_data.replace(
    'fun autoPreampDb(filters: List<PeqFilter>, grid: DoubleArray = LOG_GRID)',
    'fun autoPreampDb(filters: List<PeqFilter>, grid: DoubleArray = AUTO_PREAMP_GRID)',
    1
)
if 'fun autoPreampDb(filters: List<PeqFilter>, grid: DoubleArray = AUTO_PREAMP_GRID)' not in peq_data:
    raise SystemExit("Dense AutoPreamp grid was not applied.")

# Add band-pass and notch (band-stop) filter types using RBJ biquad coefficients.
enum_anchor = '    HIGH_PASS("HPQ", false);'
enum_replacement = '    HIGH_PASS("HPQ", false),\n    BAND_PASS("BPQ", false),\n    NOTCH("NO", false);'
if enum_anchor in peq_data:
    peq_data = peq_data.replace(enum_anchor, enum_replacement, 1)
elif "BAND_PASS(" not in peq_data or "NOTCH(" not in peq_data:
    raise SystemExit("PEQ filter enum anchor missing.")
parse_anchor = '            "HP", "HPQ", "HIGHPASS" -> HIGH_PASS'
if parse_anchor in peq_data:
    peq_data = peq_data.replace(parse_anchor, parse_anchor + '\n            "BP", "BPQ", "BANDPASS" -> BAND_PASS\n            "NO", "BN", "NOTCH", "BS", "BANDSTOP" -> NOTCH', 1)
coeff_anchor = """            PeqFilterType.HIGH_PASS -> {
                b0 = (1.0 + cs) / 2.0
                b1 = -(1.0 + cs)
                b2 = (1.0 + cs) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cs
                a2 = 1.0 - alpha
            }
            PeqFilterType.PEAKING -> {"""
coeff_replacement = """            PeqFilterType.HIGH_PASS -> {
                b0 = (1.0 + cs) / 2.0
                b1 = -(1.0 + cs)
                b2 = (1.0 + cs) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cs
                a2 = 1.0 - alpha
            }
            PeqFilterType.BAND_PASS -> {
                b0 = alpha
                b1 = 0.0
                b2 = -alpha
                a0 = 1.0 + alpha
                a1 = -2.0 * cs
                a2 = 1.0 - alpha
            }
            PeqFilterType.NOTCH -> {
                b0 = 1.0
                b1 = -2.0 * cs
                b2 = 1.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cs
                a2 = 1.0 - alpha
            }
            PeqFilterType.PEAKING -> {"""
if coeff_anchor in peq_data:
    peq_data = peq_data.replace(coeff_anchor, coeff_replacement, 1)
elif "PeqFilterType.BAND_PASS ->" not in peq_data or "PeqFilterType.NOTCH ->" not in peq_data:
    raise SystemExit("PEQ coefficient switch anchor missing.")
policy_marker = '/** RBJ biquad coefficient and frequency-response math in 64-bit IEEE double precision. */'
policy_code = """/**
 * Builds the one active processor curve from the separately persisted EQ banks.
 * A bypassed bank contributes no filters and no headroom.
 */
object NovaEqBankPolicy {
    fun resolve(graphic: PeqSettings?, parametric: PeqSettings?, graphicEnabled: Boolean, parametricEnabled: Boolean): PeqSettings {
        val active = buildList {
            if (graphicEnabled) graphic?.let(::add)
            if (parametricEnabled) parametric?.let(::add)
        }
        val filters = active.flatMap { it.filters }.take(PeqSettings.MAX_FILTERS)
        val manualPreamp = active.minOfOrNull { it.preampDb } ?: 0.0
        return PeqSettings(minOf(manualPreamp, PeqMath.autoPreampDb(filters)), filters, "Nova active EQ bank").sanitized()
    }
}
"""
if "object NovaEqBankPolicy" not in peq_data:
    if policy_marker not in peq_data: raise SystemExit("EQ bank policy marker missing.")
    peq_data = peq_data.replace(policy_marker, policy_code + "\n" + policy_marker, 1)
# Imported native AutoEQ ParametricEQ files must retain their original filters.
# The processor has 64 parametric slots; do not collapse imported filters into the
# legacy 10-point profile summary used by older built-in presets.
peq_data = peq_data.replace(
    'if (filters.size >= PeqSettings.MAX_FILTERS) break',
    'if (filters.size >= PeqSettings.MAX_PARAMETRIC_FILTERS) break',
    1
)
if 'PeqSettings.MAX_PARAMETRIC_FILTERS) break' not in peq_data:
    raise SystemExit("Native AutoEQ parser is not capped at the 64-filter PEQ limit.")
peq_model.write_text(peq_data)

# Add a non-fatal diagnostic entry point for DLNA transport and stream failures.
crash_reporter = root / "app/src/main/java/chromahub/rhythm/app/util/CrashReporter.kt"
crash_reporter_data = crash_reporter.read_text()
crash_reporter_data = crash_reporter_data.replace("=== Rhythm App Crash Report ===", "=== Nova AI Crash Report ===")
diagnostic_anchor = "    fun testCrash() {"
diagnostic_method = """    /** Records recoverable subsystem failures without terminating playback or the app. */
    fun recordDiagnosticError(context: Context, source: String, throwable: Throwable) {
        val report = buildString {
            appendLine("=== Nova AI Diagnostic Error ===")
            appendLine("Time: ${java.text.SimpleDateFormat(\"yyyy-MM-dd HH:mm:ss.SSS\", java.util.Locale.US).format(java.util.Date())}")
            appendLine("Source: $source")
            appendLine("App: ${context.packageName}")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine()
            append(Log.getStackTraceString(throwable))
        }
        Log.e(TAG, report, throwable)
        if (::appSettings.isInitialized) {
            runCatching { appSettings.addCrashLogEntry(report) }
                .onFailure { Log.w(TAG, "Unable to save diagnostic history entry", it) }
        }
    }

"""
if "fun recordDiagnosticError(" not in crash_reporter_data:
    if diagnostic_anchor not in crash_reporter_data:
        raise SystemExit("CrashReporter diagnostic insertion anchor missing.")
    crash_reporter_data = crash_reporter_data.replace(diagnostic_anchor, diagnostic_method + diagnostic_anchor, 1)
crash_reporter.write_text(crash_reporter_data)

# Keep native ParametricEQ text in imported profiles. Older JSON remains compatible.
auto_profile = root / "app/src/main/java/chromahub/rhythm/app/shared/data/model/AutoEQProfile.kt"
auto_profile_data = auto_profile.read_text()
profile_anchor = '    val bands: List<Float> // 10 bands for full control\n)'
profile_replacement = '    val bands: List<Float>, // Legacy 10-point summary, separate from Nova Graphic EQ\n    val parametricEqText: String? = null\n)'
if profile_anchor in auto_profile_data:
    auto_profile_data = auto_profile_data.replace(profile_anchor, profile_replacement, 1)
elif 'val parametricEqText: String? = null' not in auto_profile_data:
    raise SystemExit("AutoEQProfile compatibility anchor missing.")
auto_profile.write_text(auto_profile_data)

# Native parametric imports keep every filter, its Q, frequency, gain and preamp.
auto_import = root / "app/src/main/java/chromahub/rhythm/app/util/AutoEQImportExport.kt"
auto_import_data = auto_import.read_text()
old_profile_return = """                AutoEQProfile(
                    name = name,
                    brand = extractBrandFromName(name),
                    type = "Unknown",
                    bands = bandSums.map { it.coerceIn(-15f, 15f).round(1) }
                )"""
new_profile_return = """                AutoEQProfile(
                    name = name,
                    brand = extractBrandFromName(name),
                    type = "Unknown",
                    bands = bandSums.map { it.coerceIn(-15f, 15f).round(1) },
                    parametricEqText = text
                )"""
if old_profile_return in auto_import_data:
    auto_import_data = auto_import_data.replace(old_profile_return, new_profile_return, 1)
elif 'parametricEqText = text' not in auto_import_data:
    raise SystemExit("Native AutoEQ import preservation anchor missing.")
old_detect = 'listOfNotNull(parseFixedBandEQ(trimmedText, name) ?: parseParametricEQ(trimmedText, name))'
new_detect = 'listOfNotNull(parseParametricEQ(trimmedText, name) ?: parseFixedBandEQ(trimmedText, name))'
if old_detect in auto_import_data:
    auto_import_data = auto_import_data.replace(old_detect, new_detect, 1)
elif new_detect not in auto_import_data:
    raise SystemExit("AutoEQ format detection order anchor missing.")
auto_import.write_text(auto_import_data)

# Keep native ParametricEQ filters intact when adding bass/tilt correction.
# Target shaping is fitted separately and appended, never refitted over the imported curve.
peq_fitter = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/audio/peq/PeqFitter.kt"
fitter_data = peq_fitter.read_text()
fitter_anchor = "    /** Root-mean-square error (dB, up to 10 kHz) between fitted filters and target curve. */"
fitter_method = """    /**
     * Adds optional target shaping after an imported native PEQ curve.
     * The imported filters and their order/parameters remain unchanged.
     */
    fun appendTargetShaping(
        base: PeqSettings,
        bassGainDb: Double = 0.0,
        tiltDbPerOctave: Double = 0.0
    ): PeqSettings {
        if (abs(bassGainDb) < 0.01 && abs(tiltDbPerOctave) < 0.01) return base
        val flatBands = List(AutoEQProfile.BAND_FREQUENCIES.size) { 0f }
        val target = curveFrom10BandProfile(
            bandGainsDb = flatBands,
            bassGainDb = bassGainDb,
            tiltDbPerOctave = tiltDbPerOctave
        )
        val shaping = fit(target, sourceName = base.sourceName?.plus(" target shaping") ?: "AutoEQ target shaping")
        val combined = (base.filters + shaping.filters).take(PeqSettings.MAX_FILTERS)
        val safePreamp = minOf(base.preampDb, PeqMath.autoPreampDb(combined))
        return base.copy(preampDb = safePreamp, filters = combined, fitRmsErrorDb = shaping.fitRmsErrorDb).sanitized()
    }

"""
if "appendTargetShaping" not in fitter_data:
    if fitter_data.count(fitter_anchor) != 1: raise SystemExit("PeqFitter insertion anchor mismatch")
    fitter_data = fitter_data.replace(fitter_anchor, fitter_method + fitter_anchor, 1)
peq_fitter.write_text(fitter_data)

auto_manager = root / "app/src/main/java/chromahub/rhythm/app/util/AutoEQManager.kt"
auto_manager_data = auto_manager.read_text()
manager_anchor = """    ): PeqSettings = withContext(Dispatchers.Default) {
        val curve = PeqFitter.curveFrom10BandProfile("""
manager_replacement = """    ): PeqSettings = withContext(Dispatchers.Default) {
        profile.parametricEqText?.takeIf { it.isNotBlank() }?.let { nativeText ->
            ParametricEqText.parse(nativeText, sourceName = profile.name)?.let { nativeSettings ->
                return@withContext PeqFitter.appendTargetShaping(nativeSettings, bassGainDb, tiltDbPerOctave)
            }
        }
        val curve = PeqFitter.curveFrom10BandProfile("""
if manager_anchor in auto_manager_data:
    auto_manager_data = auto_manager_data.replace(manager_anchor, manager_replacement, 1)
elif 'profile.parametricEqText?.takeIf' not in auto_manager_data:
    raise SystemExit("AutoEQ native-apply integration anchor missing.")
auto_manager.write_text(auto_manager_data)

# Keep engine documentation aligned with the expanded, dynamically-sized filter bank.
peq_processor = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/audio/peq/ParametricEqProcessor.kt"
processor_data = peq_processor.read_text()
processor_data = processor_data.replace("supporting up to 20 cascaded", "supporting up to 160 cascaded")
peq_audio_processor = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/audio/peq/RhythmParametricEqAudioProcessor.kt"
audio_processor_data = peq_audio_processor.read_text().replace(
    "Rhythm's 160-filter Double-precision (64 graphic + 64 native parametric + 10 target-shaping filters) audio processor",
    "Rhythm's 128-filter Double-precision (64 graphic + 64 parametric) audio processor"
)
peq_processor.write_text(processor_data)
peq_audio_processor.write_text(audio_processor_data)
# Regression test: prove the actual double-precision engine processes all 64 filters.
peq_test = root / "app/src/test/java/chromahub/rhythm/app/audio/PeqFitterTest.kt"
test_data = peq_test.read_text()
test_case = '''    @Test
    fun nativeAutoEqBassAndTiltAppendShapingWithoutChanging64ImportedFilters() {
        val original = List(64) { index ->
            PeqFilter(PeqFilterType.PEAKING, 30.0 + index * 295.0, 0.1, 1.0)
        }
        val base = PeqSettings(preampDb = -5.3, filters = original, sourceName = "Native 64")
        val bass = PeqFitter.appendTargetShaping(base, bassGainDb = 3.0)
        assertEquals(original, bass.filters.take(64))
        assertTrue(bass.filters.size > 64)
        assertTrue(PeqMath.filtersDb(bass.filters, 45.0) > PeqMath.filtersDb(original, 45.0) + 1.0)

        val tilt = PeqFitter.appendTargetShaping(base, tiltDbPerOctave = 0.5)
        assertEquals(original, tilt.filters.take(64))
        assertTrue(
            PeqMath.filtersDb(tilt.filters, 10_000.0) - PeqMath.filtersDb(tilt.filters, 100.0) >
            PeqMath.filtersDb(original, 10_000.0) - PeqMath.filtersDb(original, 100.0) + 1.0
        )
    }

    @Test
    fun combinedGraphicNativeAndTargetShapingFiltersFitInside160SlotEngine() {
        val graphic = List(64) { index -> PeqFilter(PeqFilterType.PEAKING, 30.0 + index * 300.0, 0.1, 1.0) }
        val native = List(64) { index -> PeqFilter(PeqFilterType.PEAKING, 35.0 + index * 290.0, 0.1, 1.0) }
        val shaped = PeqFitter.appendTargetShaping(PeqSettings(filters = native), 2.0, 0.3)
        val combined = chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(
            PeqSettings(filters = graphic), shaped, true, true
        )
        assertEquals(138, combined.filters.size)
        val processor = ParametricEqProcessor().apply {
            configure(48_000, 2)
            updateSettings(combined)
            setEnabled(true)
        }
        val samples = DoubleArray(2048) { 0.1 * sin(2.0 * PI * 440.0 * (it / 2) / 48_000.0) }
        processor.process(samples, samples.size)
        assertTrue(samples.all { it.isFinite() })
    }

'''
test_anchor = "    @Test\n    fun deviceAutoEqMapRoundTripPersistsBindings() {"
test_case = '''    @Test
    fun bandPassAndBandStopFiltersParseRoundTripAndShapeTheirCenterFrequency() {
        val raw = """
            Filter 1: ON BP Fc 1000 Hz Q 1.0
            Filter 2: ON BN Fc 1000 Hz Q 1.0
        """.trimIndent()
        val parsed = ParametricEqText.parse(raw, sourceName = "Band filter test")!!
        assertEquals(PeqFilterType.BAND_PASS, parsed.filters[0].type)
        assertEquals(PeqFilterType.NOTCH, parsed.filters[1].type)
        val reparsed = ParametricEqText.parse(ParametricEqText.format(parsed))!!
        assertEquals(parsed.filters.map { it.type }, reparsed.filters.map { it.type })

        val bandPass = parsed.filters[0]
        val notch = parsed.filters[1]
        assertTrue(
            "Band-pass must pass its center frequency more than 100 Hz",
            PeqMath.filterDb(bandPass, 1000.0) > PeqMath.filterDb(bandPass, 100.0) + 6.0
        )
        assertTrue(
            "Band-stop must attenuate its center frequency by at least 20 dB",
            PeqMath.filterDb(notch, 1000.0) < PeqMath.filterDb(notch, 100.0) - 20.0
        )
    }

'''
if "bandPassAndBandStopFiltersParseRoundTripAndShapeTheirCenterFrequency" not in test_data:
    if test_anchor not in test_data:
        raise SystemExit("PEQ regression-test insertion point not found.")
    test_data = test_data.replace(test_anchor, test_case + test_anchor, 1)

test_anchor = "    @Test\n    fun deviceAutoEqMapRoundTripPersistsBindings() {"
    fun nativeAutoEqBassAndTiltAppendShapingWithoutChanging64ImportedFilters() {
        val original = List(64) { index ->
            PeqFilter(PeqFilterType.PEAKING, 30.0 + index * 295.0, 0.1, 1.0)
        }
        val base = PeqSettings(preampDb = -5.3, filters = original, sourceName = "Native 64")
        val bass = PeqFitter.appendTargetShaping(base, bassGainDb = 3.0)
        assertEquals(original, bass.filters.take(64))
        assertTrue(bass.filters.size > 64)
        assertTrue(PeqMath.filtersDb(bass.filters, 45.0) > PeqMath.filtersDb(original, 45.0) + 1.0)

        val tilt = PeqFitter.appendTargetShaping(base, tiltDbPerOctave = 0.5)
        assertEquals(original, tilt.filters.take(64))
        assertTrue(
            PeqMath.filtersDb(tilt.filters, 10_000.0) - PeqMath.filtersDb(tilt.filters, 100.0) >
            PeqMath.filtersDb(original, 10_000.0) - PeqMath.filtersDb(original, 100.0) + 1.0
        )
    }

    @Test
    fun combinedGraphicNativeAndTargetShapingFiltersFitInside160SlotEngine() {
        val graphic = List(64) { index -> PeqFilter(PeqFilterType.PEAKING, 30.0 + index * 300.0, 0.1, 1.0) }
        val native = List(64) { index -> PeqFilter(PeqFilterType.PEAKING, 35.0 + index * 290.0, 0.1, 1.0) }
        val shaped = PeqFitter.appendTargetShaping(PeqSettings(filters = native), 2.0, 0.3)
        val combined = chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(
            PeqSettings(filters = graphic), shaped, true, true
        )
        assertEquals(138, combined.filters.size)
        val processor = ParametricEqProcessor().apply {
            configure(48_000, 2)
            updateSettings(combined)
            setEnabled(true)
        }
        val samples = DoubleArray(2048) { 0.1 * sin(2.0 * PI * 440.0 * (it / 2) / 48_000.0) }
        processor.process(samples, samples.size)
        assertTrue(samples.all { it.isFinite() })
    }

    @Test\n    fun deviceAutoEqMapRoundTripPersistsBindings() {"
test_case = '''    @Test
    fun parametricEqEngineProcessesAll128CombinedFiltersWithoutNonFiniteSamples() {
        val filters = List(128) { index ->
            PeqFilter(
                type = PeqFilterType.PEAKING,
                frequencyHz = 20.0 * (20_000.0 / 20.0).pow(index / 63.0),
                gainDb = if (index % 2 == 0) -0.15 else 0.15,
                q = 1.0
            )
        }
        val settings = PeqSettings(filters = filters).sanitized()
        assertEquals("Both 64-filter banks must survive sanitization", 128, settings.filters.size)

        val processor = ParametricEqProcessor().apply {
            configure(48_000, 2)
            updateSettings(settings)
            setEnabled(true)
        }
        val samples = DoubleArray(4096) { index ->
            0.25 * sin(2.0 * PI * 1000.0 * (index / 2) / 48_000.0)
        }
        processor.process(samples, samples.size)

        assertTrue("64-filter processing must produce finite PCM", samples.all { it.isFinite() })
        assertTrue("64-filter processing must alter the signal", samples.indices.any { abs(samples[it]) > 1e-8 && abs(samples[it] - 0.25 * sin(2.0 * PI * 1000.0 * (it / 2) / 48_000.0)) > 1e-7 })
    }

'''
if "parametricEqEngineProcessesAll128CombinedFiltersWithoutNonFiniteSamples" not in test_data:
    if test_anchor not in test_data:
        raise SystemExit("PEQ regression-test insertion point not found; refusing unsafe patch.")
    test_data = test_data.replace(test_anchor, test_case + test_anchor, 1)

test_case = '''    @Test
    fun autoPreampDetectsNarrowHighQBoostBetweenCoarseDisplayGridPoints() {
        val center = 20.0 * 2.0.pow(70.5 / 12.0)
        val narrowBoost = listOf(
            PeqFilter(PeqFilterType.PEAKING, frequencyHz = center, gainDb = 12.0, q = 16.0)
        )
        val coarse = PeqMath.autoPreampDb(narrowBoost, PeqMath.LOG_GRID)
        val dense = PeqMath.autoPreampDb(narrowBoost)
        assertTrue("Dense AutoPreamp must catch the full narrow-band boost", dense <= -11.5)
        assertTrue("The coarse display grid should demonstrate why headroom needs a denser grid", coarse > dense + 1.0)
    }

'''
if "autoPreampDetectsNarrowHighQBoostBetweenCoarseDisplayGridPoints" not in test_data:
    if test_anchor not in test_data:
        raise SystemExit("PEQ regression-test insertion point not found for dense AutoPreamp test.")
    test_data = test_data.replace(test_anchor, test_case + test_anchor, 1)

test_case = '''    @Test
    fun combinedGraphicAndParametricBoostsReceiveSharedAutomaticHeadroom() {
        val graphic = List(64) { index ->
            PeqFilter(
                type = PeqFilterType.PEAKING,
                frequencyHz = 20.0 * (20_000.0 / 20.0).pow(index / 63.0),
                gainDb = if (index in 20..24) 4.0 else 0.0,
                q = 8.65
            )
        }
        val parametric = listOf(
            PeqFilter(PeqFilterType.PEAKING, frequencyHz = 1000.0, gainDb = 5.0, q = 1.0)
        )
        val combined = graphic + parametric
        val headroom = PeqMath.autoPreampDb(combined)
        assertTrue("Combined positive EQ boosts must request negative headroom", headroom < 0.0)
        val peakAfterHeadroom = PeqMath.LOG_GRID.maxOf { PeqMath.filtersDb(combined, it) + headroom }
        assertTrue("Automatic headroom must keep the sampled combined response at or below 0 dB", peakAfterHeadroom <= 0.05)
        assertEquals("Flat EQ must not attenuate", 0.0, PeqMath.autoPreampDb(emptyList()), 0.0)
    }

'''
if "combinedGraphicAndParametricBoostsReceiveSharedAutomaticHeadroom" not in test_data:
    if test_anchor not in test_data:
        raise SystemExit("PEQ regression-test insertion point not found; refusing unsafe headroom test.")
    test_data = test_data.replace(test_anchor, test_case + test_anchor, 1)
extra_tests = """
    @Test
    fun novaEqBankPolicyOnlyProcessesTheEnabledBankAndPreservesStoredCurves() {
        val gf = PeqFilter(PeqFilterType.PEAKING, 120.0, 3.0, 8.65)
        val pf = PeqFilter(PeqFilterType.PEAKING, 2400.0, -2.0, 1.2)
        val graphic = PeqSettings(-0.5, listOf(gf))
        val parametric = PeqSettings(-0.25, listOf(pf))
        assertEquals(listOf(gf), chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(graphic, parametric, true, false).filters)
        assertEquals(listOf(pf), chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(graphic, parametric, false, true).filters)
        val bypassed = chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(graphic, parametric, false, false)
        assertTrue(bypassed.filters.isEmpty())
        assertEquals(0.0, bypassed.preampDb, 0.0)
        assertEquals(listOf(gf), graphic.filters)
        assertEquals(listOf(pf), parametric.filters)
    }

    @Test
    fun novaEqBankPolicyAppliesHeadroomOnlyToSelectedCurve() {
        val filter = PeqFilter(PeqFilterType.PEAKING, 1000.0, 8.0, 1.0)
        val active = chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(PeqSettings(filters = listOf(filter)), null, true, false)
        assertTrue(active.preampDb < -7.0)
    }

    @Test
    fun bandPassAndNotchFiltersHaveExpectedFrequencyResponses() {
        val bp = PeqFilter(PeqFilterType.BAND_PASS, 1000.0, 0.0, 1.0)
        val notch = PeqFilter(PeqFilterType.NOTCH, 1000.0, 0.0, 1.0)
        assertTrue(abs(PeqMath.filterDb(bp, 1000.0)) < 0.2)
        assertTrue(PeqMath.filterDb(bp, 100.0) < -15.0)
        assertTrue(PeqMath.filterDb(notch, 1000.0) < -35.0)
        assertTrue(abs(PeqMath.filterDb(notch, 100.0)) < 0.2)
        assertTrue(PeqMath.coefficients(bp).all { it.isFinite() })
        assertTrue(PeqMath.coefficients(notch).all { it.isFinite() })
    }
"""
if "novaEqBankPolicyOnlyProcessesTheEnabledBankAndPreservesStoredCurves" not in test_data:
    test_data = test_data.replace(test_anchor, extra_tests + "\n" + test_anchor, 1)
# Verify that the actual text parser accepts the full 64-filter PEQ capacity.
native_64_test = '''    @Test
    fun nativeAutoEqParametricTextRetainsAll64FiltersAndOriginalPreamp() {
        val raw = buildString {
            appendLine("Preamp: -5.3 dB")
            repeat(64) { index ->
                val frequency = 30 + index * 300
                appendLine("Filter ${index + 1}: ON PK Fc $frequency Hz Gain 0.1 dB Q 1.0")
            }
        }
        val parsed = ParametricEqText.parse(raw, sourceName = "Native AutoEQ")
        assertNotNull(parsed)
        assertEquals(64, parsed!!.filters.size)
        assertEquals(-5.3, parsed.preampDb, 0.001)
        assertEquals(64, parsed.filters.count { it.enabled })
    }

'''
if "nativeAutoEqParametricTextRetainsAll64FiltersAndOriginalPreamp" not in test_data:
    test_data = test_data.replace(test_anchor, native_64_test + test_anchor, 1)
peq_test.write_text(test_data)

# Ensure AutoEQ imports preserve the native filter file instead of flattening it to 10 points.
auto_import_test = root / "app/src/test/java/chromahub/rhythm/app/util/AutoEQImportExportTest.kt"
auto_import_test_data = auto_import_test.read_text()
import_test_anchor = "    @Test\n    fun autoDetectAndParse_detectsFixedBandFormat() {"
import_test_case = '''    @Test
    fun nativeParametricImportPreservesOriginalFilterText() {
        val raw = """
            Preamp: -5.3 dB
            Filter 1: ON LSC Fc 105 Hz Gain 3.6 dB Q 0.70
            Filter 2: ON PK Fc 47 Hz Gain -2.2 dB Q 0.34
            Filter 3: ON PK Fc 586 Hz Gain 1.9 dB Q 0.96
            Filter 4: ON PK Fc 8473 Hz Gain -3.4 dB Q 2.46
            Filter 5: ON HSC Fc 10000 Hz Gain 2.1 dB Q 0.70
        """.trimIndent()
        val imported = AutoEQImportExport.autoDetectAndParse(raw, "Sony Example").single()
        assertEquals(raw, imported.parametricEqText)
    }

'''
if "nativeParametricImportPreservesOriginalFilterText" not in auto_import_test_data:
    if import_test_anchor not in auto_import_test_data:
        raise SystemExit("Native AutoEQ import regression-test anchor missing.")
    auto_import_test_data = auto_import_test_data.replace(import_test_anchor, import_test_case + import_test_anchor, 1)
auto_import_test.write_text(auto_import_test_data)

lang = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/components/settings/LanguageSwitcher.kt"
data = lang.read_text()
anchor = 'LanguageOption("en", "English", "English", 100),'
if anchor not in data:
    raise SystemExit("Language list anchor not found; refusing an unsafe patch.")
# Nova ships English only. Remove any inherited Persian option and expose only English.
data = re.sub(r'^.*LanguageOption\("fa"[^\n]*\n', '', data, flags=re.M)
lang.write_text(data)

locale = root / "app/src/main/res/xml/locale_config.xml"
locale.write_text("""<?xml version="1.0" encoding="utf-8"?>
<locale-config xmlns:android="http://schemas.android.com/apk/res/android">
    <locale android:name="en" />
</locale-config>
""")


# Keep the 64 graphic bands and 64 parametric filters independently saved,
# then cascade both banks through the same Double-precision playback engine.
service = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/MediaPlaybackService.kt"
service_data = service.read_text()
crash_reporter_import = "import chromahub.rhythm.app.util.CrashReporter"
if crash_reporter_import not in service_data:
    import_match = re.search(r"(?m)^import\s+", service_data)
    if import_match is None:
        raise SystemExit("MediaPlaybackService import section missing for diagnostics.")
    service_data = service_data[:import_match.start()] + crash_reporter_import + "\n" + service_data[import_match.start():]
sync_pattern = re.compile(
    r"        val storedPeq = chromahub\.rhythm\.app\.infrastructure\.audio\.peq\.PeqSettings\.fromJson\(\s*"
    r"appSettings\.presetsPrefs\.parametricEqJson\.value\s*\)\s*\?: run \{.*?"
    r"        peq\.updateSettings\(storedPeq\)\s*"
    r"        peq\.setEnabled\(eqEnabled && !storedPeq\.isFlat\)",
    re.DOTALL
)
new_sync = """        val graphicEnabled = appSettings.presetsPrefs.graphicEqEnabled.value
        val parametricEnabled = appSettings.presetsPrefs.parametricEqEnabled.value
        val storedPeq = chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings.fromJson(
            appSettings.presetsPrefs.parametricEqJson.value
        ) ?: run {
            val bands = appSettings.equalizerBandLevels.value
                .split(",").mapNotNull { it.toFloatOrNull() }
            if (bands.any { kotlin.math.abs(it) >= 0.01f }) {
                chromahub.rhythm.app.infrastructure.audio.peq.PeqFitter.from10BandDirect(bands)
            } else {
                chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings()
            }
        }
        val graphic = chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings.fromJson(
            appSettings.presetsPrefs.graphicEqJson.value
        )
        val activeSettings = chromahub.rhythm.app.infrastructure.audio.peq.NovaEqBankPolicy.resolve(
            graphic, storedPeq, graphicEnabled, parametricEnabled
        )
        peq.updateSettings(activeSettings)
        peq.setEnabled(eqEnabled && (graphicEnabled || parametricEnabled) && !activeSettings.isFlat)"""
service_data, sync_count = sync_pattern.subn(lambda _: new_sync, service_data, count=1)
if sync_count != 1:
    raise SystemExit(f"Parametric EQ sync block not found uniquely (matches={sync_count}); refusing unsafe graphic EQ integration.")


collector_anchor = """        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                appSettings.equalizerEnabled,
                appSettings.equalizerBandLevels,
                appSettings.presetsPrefs.parametricEqJson,
                appSettings.presetsPrefs.doublePrecisionPeqEnabled,
                appSettings.audioRoutingMode
            ) { _, _, _, _, _ -> }.collect {
                syncParametricEqFromSettings()
            }
        }"""
collector_replacement = collector_anchor + """

        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                appSettings.presetsPrefs.graphicEqJson,
                appSettings.presetsPrefs.graphicEqEnabled,
                appSettings.presetsPrefs.parametricEqEnabled
            ) { _, _, _ -> }.collect {
                syncParametricEqFromSettings()
            }
        }"""
if collector_anchor in service_data:
    service_data = service_data.replace(collector_anchor, collector_replacement, 1)
elif "appSettings.presetsPrefs.graphicEqEnabled" not in service_data:
    raise SystemExit("EQ bank settings collector anchor missing.")

# Add the single unified output control to the existing player chrome only.
output_source = root / "NovaOutputButton.kt"
output_target = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/components/player/NovaOutputButton.kt"
if not output_source.exists():
    raise SystemExit("Unified output button source is missing.")
output_target.write_text(output_source.read_text())


def merge_nova_output_strings(path, entries):
    path.parent.mkdir(parents=True, exist_ok=True)
    data = path.read_text() if path.exists() else "<resources>\n</resources>\n"
    for key, value in entries:
        if f'name="{key}"' not in data:
            data = data.replace("</resources>", f'    <string name="{key}">{value}</string>\n</resources>', 1)
    path.write_text(data)

output_english_strings = [
    ("nova_output_button_desc", "Audio output"),
    ("nova_output_title", "Audio output"),
    ("nova_output_cast", "Chromecast"),
    ("nova_output_no_cast", "No Chromecast audio devices found"),
    ("nova_output_dlna", "DLNA / UPnP"),
    ("nova_output_searching", "Searching local network…"),
    ("nova_output_no_dlna", "No DLNA renderers found"),
    ("nova_output_pcm_desc", "PCM audio over local network"),
    ("nova_output_disconnect", "Disconnect DLNA"),
    ("nova_output_close", "Close"),
    ("nova_copy_error", "Copy error details"),
]
merge_nova_output_strings(root / "app/src/main/res/values/strings.xml", output_english_strings)



# Put the one shared output button in PlayerScreen's common overlay so it is
# present for every Rhythm player style without duplicating controls or changing
# the layout of Material/Expressive screens.
player_screen = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/screens/player/PlayerScreen.kt"
player_data = player_screen.read_text()
output_import = "import chromahub.rhythm.app.shared.presentation.components.player.NovaOutputButton"
if output_import not in player_data:
    import_anchor = "import chromahub.rhythm.app.shared.presentation.components.icons.RhythmIcons"
    if import_anchor not in player_data:
        raise SystemExit("Common player icon import anchor not found.")
    player_data = player_data.replace(import_anchor, import_anchor + "\n" + output_import, 1)
if "import androidx.compose.foundation.layout.statusBarsPadding" not in player_data:
    player_data = player_data.replace(
        "import androidx.compose.foundation.layout.fillMaxSize",
        "import androidx.compose.foundation.layout.fillMaxSize\nimport androidx.compose.foundation.layout.statusBarsPadding",
        1
    )
output_overlay_anchor = "    AnimatedVisibility(\n        visible = showFullScreenLyrics,"
if "NovaOutputButton(" not in player_data:
    if output_overlay_anchor not in player_data:
        raise SystemExit("Common player overlay insertion point not found.")
    player_data = player_data.replace(
        output_overlay_anchor,
        """    if (!showFullScreenLyrics) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
            NovaOutputButton(
                modifier = Modifier.statusBarsPadding().padding(top = 8.dp, end = 16.dp)
            )
        }
    }

    AnimatedVisibility(
        visible = showFullScreenLyrics,""",
        1
    )
player_screen.write_text(player_data)



# Add a dedicated SharedPreferences-backed graphic EQ setting without changing Rhythm UI structure.
pref_source = root / "PreferenceStoreDelegates.graphic.patch"
pref_target = root / "app/src/main/java/chromahub/rhythm/app/shared/data/model/settings/PreferenceStoreDelegates.kt"
if not pref_source.exists():
    raise SystemExit("Graphic EQ preference patch source is missing.")
pref_target.write_text(pref_source.read_text())

# Install the native 64-band Graphic EQ and 64-filter Parametric EQ in place of
# the inherited 10-band slider panel. Do not leave a duplicate legacy 10-band UI.
editor_source = root / "NovaParametricEditor.kt"
editor_target = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/screens/NovaParametricEditor.kt"
if not editor_source.exists():
    raise SystemExit("Nova 64-band EQ editor source is missing.")
editor_target.write_text(editor_source.read_text())
editor_data = editor_target.read_text()
if "Rhythm settings" in editor_data or re.search(r"[\u0600-\u06FF]", editor_data):
    raise SystemExit("Legacy brand or non-English text remains in Nova EQ editor.")

equalizer_screen = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/screens/EqualizerScreen.kt"
screen_data = equalizer_screen.read_text()
frequency_start = screen_data.find("        val frequencyBandsContent: @Composable () -> Unit = {")
audio_effects_start = screen_data.find("        val audioEffectsContent:", frequency_start)
if frequency_start < 0 or audio_effects_start < 0:
    raise SystemExit("Could not locate the inherited 10-band equalizer panel.")
replacement = """        val frequencyBandsContent: @Composable () -> Unit = {
            NovaParametricEditor(viewModel)
        }

"""
screen_data = screen_data[:frequency_start] + replacement + screen_data[audio_effects_start:]
equalizer_screen.write_text(screen_data)


# Reuse Rhythm's existing animated arc control as a compact rotary dial for
# the already-implemented compressor and limiter parameters. No DSP engine or
# settings model is duplicated; every edit still updates ViperSettingsRepository.
dial_source = root / "ViperDialRow.kt"
dial_target = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/components/viper/ViperDialRow.kt"
if not dial_source.exists():
    raise SystemExit("Viper rotary control source is missing.")
dial_target.write_text(dial_source.read_text())

viper_screen = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/screens/settings/ViperSettingsScreen.kt"
viper_data = viper_screen.read_text()
viper_import = "import chromahub.rhythm.app.shared.presentation.components.viper.ViperDialRow"
if viper_import not in viper_data:
    import_anchor = "import chromahub.rhythm.app.shared.presentation.components.viper.ViperSliderRow"
    if import_anchor not in viper_data:
        raise SystemExit("Viper slider import anchor not found.")
    viper_data = viper_data.replace(import_anchor, import_anchor + "\n" + viper_import, 1)

# Every numeric control in Rhythm's existing ViPER DSP screen uses the
# compact rotary control with direct numeric entry. Boolean and segmented
# controls, section order, cards and navigation remain untouched.
viper_data, dial_count = re.subn(r"\bViperSliderRow(?=\()", "ViperDialRow", viper_data)
if dial_count == 0 and "ViperDialRow(" not in viper_data:
    raise SystemExit("No numeric ViPER controls were converted.")
viper_data = viper_data.replace(
    "import chromahub.rhythm.app.shared.presentation.components.viper.ViperSliderRow\n", ""
)
if "ViperSliderRow(" in viper_data:
    raise SystemExit("A numeric ViPER slider was left unconverted.")
viper_screen.write_text(viper_data)


# Bring the already-tested PCM transport into the Rhythm source tree. The
# transport remains in its own package and does not replace Rhythm playback.
dlna_source_dir = root / "dlna"
dlna_target_dir = root / "app/src/main/java/com/sadr/musicplayer"
dlna_target_dir.mkdir(parents=True, exist_ok=True)
required_dlna_sources = [
    "DlnaGenerationPacketQueue.kt",
    "DlnaPcmResampler.kt",
    "DlnaTrackPcmSource.kt",
    "DlnaFirstGetDeadline.kt",
    "DlnaStreamEndGrace.kt",
    "DlnaPcmStreamSource.kt",
    "DlnaActivePcmStreamSource.kt",
    "DlnaPcmTapAudioProcessor.kt",
    "DlnaPcmHttpFormat.kt",
    "DlnaPcmHttpServer.kt",
    "DlnaDiscovery.kt",
]
for source_name in required_dlna_sources:
    source_path = dlna_source_dir / source_name
    if not source_path.exists():
        raise SystemExit(f"DLNA integration source is missing: {source_name}")
    shutil.copy2(source_path, dlna_target_dir / source_name)

# Rhythm owns two ExoPlayer instances for crossfade. Each gets its own PCM tap;
# only the active player's tap is exposed to the DLNA session. The tap is placed
# after Sonic so remote PCM reflects the complete player DSP/playback chain.
engine = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/player/RhythmPlayerEngine.kt"
engine_data = engine.read_text()
engine_import = "import com.sadr.musicplayer.DlnaPcmTapAudioProcessor"
if engine_import not in engine_data:
    import_anchor = "import androidx.media3.common.audio.SonicAudioProcessor"
    if import_anchor not in engine_data:
        raise SystemExit("Rhythm engine Sonic processor import anchor not found.")
    engine_data = engine_data.replace(import_anchor, import_anchor + "\n" + engine_import, 1)

prop_anchor = "    private var playerBHapticsTap: MusicHapticsTapProcessor? = null"
if "private var playerADlnaTap:" not in engine_data:
    if prop_anchor not in engine_data:
        raise SystemExit("Rhythm engine player processor property anchor not found.")
    engine_data = engine_data.replace(
        prop_anchor,
        prop_anchor + "\n    @Volatile private var playerADlnaTap: DlnaPcmTapAudioProcessor? = null\n    @Volatile private var playerBDlnaTap: DlnaPcmTapAudioProcessor? = null",
        1
    )

a_anchor = "        val aHapticsTap = hapticsController?.let { MusicHapticsTapProcessor(it) }"
if "val aDlnaTap = DlnaPcmTapAudioProcessor()" not in engine_data:
    if a_anchor not in engine_data:
        raise SystemExit("Player A processor construction anchor not found.")
    engine_data = engine_data.replace(a_anchor, a_anchor + "\n        val aDlnaTap = DlnaPcmTapAudioProcessor()", 1)
    b_anchor = "        val bHapticsTap = hapticsController?.let { MusicHapticsTapProcessor(it) }"
    if b_anchor not in engine_data:
        raise SystemExit("Player B processor construction anchor not found.")
    engine_data = engine_data.replace(b_anchor, b_anchor + "\n        val bDlnaTap = DlnaPcmTapAudioProcessor()", 1)

assign_a = "        playerAHapticsTap = aHapticsTap"
assign_b = "        playerBHapticsTap = bHapticsTap"
if "playerADlnaTap = aDlnaTap" not in engine_data:
    engine_data = engine_data.replace(assign_a, assign_a + "\n        playerADlnaTap = aDlnaTap", 1)
    engine_data = engine_data.replace(assign_b, assign_b + "\n        playerBDlnaTap = bDlnaTap", 1)

old_player_a = "hapticsTapProcessor = aHapticsTap)"
old_player_b = "hapticsTapProcessor = bHapticsTap)"
if "dlnaTapProcessor = aDlnaTap" not in engine_data:
    if old_player_a not in engine_data or old_player_b not in engine_data:
        raise SystemExit("Initial Rhythm player construction anchors not found.")
    engine_data = engine_data.replace(old_player_a, "hapticsTapProcessor = aHapticsTap, dlnaTapProcessor = aDlnaTap)", 1)
    engine_data = engine_data.replace(old_player_b, "hapticsTapProcessor = bHapticsTap, dlnaTapProcessor = bDlnaTap)", 1)

# Finish the live PCM tap wiring. The tap is deliberately after Sonic so
# network renderers receive the same post-DSP, post-playback-rate PCM as local output.
const_anchor = "        hapticsTapProcessor: MusicHapticsTapProcessor? = null\n    ): ExoPlayer {"
if const_anchor not in engine_data:
    raise SystemExit("Rhythm buildPlayer signature anchor missing for post-DSP PCM tap.")
engine_data = engine_data.replace(
    const_anchor,
    "        hapticsTapProcessor: MusicHapticsTapProcessor? = null,\n        dlnaTapProcessor: DlnaPcmTapAudioProcessor? = null\n    ): ExoPlayer {",
    1
)

processor_chain_anchor = "(listOf(safeSilenceSkippingProcessor) + processors + sonicAudioProcessor).toTypedArray()"
if processor_chain_anchor not in engine_data:
    raise SystemExit("Audio processor chain anchor missing for post-Sonic PCM tap.")
engine_data = engine_data.replace(
    processor_chain_anchor,
    "(listOf(safeSilenceSkippingProcessor) + processors + sonicAudioProcessor + listOfNotNull(dlnaTapProcessor)).toTypedArray()",
    1
)

swap_anchor = "        playerBHapticsTap = outgoingHapticsTap"
if swap_anchor not in engine_data:
    raise SystemExit("Crossfade processor swap anchor missing for PCM tap.")
if "playerADlnaTap = incomingDlnaTap" not in engine_data:
    engine_data = engine_data.replace(
        swap_anchor,
        swap_anchor + "\n        playerADlnaTap = incomingDlnaTap\n        playerBDlnaTap = outgoingDlnaTap",
        1
    )
tap_capture_anchor = "        val incomingHapticsTap = playerBHapticsTap"
if tap_capture_anchor not in engine_data:
    raise SystemExit("Crossfade incoming processor anchor missing for PCM tap.")
if "val incomingDlnaTap = playerBDlnaTap" not in engine_data:
    engine_data = engine_data.replace(
        tap_capture_anchor,
        tap_capture_anchor + "\n        val outgoingDlnaTap = playerADlnaTap\n        val incomingDlnaTap = playerBDlnaTap",
        1
    )

rebuild_anchor = "            val otherHapticsTap = if (incomingReplayGain === playerAReplayGain) playerBHapticsTap else playerAHapticsTap"
if rebuild_anchor not in engine_data:
    raise SystemExit("Standby player rebuild anchor missing for PCM tap.")
engine_data = engine_data.replace(
    rebuild_anchor,
    rebuild_anchor + "\n            val otherDlnaTap = if (incomingReplayGain === playerAReplayGain) playerBDlnaTap else playerADlnaTap",
    1
)
rebuild_call_anchor = "                hapticsTapProcessor = otherHapticsTap\n            ).apply {"
if rebuild_call_anchor not in engine_data:
    raise SystemExit("Standby player build call missing for PCM tap.")
engine_data = engine_data.replace(
    rebuild_call_anchor,
    "                hapticsTapProcessor = otherHapticsTap,\n                dlnaTapProcessor = otherDlnaTap\n            ).apply {",
    1
)

api_anchor = "    fun getActiveReplayGainProcessor(): ReplayGainAudioProcessor? = activeReplayGainProcessor"
if api_anchor not in engine_data:
    raise SystemExit("Engine public API insertion anchor missing for PCM tap.")
tap_api = """    fun setDlnaStreamingEnabled(enabled: Boolean) {
        listOfNotNull(playerADlnaTap, playerBDlnaTap).forEach { tap ->
            if (enabled) tap.clearStream()
            tap.streamingEnabled = enabled
            if (!enabled) tap.clearStream()
        }
    }

    fun getActiveDlnaTap(): DlnaPcmTapAudioProcessor =
        playerADlnaTap ?: error("Active post-DSP PCM tap is not initialized")

"""
if "fun getActiveDlnaTap():" not in engine_data:
    engine_data = engine_data.replace(api_anchor, tap_api + api_anchor, 1)


# Integrate the PCM transport with the actual MediaPlaybackService. Discovery,
# HTTP serving and AVTransport commands stay separate from the audio engine.
service_imports = """
import com.sadr.musicplayer.DlnaActivePcmStreamSource
import com.sadr.musicplayer.DlnaDiscovery
import com.sadr.musicplayer.DlnaPcmHttpFormat
import com.sadr.musicplayer.DlnaPcmHttpServer
import com.sadr.musicplayer.DlnaRenderer
import com.sadr.musicplayer.selectDlnaPcmHttpFormat
"""
if "import com.sadr.musicplayer.DlnaDiscovery" not in service_data:
    import_match = re.search(r"(?m)^import\s+", service_data)
    if import_match is None:
        raise SystemExit("MediaPlaybackService import section missing for DLNA.")
    service_data = service_data[:import_match.start()] + service_imports.strip() + "\n" + service_data[import_match.start():]

service_field_anchor = "    private lateinit var appSettings: AppSettings"
dlna_fields = """
    @Volatile private var activeDlnaRenderer: DlnaRenderer? = null
    @Volatile private var dlnaPcmServer: DlnaPcmHttpServer? = null
    val isDlnaOutputActive: Boolean
        get() = activeDlnaRenderer != null && dlnaPcmServer != null
"""
if "private var activeDlnaRenderer:" not in service_data:
    if service_field_anchor not in service_data:
        raise SystemExit("MediaPlaybackService settings field missing for DLNA state.")
    service_data = service_data.replace(service_field_anchor, service_field_anchor + "\n" + dlna_fields, 1)

dlna_methods_anchor = "    private class ServiceForwardingPlayer("
dlna_methods = """
    suspend fun discoverDlnaRenderers(): List<DlnaRenderer> =
        DlnaDiscovery.discover(applicationContext)

    suspend fun connectDlnaRenderer(renderer: DlnaRenderer) {
        check(::rhythmPlayerEngine.isInitialized && ::player.isInitialized) {
            "The audio engine is not ready for DLNA output."
        }
        check(player.isPlaying) {
            "Start a track before connecting a DLNA renderer."
        }
        releaseDlnaSession()
        val streamFormat = selectDlnaPcmHttpFormat(renderer.sinkProtocols)
        rhythmPlayerEngine.setDlnaStreamingEnabled(true)
        val server = DlnaPcmHttpServer(
            tap = DlnaActivePcmStreamSource { rhythmPlayerEngine.getActiveDlnaTap() },
            streamFormat = streamFormat,
            onStreamCompleted = {
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (activeDlnaRenderer === renderer) releaseDlnaSession()
                }
            },
            onStreamFailed = { details ->
                serviceScope.launch(Dispatchers.Main.immediate) {
                    chromahub.rhythm.app.util.CrashReporter.recordDiagnosticError(
                        applicationContext, "DLNA PCM HTTP stream", IllegalStateException(details)
                    )
                    if (activeDlnaRenderer === renderer) releaseDlnaSession()
                }
            },
            onFirstPacketWritten = {
                Log.d(TAG, "First processed PCM packet was written to the DLNA HTTP connection; local audio remains enabled until renderer playback is confirmed.")
            }
        )
        activeDlnaRenderer = renderer
        dlnaPcmServer = server
        try {
            val mediaUrl = server.start()
            DlnaDiscovery.setAvTransportUri(renderer, mediaUrl)
            DlnaDiscovery.playWhenReady(renderer)
        } catch (failure: Exception) {
            releaseDlnaSession()
            throw failure
        }
    }

    suspend fun disconnectDlnaRenderer() {
        val renderer = activeDlnaRenderer
        releaseDlnaSession()
        if (renderer != null) runCatching { DlnaDiscovery.stop(renderer) }
    }

    private fun releaseDlnaSession() {
        activeDlnaRenderer = null
        dlnaPcmServer?.close()
        dlnaPcmServer = null
        if (::rhythmPlayerEngine.isInitialized) {
            rhythmPlayerEngine.setDlnaStreamingEnabled(false)
        }
    }

    fun requestDlnaPlay() {
        val renderer = activeDlnaRenderer ?: return
        serviceScope.launch {
            runCatching { DlnaDiscovery.playWhenReady(renderer) }
                .onFailure { chromahub.rhythm.app.util.CrashReporter.recordDiagnosticError(applicationContext, "DLNA Play", it) }
        }
    }

    fun requestDlnaPause() {
        val renderer = activeDlnaRenderer ?: return
        serviceScope.launch {
            runCatching { DlnaDiscovery.pause(renderer) }
                .onFailure { chromahub.rhythm.app.util.CrashReporter.recordDiagnosticError(applicationContext, "DLNA Pause", it) }
        }
    }

    fun requestDlnaStop() {
        val renderer = activeDlnaRenderer ?: return
        serviceScope.launch {
            runCatching { DlnaDiscovery.stop(renderer) }
                .onFailure { chromahub.rhythm.app.util.CrashReporter.recordDiagnosticError(applicationContext, "DLNA Stop", it) }
            releaseDlnaSession()
        }
    }

"""
if "suspend fun connectDlnaRenderer(renderer: DlnaRenderer)" not in service_data:
    if dlna_methods_anchor not in service_data:
        raise SystemExit("MediaPlaybackService method insertion point missing for DLNA.")
    service_data = service_data.replace(dlna_methods_anchor, dlna_methods + dlna_methods_anchor, 1)

service_data = service_data.replace(
    '        instanceForWidgetAndLyricsOnly = null\n        Log.d(TAG, "Service being destroyed")',
    '        instanceForWidgetAndLyricsOnly = null\n        releaseDlnaSession()\n        Log.d(TAG, "Service being destroyed")',
    1
)

# Route explicit media-session controls to the remote renderer while preserving
# the local player's timeline and state machine.
forwarding_anchor = """    private class ServiceForwardingPlayer(
        rawPlayer: Player,
        private val serviceRef: java.lang.ref.WeakReference<MediaPlaybackService>
    ) : ForwardingPlayer(rawPlayer) {
        fun detach() {
            serviceRef.clear()
        }
"""
forwarding_replacement = forwarding_anchor + """
        override fun play() {
            serviceRef.get()?.requestDlnaPlay()
            super.play()
        }

        override fun pause() {
            serviceRef.get()?.requestDlnaPause()
            super.pause()
        }

        override fun stop() {
            serviceRef.get()?.requestDlnaStop()
            super.stop()
        }
"""
if "serviceRef.get()?.requestDlnaPause()" not in service_data:
    if forwarding_anchor not in service_data:
        raise SystemExit("Service forwarding player control anchor missing for DLNA.")
    service_data = service_data.replace(forwarding_anchor, forwarding_replacement, 1)

# Persist both previously prepared source transformations. Without these writes,
# the PEQ sync and player tap edits existed only in Python memory and never reached Kotlin.
service.write_text(service_data)
engine.write_text(engine_data)
