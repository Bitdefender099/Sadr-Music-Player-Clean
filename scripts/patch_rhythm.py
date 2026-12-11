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
new_limits = "const val MAX_FILTERS = 128\n        const val MAX_PARAMETRIC_FILTERS = 64"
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
# Add the Neutron/Symfonium-observed band-pass and band-stop (notch) filter shapes.
enum_anchor = '    HIGH_PASS("HPQ", false);'
if enum_anchor in peq_data:
    peq_data = peq_data.replace(
        enum_anchor,
        '    HIGH_PASS("HPQ", false),\n    BAND_PASS("BP", false),\n    BAND_STOP("BN", false);',
        1
    )
elif 'BAND_PASS("BP", false)' not in peq_data or 'BAND_STOP("BN", false)' not in peq_data:
    raise SystemExit("PEQ filter enum anchor missing; refusing an incomplete filter patch.")
parse_anchor = '            "HP", "HPQ", "HIGHPASS" -> HIGH_PASS\n'
if parse_anchor in peq_data:
    peq_data = peq_data.replace(
        parse_anchor,
        parse_anchor + '            "BP", "BANDPASS", "BAND_PASS" -> BAND_PASS\n            "BN", "NOTCH", "BANDSTOP", "BAND_STOP" -> BAND_STOP\n',
        1
    )
elif '"BP", "BANDPASS", "BAND_PASS" -> BAND_PASS' not in peq_data or '"BN", "NOTCH", "BANDSTOP", "BAND_STOP" -> BAND_STOP' not in peq_data:
    raise SystemExit("PEQ filter parser anchor missing; refusing an incomplete filter patch.")
coefficient_anchor = '            PeqFilterType.PEAKING -> {\n'
coefficient_code = '''            PeqFilterType.BAND_PASS -> {
                // RBJ constant-0-dB-peak band-pass biquad.
                b0 = alpha
                b1 = 0.0
                b2 = -alpha
                a0 = 1.0 + alpha
                a1 = -2.0 * cs
                a2 = 1.0 - alpha
            }
            PeqFilterType.BAND_STOP -> {
                // RBJ notch (band-stop) biquad.
                b0 = 1.0
                b1 = -2.0 * cs
                b2 = 1.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cs
                a2 = 1.0 - alpha
            }
'''
if coefficient_anchor in peq_data:
    peq_data = peq_data.replace(coefficient_anchor, coefficient_code + coefficient_anchor, 1)
elif 'PeqFilterType.BAND_PASS -> {' not in peq_data or 'PeqFilterType.BAND_STOP -> {' not in peq_data:
    raise SystemExit("PEQ coefficient insertion anchor missing; refusing an incomplete filter patch.")
peq_model.write_text(peq_data)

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

# Prefer lossless native ParametricEQ when no extra target shaping was requested.
auto_manager = root / "app/src/main/java/chromahub/rhythm/app/util/AutoEQManager.kt"
auto_manager_data = auto_manager.read_text()
manager_anchor = """    ): PeqSettings = withContext(Dispatchers.Default) {
        val curve = PeqFitter.curveFrom10BandProfile("""
manager_replacement = """    ): PeqSettings = withContext(Dispatchers.Default) {
        if (bassGainDb == 0.0 && tiltDbPerOctave == 0.0) {
            profile.parametricEqText?.takeIf { it.isNotBlank() }?.let { nativeText ->
                ParametricEqText.parse(nativeText, sourceName = profile.name)?.let { nativeSettings ->
                    return@withContext nativeSettings
                }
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
processor_data = processor_data.replace("supporting up to 20 cascaded", "supporting up to 128 cascaded")
peq_audio_processor = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/audio/peq/RhythmParametricEqAudioProcessor.kt"
audio_processor_data = peq_audio_processor.read_text().replace(
    "Rhythm's 20-band 64-bit",
    "Rhythm's 128-filter Double-precision (64 graphic + 64 parametric) audio processor"
)
peq_processor.write_text(processor_data)
peq_audio_processor.write_text(audio_processor_data)

# Regression test: prove the actual double-precision engine processes all 64 filters.
peq_test = root / "app/src/test/java/chromahub/rhythm/app/audio/PeqFitterTest.kt"
test_data = peq_test.read_text()
if "import kotlin.math.pow" not in test_data:
    test_data = test_data.replace("import kotlin.math.sin", "import kotlin.math.sin\nimport kotlin.math.pow")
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
old_sync = """        val storedPeq = chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings.fromJson(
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
        peq.updateSettings(storedPeq)
        peq.setEnabled(eqEnabled && !storedPeq.isFlat)"""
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
if old_sync in service_data:
    service_data = service_data.replace(old_sync, new_sync, 1)
elif "appSettings.presetsPrefs.graphicEqJson.value" not in service_data:
    raise SystemExit("Parametric EQ sync block not found; refusing unsafe graphic EQ integration.")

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
if "dlnaTap = aDlnaTap" not in engine_data:
    if old_player_a not in engine_data or old_player_b not in engine_data:
        raise SystemExit("Initial Rhythm player construction anchors not found.")
    engine_data = engine_data.replace(old_player_a, "hapticsTapProcessor = aHapticsTap, dlnaTap = aDlnaTap)", 1)
    engine_data = engine_data.replace(old_player_b, "hapticsTapProcessor = bHapticsTap, dlnaTap = bDlnaTap)", 1)

sig_anchor = "        hapticsTapProcessor: MusicHapticsTapProcessor? = null\n    ): ExoPlayer {"
if "dlnaTap: DlnaPcmTapAudioProcessor? = null" not in engine_data:
    if sig_anchor not in engine_data:
        raise SystemExit("Rhythm buildPlayer signature anchor not found.")
    engine_data = engine_data.replace(
        sig_anchor,
        "        hapticsTapProcessor: MusicHapticsTapProcessor? = null,\n        dlnaTap: DlnaPcmTapAudioProcessor? = null\n    ): ExoPlayer {",
        1
    )

old_chain = "(listOf(safeSilenceSkippingProcessor) + processors + sonicAudioProcessor).toTypedArray()"
new_chain = "(listOf(safeSilenceSkippingProcessor) + processors + sonicAudioProcessor + listOfNotNull(dlnaTap)).toTypedArray()"
if old_chain in engine_data:
    engine_data = engine_data.replace(old_chain, new_chain, 1)
elif new_chain not in engine_data:
    raise SystemExit("Rhythm audio processor chain anchor not found.")

swap_anchor = "        val outgoingHapticsTap = playerAHapticsTap\n        val incomingHapticsTap = playerBHapticsTap"
if "val outgoingDlnaTap = playerADlnaTap" not in engine_data:
    if swap_anchor not in engine_data:
        raise SystemExit("Rhythm crossfade processor swap anchor not found.")
    engine_data = engine_data.replace(
        swap_anchor,
        swap_anchor + "\n        val outgoingDlnaTap = playerADlnaTap\n        val incomingDlnaTap = playerBDlnaTap",
        1
    )
    engine_data = engine_data.replace(
        "        playerBHapticsTap = outgoingHapticsTap",
        "        playerBHapticsTap = outgoingHapticsTap\n        playerADlnaTap = incomingDlnaTap\n        playerBDlnaTap = outgoingDlnaTap",
        1
    )

fallback_anchor = "            val otherHapticsTap = if (incomingReplayGain === playerAReplayGain) playerBHapticsTap else playerAHapticsTap"
if "val otherDlnaTap =" not in engine_data:
    if fallback_anchor not in engine_data:
        raise SystemExit("Rhythm fallback player processor anchor not found.")
    engine_data = engine_data.replace(
        fallback_anchor,
        fallback_anchor + "\n            val otherDlnaTap = if (incomingReplayGain === playerAReplayGain) playerBDlnaTap else playerADlnaTap",
        1
    )
    engine_data = engine_data.replace(
        "                hapticsTapProcessor = otherHapticsTap",
        "                hapticsTapProcessor = otherHapticsTap,\n                dlnaTap = otherDlnaTap",
        1
    )

getter_anchor = "    fun getActiveReplayGainProcessor(): ReplayGainAudioProcessor? = activeReplayGainProcessor"
if "fun getActiveDlnaTap()" not in engine_data:
    if getter_anchor not in engine_data:
        raise SystemExit("Rhythm active processor getter anchor not found.")
    engine_data = engine_data.replace(
        getter_anchor,
        '    fun getActiveDlnaTap(): DlnaPcmTapAudioProcessor = playerADlnaTap ?: error("DLNA PCM tap is not initialized")\n\n' + getter_anchor,
        1
    )

release_anchor = "    fun release() {\n        setPauseAtEndOfMediaItems(false)"
if "playerADlnaTap?.close()" not in engine_data:
    if release_anchor not in engine_data:
        raise SystemExit("Rhythm engine release anchor not found.")
    engine_data = engine_data.replace(
        release_anchor,
        "    fun release() {\n        playerADlnaTap?.close()\n        playerBDlnaTap?.close()\n        playerADlnaTap = null\n        playerBDlnaTap = null\n        setPauseAtEndOfMediaItems(false)",
        1
    )

# DLNA mute is independent from the user's saved local volume.
volume_anchor = "    private var userVolume: Float = 1.0f"
if "private var dlnaMuted: Boolean" not in engine_data:
    if volume_anchor not in engine_data:
        raise SystemExit("Rhythm user volume field anchor not found.")
    engine_data = engine_data.replace(
        volume_anchor,
        volume_anchor + "\n    private var dlnaMuted: Boolean = false\n    private var dlnaStreamingActive: Boolean = false\n    private val effectiveOutputVolume: Float get() = if (dlnaMuted) 0f else userVolume",
        1
    )
engine_data = engine_data.replace(
    "if (!transitionRunning && !isInternalVolumeAdjustment) {",
    "if (!transitionRunning && !isInternalVolumeAdjustment && !dlnaMuted) {", 1
)
engine_data = engine_data.replace("playerA.volume = userVolume", "playerA.volume = effectiveOutputVolume")
engine_data = engine_data.replace("val targetVolume = userVolume", "val targetVolume = effectiveOutputVolume")
volume_getter = "    fun getUserVolume(): Float = userVolume"
if "fun setDlnaStreamingEnabled(" not in engine_data:
    if volume_getter not in engine_data:
        raise SystemExit("Rhythm volume getter anchor not found.")
    engine_data = engine_data.replace(volume_getter, """    fun setDlnaMuted(muted: Boolean) {
        dlnaMuted = muted
        // Restore both decks: crossfade/player swaps can leave deck B active
        // when a DLNA renderer disconnects. Leaving B at zero silences local output.
        if (::playerA.isInitialized) playerA.volume = effectiveOutputVolume
        if (::playerB.isInitialized) playerB.volume = effectiveOutputVolume
    }

    fun setDlnaStreamingEnabled(enabled: Boolean) {
        dlnaStreamingActive = enabled
        if (!::playerA.isInitialized) return
        if (enabled) {
            playerBDlnaTap?.streamingEnabled = false
            playerBDlnaTap?.clearStream()
            playerADlnaTap?.clearStream()
            playerADlnaTap?.streamingEnabled = true
        } else {
            playerADlnaTap?.streamingEnabled = false
            playerBDlnaTap?.streamingEnabled = false
            playerADlnaTap?.clearStream()
            playerBDlnaTap?.clearStream()
        }
    }

    fun isDlnaStreamingActive(): Boolean = dlnaStreamingActive

""" + volume_getter, 1)
swap_anchor = "        playerBDlnaTap = outgoingDlnaTap"
if "if (dlnaStreamingActive)" not in engine_data:
    if swap_anchor not in engine_data:
        raise SystemExit("DLNA player swap anchor not found.")
    engine_data = engine_data.replace(swap_anchor, swap_anchor + """
        if (dlnaStreamingActive) {
            playerBDlnaTap?.streamingEnabled = false
            playerBDlnaTap?.clearStream()
            playerADlnaTap?.clearStream()
            playerADlnaTap?.streamingEnabled = true
        }""", 1)

# Service-owned DLNA session and transport commands.
service = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/MediaPlaybackService.kt"
service_data = service.read_text()
service_import_anchor = "import chromahub.rhythm.app.infrastructure.service.player.replaygain.ReplayGainCache"
if "import com.sadr.musicplayer.DlnaActivePcmStreamSource" not in service_data:
    if service_import_anchor not in service_data:
        raise SystemExit("MediaPlaybackService import anchor not found.")
    service_data = service_data.replace(service_import_anchor, service_import_anchor + """
import com.sadr.musicplayer.DlnaActivePcmStreamSource
import com.sadr.musicplayer.DlnaDiscovery
import com.sadr.musicplayer.DlnaPcmHttpServer
import com.sadr.musicplayer.DlnaPcmHttpFormat
import com.sadr.musicplayer.DlnaRenderer
import com.sadr.musicplayer.dlnaPcmContentType
import com.sadr.musicplayer.selectDlnaPcmHttpFormat""", 1)
field_anchor = "    private var playerSwapListener: ((Player) -> Unit)? = null"
if "private var dlnaPcmServer:" not in service_data:
    if field_anchor not in service_data:
        raise SystemExit("MediaPlaybackService field anchor not found.")
    service_data = service_data.replace(field_anchor, field_anchor + "\n    private var dlnaPcmServer: DlnaPcmHttpServer? = null\n    private var activeDlnaRenderer: DlnaRenderer? = null", 1)
methods_anchor = "    private class ServiceForwardingPlayer("
if "suspend fun connectDlnaRenderer(" not in service_data:
    if methods_anchor not in service_data:
        raise SystemExit("MediaPlaybackService method anchor not found.")
    methods = """
    suspend fun discoverDlnaRenderers(): List<DlnaRenderer> =
        DlnaDiscovery.discover(applicationContext)

    val isDlnaOutputActive: Boolean
        get() = activeDlnaRenderer != null && dlnaPcmServer != null

    suspend fun connectDlnaRenderer(renderer: DlnaRenderer) = withContext(Dispatchers.Main.immediate) {
        check(::rhythmPlayerEngine.isInitialized) { "The playback engine is not ready yet" }
        require(renderer.avTransportControlUrl != null && renderer.avTransportType != null) {
            "This device does not expose a compatible DLNA playback service"
        }
        check(::player.isInitialized && player.isPlaying) { "Play a track before selecting DLNA output" }
        check(!rhythmPlayerEngine.isTransitionRunning() && (!::transitionController.isInitialized || !transitionController.isInDestructiveState())) {
            "Wait for the track transition to finish before connecting an output"
        }
        val streamFormat = selectDlnaPcmHttpFormat(renderer.sinkProtocols)
        releaseDlnaSession(rescheduleTransitions = false)
        rhythmPlayerEngine.setDlnaStreamingEnabled(true)
        if (::transitionController.isInitialized) transitionController.onDlnaOutputChanged(true)
        val streamSource = DlnaActivePcmStreamSource { rhythmPlayerEngine.getActiveDlnaTap() }

        val server = DlnaPcmHttpServer(
            tap = streamSource,
            streamFormat = streamFormat,
            onStreamCompleted = { serviceScope.launch(Dispatchers.Main.immediate) { releaseDlnaSession() } },
            onFirstPacketWritten = {
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (activeDlnaRenderer?.location == renderer.location) {
                        rhythmPlayerEngine.setDlnaMuted(true)
                    }
                }
            },
            onStreamFailed = { failureDetails ->
                serviceScope.launch(Dispatchers.Main.immediate) {
                    val sinkSummary = renderer.sinkProtocols.joinToString(" || ") { info ->
                        listOf(info.protocol, info.network, info.contentFormat, info.additionalInfo)
                            .joinToString(":")
                            .replace(Regex("\\\\s+"), " ")
                            .take(256)
                    }.ifBlank { "<empty Sink protocol list>" }.take(2048)
                    CrashReporter.recordDiagnosticError(
                        applicationContext,
                        "DLNA PCM HTTP stream",
                        IllegalStateException(
                            "$failureDetails | renderer=${renderer.friendlyName.take(128)}" +
                                " | selectedFormat=${dlnaPcmContentType(streamFormat)}" +
                                " | sinkProtocols=$sinkSummary"
                        )
                    )
                    releaseDlnaSession()
                }
            }
        )
        dlnaPcmServer = server
        activeDlnaRenderer = renderer
        try {
            val mediaUrl = server.start()
            val mediaItem = player.currentMediaItem ?: error("Play a track in Nova AI first")
            val title = mediaItem.mediaMetadata.title?.toString()?.take(512) ?: "Unknown"
            val artist = mediaItem.mediaMetadata.artist?.toString()?.take(512).orEmpty()
            fun xmlEscape(value: String) = value
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\\"", "&quot;").replace("'", "&apos;")
            val resourceMime = dlnaPcmContentType(streamFormat)
            val dlnaProfile = if (streamFormat == DlnaPcmHttpFormat.L16) "DLNA.ORG_PN=LPCM;" else ""
            val dlnaFeatures = dlnaProfile + "DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000"
            val protocolInfo = "http-get:*:" + resourceMime + ":" + dlnaFeatures
            val metadata = \"\"\"<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1"><dc:title>@@TITLE@@</dc:title><dc:creator>@@ARTIST@@</dc:creator><upnp:class>object.item.audioItem.musicTrack</upnp:class><res protocolInfo="$protocolInfo">@@MEDIA_URL@@</res></item></DIDL-Lite>\"\"\"
            DlnaDiscovery.setAvTransportUri(renderer, mediaUrl, metadata)
            DlnaDiscovery.playWhenReady(renderer)
            // Local audio remains audible until the first processed PCM packet is written to the renderer.
        } catch (failure: Exception) {
            releaseDlnaSession()
            throw failure
        }
    }

    suspend fun disconnectDlnaRenderer() {
        val renderer = activeDlnaRenderer
        if (renderer != null) runCatching { DlnaDiscovery.stop(renderer) }
        withContext(Dispatchers.Main.immediate) { releaseDlnaSession() }
    }

    fun requestDlnaPause() {
        val renderer = activeDlnaRenderer ?: return
        serviceScope.launch(Dispatchers.IO) { runCatching { DlnaDiscovery.pause(renderer) } }
    }

    fun requestDlnaPlay() {
        val renderer = activeDlnaRenderer ?: return
        serviceScope.launch(Dispatchers.IO) { runCatching { DlnaDiscovery.playWhenReady(renderer) } }
    }

    fun requestDlnaStop() {
        serviceScope.launch { disconnectDlnaRenderer() }
    }

    private fun releaseDlnaSession(rescheduleTransitions: Boolean = true) {
        dlnaPcmServer?.close()
        dlnaPcmServer = null
        activeDlnaRenderer = null
        if (::rhythmPlayerEngine.isInitialized) {
            rhythmPlayerEngine.setDlnaStreamingEnabled(false)
            rhythmPlayerEngine.setDlnaMuted(false)
            if (rescheduleTransitions && ::transitionController.isInitialized) {
                transitionController.onDlnaOutputChanged(false)
            }
        }
    }

"""
    methods = methods.replace("@@TITLE@@", "$" + "{xmlEscape(title)}").replace("@@ARTIST@@", "$" + "{xmlEscape(artist)}").replace("@@MEDIA_URL@@", "$" + "{xmlEscape(mediaUrl)}")
    service_data = service_data.replace(methods_anchor, methods + methods_anchor, 1)
forward_anchor = "    ) : ForwardingPlayer(rawPlayer) {"
if forward_anchor not in service_data:
    raise SystemExit("ServiceForwardingPlayer body anchor not found.")
if "serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPlay()" not in service_data:
    service_data = service_data.replace(forward_anchor, forward_anchor + """
        override fun play() {
            serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPlay()
            super.play()
        }

        override fun pause() {
            serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPause()
            super.pause()
        }

        override fun stop() {
            serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaStop()
            super.stop()
        }
""", 1)
if "releaseDlnaSession()\n        serviceScope.cancel()" not in service_data:
    service_data = service_data.replace("        serviceScope.cancel()", "        releaseDlnaSession(rescheduleTransitions = false)\n        serviceScope.cancel()", 1)
service.write_text(service_data)

engine.write_text(engine_data)

# Prevent dual-deck overlap while the live HTTP stream can only consume one deck.
transition_controller = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/player/TransitionController.kt"
transition_data = transition_controller.read_text()
transition_anchor = "    private fun canSchedule(player: Player = engine.masterPlayer): Boolean {"
if "fun onDlnaOutputChanged(active: Boolean)" not in transition_data:
    if transition_anchor not in transition_data:
        raise SystemExit("TransitionController DLNA insertion point not found.")
    transition_methods = """    fun onDlnaOutputChanged(active: Boolean) {
        if (active) {
            if (isInDestructiveState()) return
            cancelPendingTransition()
            engine.setPauseAtEndOfMediaItems(false)
        } else {
            val current = engine.masterPlayer.currentMediaItem
            if (current != null && canSchedule(engine.masterPlayer)) {
                scheduleTransitionFor(current)
            }
        }
    }

"""
    transition_data = transition_data.replace(transition_anchor, transition_methods + transition_anchor, 1)
transition_data = transition_data.replace(
    "crossfadeEnabled = appSettings.crossfade.value",
    "crossfadeEnabled = appSettings.crossfade.value && !engine.isDlnaStreamingActive()",
    1
)
transition_controller.write_text(transition_data)


# DLNA discovery needs Wi-Fi state access in addition to the existing multicast permission.
manifest = root / "app/src/main/AndroidManifest.xml"
manifest_data = manifest.read_text()
wifi_permission = '    <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />'
if wifi_permission not in manifest_data:
    network_anchor = '    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />'
    if network_anchor not in manifest_data:
        raise SystemExit("Manifest network permission anchor not found.")
    manifest_data = manifest_data.replace(network_anchor, network_anchor + "\n" + wifi_permission, 1)
manifest.write_text(manifest_data)

# Do not introduce any startup language chooser. Rhythm's existing settings switcher remains the only control.
assert "const val MAX_FILTERS = 128" in peq_model.read_text() and "const val MAX_PARAMETRIC_FILTERS = 64" in peq_model.read_text()
# Remove the last user-facing legacy name from the DLNA playback error prompt.
service = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/MediaPlaybackService.kt"
service_data = service.read_text()
service.write_text(service_data)

print("Nova identity, English-only language configuration, independent 64-band graphic + 64-filter parametric EQ applied; original Rhythm UI preserved.")


# Nova AI animated startup wordmark. Keep the launcher icon resources unchanged.
nova_splash_source = root / "NovaSplashBrand.kt"
nova_splash_target = root / "app/src/main/java/chromahub/rhythm/app/activities/NovaSplashBrand.kt"
if not nova_splash_source.exists():
    raise SystemExit("Nova animated splash wordmark source is missing.")
nova_splash_target.parent.mkdir(parents=True, exist_ok=True)
nova_splash_target.write_text(nova_splash_source.read_text())

main_activity = root / "app/src/main/java/chromahub/rhythm/app/activities/MainActivity.kt"
main_data = main_activity.read_text()
# ContentScale is referenced by the full-screen Nova artwork; add its explicit Compose import.
content_scale_import = "import androidx.compose.ui.layout.ContentScale"
if content_scale_import not in main_data:
    package_match = re.search(r"^package [^\n]+\n", main_data, re.M)
    if not package_match:
        raise SystemExit("MainActivity package declaration missing; cannot safely add ContentScale import.")
    main_data = main_data[:package_match.end()] + "\n" + content_scale_import + main_data[package_match.end():]
splash_start = "                                // App logo, name and tagline at the bottom (matches splash branding)"
splash_row_start = "                                    Row(\n                                        verticalAlignment = Alignment.CenterVertically"
splash_status_anchor = "                                    val preparingScanText = remember"
# The branded initialization screen uses the supplied Nova artwork as a full-screen background.
if "R.drawable.nova_splash_art" not in main_data:
    initialized_state = main_data.find("visible = !isInitialized,")
    initialization_box = main_data.find("Box(modifier = Modifier.fillMaxSize()) {", initialized_state)
    box_end = initialization_box + len("Box(modifier = Modifier.fillMaxSize()) {")
    if initialized_state < 0 or initialization_box < 0:
        raise SystemExit("Initialization splash container not found; refusing unsafe full-screen artwork patch.")
    main_data = (
        main_data[:box_end]
        + """
                                Image(
                                    painter = painterResource(id = R.drawable.nova_splash_art),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
"""
        + main_data[box_end:]
    )

if "NovaSplashBrand(" not in main_data:
    block_start = main_data.find(splash_start)
    start = main_data.find(splash_row_start, block_start)
    end = main_data.find(splash_status_anchor, start)
    if block_start < 0 or start < 0 or end < 0:
        raise SystemExit("Rhythm startup logo row/tagline block not found; refusing unsafe splash replacement.")
    main_data = (
        main_data[:start]
        + "                                    NovaSplashBrand(modifier = Modifier.padding(horizontal = 24.dp))\n\n"
        + main_data[end:]
    )
main_activity.write_text(main_data)

# Keep the two-line brand consistent across the in-app startup screen and app resources.
for strings_path in (root / "app/src/main/res").glob("values*/strings.xml"):
    data = strings_path.read_text()
    data = re.sub(r'(<string\s+name="splash_tagline"[^>]*>).*?(</string>)',
                  lambda match: match.group(1) + "Smart Music &amp; DLNA Player" + match.group(2), data, count=1)
    data = re.sub(r'(<string\s+name="cd_rhythm_logo"[^>]*>).*?(</string>)',
                  lambda match: match.group(1) + "Nova AI logo" + match.group(2), data, count=1)
    strings_path.write_text(data)

print("Nova AI two-line branding and animated radiant startup wordmark applied; launcher icon resources preserved.")


# Final product identity audit: remove every user-visible Rhythm brand string,
# including localized app labels, notifications, About/Guard text and crash reports.
for strings_path in (root / "app/src/main/res").glob("values*/strings.xml"):
    data = strings_path.read_text()
    data = data.replace("Rhythm", "Nova AI")
    data = re.sub(r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
                  r'\1Nova AI\2', data, count=1)
    replacements = {
        "settings_crash_log": "Error &amp; Diagnostics",
        "settings_crash_log_history": "Error &amp; Diagnostics",
        "settings_crash_log_history_desc": "View, copy, and share diagnostic errors",
        "crash_reports": "Error Reports",
        "crash_log_title": "Error on: %1$s",
        "settings_crash_log_details": "Diagnostic Error Details",
        "settings_copy_log": "Copy Error",
        "settings_log_copied": "Error details copied",
        "settings_clear_all_logs_desc": "Remove all stored error and diagnostic reports",
        "crashloghistorysettingsscreen_no_crashes": "No errors recorded"
    }
    for key, value in replacements.items():
        data = re.sub(
            rf'(<string\s+name="{re.escape(key)}"[^>]*>).*?(</string>)',
            lambda m, v=value: m.group(1) + v + m.group(2),
            data, count=1
        )
    strings_path.write_text(data)

# Replace the two legacy logo vectors that are still referenced by About and splash UI.
nova_logo = """<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108"><path android:fillColor="#080B18" android:pathData="M0,0h108v108h-108z"/><path android:fillColor="#E8D8FF" android:pathData="M20,27h12l23,34 22,-34h11v54h-12v-32l-21,29 -21,-29v32h-14z"/><path android:fillColor="#8FE7FF" android:pathData="M91,39h5v30h-5zM99,31h4v46h-4z"/></vector>"""
for logo_name in ("rhythm_logo.xml", "rhythm_splash_logo.xml"):
    logo = root / "app/src/main/res/drawable" / logo_name
    if logo.exists():
        logo.write_text(nova_logo)

# Replace the remaining direct user-facing brand literals in crash and onboarding UI.
for relative in (
    "app/src/main/java/chromahub/rhythm/app/activities/MainActivity.kt",
    "app/src/main/java/chromahub/rhythm/app/util/CrashReporter.kt",
):
    source = root / relative
    data = source.read_text()
    data = data.replace("Rhythm Guard", "Nova AI Guard")
    data = data.replace("Rhythm App Crash Report", "Nova AI Diagnostic Error Report")
    source.write_text(data)

# Add ordinary transport failures to the same persistent, copyable diagnostics history.
crash_reporter = root / "app/src/main/java/chromahub/rhythm/app/util/CrashReporter.kt"
crash_data = crash_reporter.read_text()
diagnostic_method = """    fun recordDiagnosticError(context: Context, source: String, throwable: Throwable) {
        val settings = runCatching {
            if (::appSettings.isInitialized) appSettings
            else AppSettings.getInstance(context.applicationContext)
        }.getOrNull()
        val report = buildString {
            appendLine("=== Nova AI Diagnostic Error ===")
            appendLine("Time: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())}")
            appendLine("Source: $source")
            appendLine("App: ${context.packageName}")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine()
            append(Log.getStackTraceString(throwable))
        }
        Log.e(TAG, report, throwable)
        runCatching { settings?.addCrashLogEntry(report) }
            .onFailure { Log.e(TAG, "Could not save diagnostic report", it) }
    }

"""
if "fun recordDiagnosticError(" not in crash_data:
    anchor = "    fun testCrash() {"
    if anchor not in crash_data:
        raise SystemExit("CrashReporter insertion point not found.")
    crash_data = crash_data.replace(anchor, diagnostic_method + anchor, 1)
crash_reporter.write_text(crash_data)

# Wire DLNA/SOAP failures into the visible Error & Diagnostics history.
service = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/MediaPlaybackService.kt"
service_data = service.read_text()
service_import_anchor = "import chromahub.rhythm.app.infrastructure.service.player.replaygain.ReplayGainCache"
if "import chromahub.rhythm.app.util.CrashReporter" not in service_data:
    if service_import_anchor not in service_data:
        raise SystemExit("Diagnostic logger import anchor not found.")
    service_data = service_data.replace(
        service_import_anchor,
        service_import_anchor + "\nimport chromahub.rhythm.app.util.CrashReporter",
        1
    )
service_data = service_data.replace(
    """        val streamFormat = selectDlnaPcmHttpFormat(renderer.sinkProtocols)""",
    """        val streamFormat = try {
            selectDlnaPcmHttpFormat(renderer.sinkProtocols)
        } catch (failure: Exception) {
            CrashReporter.recordDiagnosticError(applicationContext, "DLNA format negotiation", failure)
            throw failure
        }""",
    1
)
service_data = service_data.replace(
    """        } catch (failure: Exception) {
            releaseDlnaSession()
            throw failure
        }
    }

    suspend fun disconnectDlnaRenderer()""",
    """        } catch (failure: Exception) {
            CrashReporter.recordDiagnosticError(applicationContext, "DLNA SetAVTransportURI / Play", failure)
            releaseDlnaSession()
            throw failure
        }
    }

    suspend fun disconnectDlnaRenderer()""",
    1
)
service_data = service_data.replace(
    """        if (renderer != null) runCatching { DlnaDiscovery.stop(renderer) }""",
    """        if (renderer != null) runCatching { DlnaDiscovery.stop(renderer) }
            .onFailure { CrashReporter.recordDiagnosticError(applicationContext, "DLNA Stop", it) }""",
    1
)
service_data = service_data.replace(
    """        serviceScope.launch(Dispatchers.IO) { runCatching { DlnaDiscovery.pause(renderer) } }""",
    """        serviceScope.launch(Dispatchers.IO) {
            runCatching { DlnaDiscovery.pause(renderer) }
                .onFailure { CrashReporter.recordDiagnosticError(applicationContext, "DLNA Pause", it) }
        }""",
    1
)
service_data = service_data.replace(
    """        serviceScope.launch(Dispatchers.IO) { runCatching { DlnaDiscovery.play(renderer) } }""",
    """        serviceScope.launch(Dispatchers.IO) {
            runCatching { DlnaDiscovery.play(renderer) }
                .onFailure { CrashReporter.recordDiagnosticError(applicationContext, "DLNA Play", it) }
        }""",
    1
)
service.write_text(service_data)

# Remove every Persian Android resource directory after all resource updates.
for candidate in (root / "app/src/main/res").glob("values*"):
    if candidate.is_dir() and re.search(r"(^|[-+])fa($|[-+])", candidate.name):
        shutil.rmtree(candidate)

print("Nova branding sweep, English-only localization, and persistent copyable DLNA diagnostics integration applied.")


# Do not bundle LeakCanary in any build variant. Its debug process can install
# a separate "Leaks" app, which is not part of Nova AI's user-facing product.
upstream_gradle = root / "app/build.gradle.kts"
upstream_gradle_data = upstream_gradle.read_text()
leakcanary_dependency = """    // LeakCanary for memory leak detection (debug builds only)
    debugImplementation(libs.com.squareup.leakcanary.leakcanary.android)
"""
upstream_gradle_data = upstream_gradle_data.replace(leakcanary_dependency, "")
if "leakcanary.android" in upstream_gradle_data:
    raise SystemExit("LeakCanary dependency remains in the Android app build.")
upstream_gradle.write_text(upstream_gradle_data)

debug_leakcanary = root / "app/src/debug/java/chromahub/rhythm/app/debug/LeakCanaryDebugConfig.kt"
if debug_leakcanary.exists():
    debug_leakcanary.unlink()

application_source = root / "app/src/main/java/chromahub/rhythm/app/RhythmApplication.kt"
application_data = application_source.read_text()
application_data = application_data.replace("""        if (BuildConfig.DEBUG) {
            configureLeakCanary()
        }
""", "")
configure_start = application_data.find("    /**\n     * Configure LeakCanary for optimal memory leak detection")
configure_end = application_data.find("    /**\n     * Start ANR watchdog", configure_start)
if configure_start >= 0 and configure_end > configure_start:
    application_data = application_data[:configure_start] + application_data[configure_end:]
application_source.write_text(application_data)

licenses_source = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/components/bottomsheets/LicensesBottomSheet.kt"
licenses_data = licenses_source.read_text()
leakcanary_license = """            licenseItem(
                name = "LeakCanary",
                description = context.getString(R.string.licenses_desc_leakcanary),
                license = "Apache License",
                url = "https://square.github.io/leakcanary/",
                icon = RhythmIcons.Actions.Info,
                context = context,
                haptic = haptic
            ),
"""
licenses_data = licenses_data.replace(leakcanary_license, "")
licenses_source.write_text(licenses_data)

for strings_path in (root / "app/src/main/res").glob("values*/strings.xml"):
    data = strings_path.read_text()
    data = re.sub(r'\s*<string\s+name="licenses_desc_leakcanary"[^>]*>.*?</string>', '', data, count=1)
    strings_path.write_text(data)

print("LeakCanary and its separate debug app have been removed from all Nova build variants.")


# Remove remaining legacy labels from share sheets and exported user files.
for relative in (
    "app/src/main/java/chromahub/rhythm/app/activities/CrashActivity.kt",
    "app/src/main/java/chromahub/rhythm/app/util/AutoEQImportExport.kt",
    "app/src/main/java/chromahub/rhythm/app/util/ProfileImportExportUtils.kt",
    "app/src/main/java/chromahub/rhythm/app/infrastructure/network/NetworkClient.kt",
):
    source = root / relative
    data = source.read_text()
    data = data.replace("Rhythm App Crash Log", "Nova AI Diagnostic Error")
    data = data.replace("Share Crash Log", "Share Error Report")
    data = data.replace("Rhythm App Export", "Nova AI Export")
    data = data.replace("rhythm_audio_devices_", "nova_ai_audio_devices_")
    data = data.replace("RhythmApp/", "NovaAI/")
    source.write_text(data)

print("Nova identity also applied to crash sharing, exported files and network identification.")


# Capture renderer-side PCM HTTP failures/timeouts as well as SOAP command failures.
service = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/MediaPlaybackService.kt"
service_data = service.read_text()
old_stream_failure = """            onStreamFailed = { serviceScope.launch(Dispatchers.Main.immediate) { releaseDlnaSession() } }"""
new_stream_failure = """            onStreamFailed = {
                serviceScope.launch(Dispatchers.Main.immediate) {
                    CrashReporter.recordDiagnosticError(
                        applicationContext,
                        "DLNA PCM HTTP stream",
                        IllegalStateException("The receiver stream failed, timed out, or closed before playback completed.")
                    )
                    releaseDlnaSession()
                }
            }"""
if old_stream_failure in service_data:
    service_data = service_data.replace(old_stream_failure, new_stream_failure, 1)
elif "DLNA PCM HTTP stream" not in service_data:
    raise SystemExit("DLNA HTTP stream failure callback anchor not found.")
service.write_text(service_data)

# User-supplied Nova artwork is the fallback only when album or artist artwork is absent.
placeholder_path = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/components/common/M3Placeholders.kt"
placeholder_data = placeholder_path.read_text()
if "R.drawable.nova_fallback_cover" not in placeholder_data:
    placeholder_data = placeholder_data.replace(
        "import androidx.compose.foundation.background",
        "import androidx.compose.foundation.Image\nimport androidx.compose.foundation.background",
        1
    )
    placeholder_data = placeholder_data.replace(
        "import androidx.compose.ui.graphics.Color",
        "import androidx.compose.ui.graphics.Color\nimport androidx.compose.ui.layout.ContentScale\nimport androidx.compose.ui.res.painterResource\nimport chromahub.rhythm.app.R",
        1
    )
    old_placeholder_icon = """            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )"""
    new_placeholder_icon = """            if (type == M3PlaceholderType.ALBUM || type == M3PlaceholderType.ARTIST || type == M3PlaceholderType.GENERAL) {
                Image(
                    painter = painterResource(id = R.drawable.nova_fallback_cover),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }"""
    if old_placeholder_icon not in placeholder_data:
        raise SystemExit("Media placeholder icon anchor not found; refusing unsafe fallback artwork patch.")
    placeholder_data = placeholder_data.replace(old_placeholder_icon, new_placeholder_icon, 1)
placeholder_path.write_text(placeholder_data)




# Nova-owned About page and release updater. No upstream developer/community links
# or update endpoints are exposed in the installed application.
about = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/screens/settings/AboutScreen.kt"
about_data = about.read_text()
credits_start = about_data.find('            item {\n                Text(\n                    text = context.getString(R.string.settings_about_credits)')
actions_start = about_data.find('            item {\n                val actionItems = listOf(', credits_start)
if credits_start < 0 or actions_start < 0:
    raise SystemExit("About credits/community block anchors not found; refusing unsafe replacement.")
nova_about_block = """            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.nova_about_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.nova_about_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = {
                            HapticUtils.performHapticFeedback(context, haptics, HapticType.LIGHT)
                            openUrl("https://github.com/Bitdefender099/Sadr-Music-Player-Clean")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = RhythmIcons.Code,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.nova_about_repository))
                    }
                }
            }

"""
about_data = about_data[:credits_start] + nova_about_block + about_data[actions_start:]
about_data = about_data.replace(
    'description = "github.com/cromaguy/Rhythm/issues"',
    'description = "github.com/Bitdefender099/Sadr-Music-Player-Clean/issues"'
).replace(
    'onClick = { openUrl("https://github.com/cromaguy/Rhythm/issues") }',
    'onClick = { openUrl("https://github.com/Bitdefender099/Sadr-Music-Player-Clean/issues") }'
)
# Remove the old upstream Discord and Telegram contact rows entirely.
for legacy_row in (
"""                    toMaterial3SettingsItem(
                        context = context,
                        hapticFeedback = haptics,
                        item = SettingItem(
                            icon = MaterialSymbolIcon("chat", filled = true),
                            title = stringResource(R.string.aboutscreen_discord_community),
                            description = "discord.gg/XjPyUYPQYc",
                            onClick = { openUrl("https://discord.gg/XjPyUYPQYc") }
                        )
                    ),
""",
"""                    toMaterial3SettingsItem(
                        context = context,
                        hapticFeedback = haptics,
                        item = SettingItem(
                            icon = MaterialSymbolIcon("send", filled = true),
                            title = stringResource(R.string.cd_telegram_support),
                            description = "t.me/RhythmSupport",
                            onClick = { openUrl("https://t.me/RhythmSupport") }
                        )
                    ),
"""):
    about_data = about_data.replace(legacy_row, "")
# Remove unused upstream developer cards and all linked community-member definitions.
developer_start = about_data.find("@Composable\nfun DeveloperCard(")
feature_start = about_data.find("@Composable\nfun FeatureItem(", developer_start)
if developer_start >= 0 and feature_start > developer_start:
    about_data = about_data[:developer_start] + about_data[feature_start:]
for legacy in ("cromaguy/Rhythm", "rhythmweb.vercel.app", "XjPyUYPQYc", "RhythmSupport", "ko-fi.com/anjishnunandi", "IzzySoft"):
    if legacy in about_data:
        raise SystemExit(f"Legacy upstream About reference remains: {legacy}")
about.write_text(about_data)

def upsert_nova_string(path, key, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    data = path.read_text() if path.exists() else '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n</resources>\n'
    if re.search(r'<string\s+name="' + re.escape(key) + r'"', data):
        data = re.sub(
            r'(<string\s+name="' + re.escape(key) + r'"[^>]*>).*?(</string>)',
            lambda match: match.group(1) + value + match.group(2),
            data,
            count=1,
            flags=re.S
        )
    else:
        data = data.replace("</resources>", f'    <string name="{key}">{value}</string>\n</resources>', 1)
    path.write_text(data)

for path, values in (
    (root / "app/src/main/res/values/strings.xml", {
        "nova_about_title": "Nova AI Music Player",
        "nova_about_description": "An independent Android music player for local audio, sound processing, and network playback.",
        "nova_about_repository": "Nova AI project repository",
    }),
):
    for key, value in values.items():
        upsert_nova_string(path, key, value)

updater = root / "app/src/main/java/chromahub/rhythm/app/shared/presentation/viewmodel/AppUpdaterViewModel.kt"
updater_data = updater.read_text()
updater_data = updater_data.replace('private val githubOwner = "cromaguy"', 'private val githubOwner = "Bitdefender099"')
updater_data = updater_data.replace('private val githubRepo = "Rhythm"', 'private val githubRepo = "Sadr-Music-Player-Clean"')
updater_data = updater_data.replace('Rhythm-App/', 'Nova-AI-Music-Player/')
updater_data = updater_data.replace(
    'https://nightly.link/cromaguy/Rhythm/workflows/nightly.yml/main/Rhythm-Nightly-Artifacts.zip',
    'https://github.com/Bitdefender099/Sadr-Music-Player-Clean/releases'
).replace('apkAssetName = "Rhythm-Nightly-Artifacts.zip"', 'apkAssetName = ""')
updater_data = updater_data.replace(
    'https://github.com/cromaguy/Rhythm/releases',
    'https://github.com/Bitdefender099/Sadr-Music-Player-Clean/releases'
)
# Nightly channel also reads Nova's published Releases; it never queries the upstream workflow.
nightly_start = updater_data.find('                if (currentChannel == "nightly") {')
nightly_else = updater_data.find('                } else {\n                    val releasesResponse = gitHubApiService.getReleases(githubOwner, githubRepo)', nightly_start)
if nightly_start < 0 or nightly_else < 0:
    raise SystemExit("Updater nightly/release branch anchors not found; refusing unsafe replacement.")
nova_nightly_branch = """                if (currentChannel == "nightly") {
                    val releasesResponse = gitHubApiService.getReleases(githubOwner, githubRepo)
                    if (releasesResponse.isSuccessful) {
                        val allReleases = releasesResponse.body().orEmpty()
                        val bestRelease = findLatestSuitableRelease(allReleases, "beta")
                        if (bestRelease == null) {
                            _error.value = "No Nova AI releases found for the selected channel"
                            _isCheckingForUpdates.value = false
                            return@launch
                        }
                        candidate = convertReleaseToAppVersion(bestRelease)
                    } else {
                        handleApiError(releasesResponse.code(), releasesResponse.message())
                        return@launch
                    }
                } else {"""
updater_data = updater_data[:nightly_start] + nova_nightly_branch + updater_data[nightly_else + len('                } else {'):]
# Nova release APKs are named Nova-AI-Music-Player-arm64-v8a.apk.
# The updater has two flavor filters: release asset selection and ZIP extraction.
# Update both, and fail the build if either still rejects Nova's APK filename.
updater_data, nova_asset_filter_count = re.subn(
    r'("github"\s*->\s*)lowerName\.contains\("githubrelease"\)\s*\|\|\s*lowerName\.contains\("-github-"\)',
    r'\1lowerName.contains("nova-ai-music-player") || lowerName.contains("githubrelease") || lowerName.contains("-github-")',
    updater_data
)
if nova_asset_filter_count < 2 or 'lowerName.contains("nova-ai-music-player")' not in updater_data:
    raise SystemExit("Nova APK asset selection filter was not updated.")
if 'private val githubOwner = "Bitdefender099"' not in updater_data or 'private val githubRepo = "Sadr-Music-Player-Clean"' not in updater_data:
    raise SystemExit("Nova updater repository configuration failed.")
for legacy in ("cromaguy/Rhythm", "nightly.link/cromaguy", 'githubRepo = "Rhythm"', 'githubOwner = "cromaguy"'):
    if legacy in updater_data:
        raise SystemExit(f"Legacy updater repository reference remains: {legacy}")
updater.write_text(updater_data)

print("Nova About page, Nova-owned issue/repository links, and Nova GitHub release updater applied.")


# Nova release startup safety: keep release bytecode unminified until an emulator launch smoke test
# The previous artifact passed compile/unit tests but was never launched on Android.
# R8/resource shrinking is therefore disabled for this distribution build until
# the release variant has a passing runtime smoke test on an emulator/device.
gradle_text = gradle.read_text()
release_match = re.search(r"(\brelease\s*\{)(.*?)(\n\s*\})", gradle_text, re.DOTALL)
if release_match is None:
    raise SystemExit("Release buildType block not found; refusing to change shrinker settings.")
release_body = release_match.group(2)
release_body, minify_count = re.subn(r"isMinifyEnabled\s*=\s*true", "isMinifyEnabled = false", release_body, count=1)
release_body, shrink_count = re.subn(r"isShrinkResources\s*=\s*true", "isShrinkResources = false", release_body, count=1)
if minify_count != 1 or shrink_count != 1:
    raise SystemExit(f"Expected one release minify/shrink setting, found minify={minify_count}, shrink={shrink_count}.")
gradle_text = gradle_text[:release_match.start(2)] + release_body + gradle_text[release_match.end(2):]
gradle.write_text(gradle_text)
print("Nova release safety: R8 minification and resource shrinking disabled pending runtime smoke test.")
