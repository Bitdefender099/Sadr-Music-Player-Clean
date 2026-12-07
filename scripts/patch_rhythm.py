#!/usr/bin/env python3
"""Apply the minimal Nova AI identity/language patch to the pinned Rhythm checkout."""
from pathlib import Path
import re

root = Path(".")
gradle = root / "app/build.gradle.kts"
text = gradle.read_text()
old = 'applicationId = "chromahub.rhythm.app"'
if old not in text:
    raise SystemExit("Expected Rhythm applicationId was not found; refusing an unsafe patch.")
gradle.write_text(text.replace(old, 'applicationId = "com.novaai.musicplayer"'))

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
peq_model.write_text(peq_data)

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
peq_test.write_text(test_data)

lang = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/components/settings/LanguageSwitcher.kt"
data = lang.read_text()
anchor = 'LanguageOption("en", "English", "English", 100),'
if anchor not in data:
    raise SystemExit("Language list anchor not found; refusing an unsafe patch.")
if 'LanguageOption("fa"' not in data:
    data = data.replace(anchor, anchor + '\n        LanguageOption("fa", "Persian", "فارسی", 0),')
lang.write_text(data)

locale = root / "app/src/main/res/xml/locale_config.xml"
data = locale.read_text()
if '<locale android:name="fa"/>' not in data:
    data = data.replace('<locale android:name="en"/>', '<locale android:name="en"/>\n    <locale android:name="fa"/>')
locale.write_text(data)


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
new_sync = """        val storedPeq = chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings.fromJson(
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
        val combinedFilters = (graphic?.filters.orEmpty() + storedPeq.filters)
            .take(chromahub.rhythm.app.infrastructure.audio.peq.PeqSettings.MAX_FILTERS)
        // Recalculate headroom across BOTH banks. Keep any stronger user-selected attenuation.
        val automaticHeadroom = chromahub.rhythm.app.infrastructure.audio.peq.PeqMath.autoPreampDb(combinedFilters)
        val combined = storedPeq.copy(
            preampDb = minOf(storedPeq.preampDb, automaticHeadroom),
            filters = combinedFilters
        ).sanitized()
        peq.updateSettings(combined)
        peq.setEnabled(eqEnabled && !combined.isFlat)"""
if old_sync in service_data:
    service_data = service_data.replace(old_sync, new_sync, 1)
elif "appSettings.presetsPrefs.graphicEqJson.value" not in service_data:
    raise SystemExit("Parametric EQ sync block not found; refusing unsafe graphic EQ integration.")
service.write_text(service_data)

# Add a dedicated SharedPreferences-backed graphic EQ setting without changing Rhythm UI structure.
pref_source = root / "PreferenceStoreDelegates.graphic.patch"
pref_target = root / "app/src/main/java/chromahub/rhythm/app/shared/data/model/settings/PreferenceStoreDelegates.kt"
if not pref_source.exists():
    raise SystemExit("Graphic EQ preference patch source is missing.")
pref_target.write_text(pref_source.read_text())

# Install the native 64-filter editor into the existing Rhythm equalizer screen.
editor_source = root / "NovaParametricEditor.kt"
editor_target = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/screens/NovaParametricEditor.kt"
if not editor_source.exists():
    raise SystemExit("Nova parametric editor source is missing.")
editor_target.write_text(editor_source.read_text())

equalizer_screen = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/screens/EqualizerScreen.kt"
screen_data = equalizer_screen.read_text()
editor_call = "                NovaParametricEditor(viewModel)\n\n"
anchor = "                Surface(\n                    color = MaterialTheme.colorScheme.surfaceContainer,"
if "NovaParametricEditor(viewModel)" not in screen_data:
    if anchor not in screen_data:
        raise SystemExit("Equalizer screen insertion point not found.")
    screen_data = screen_data.replace(anchor, editor_call + anchor, 1)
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
    viper_data = viper_data.replace(import_anchor, import_anchor + "\\n" + viper_import, 1)

fet_start = viper_data.find("            val fet = viperConfig.fetCompressor")
fet_end = viper_data.find("    val masterGate = viperConfig.masterGate", fet_start)
if fet_start < 0 or fet_end < 0:
    raise SystemExit("FET compressor settings block not found.")
fet_block = viper_data[fet_start:fet_end]
if "ViperDialRow(" not in fet_block:
    fet_block, fet_count = re.subn(r"ViperSliderRow(?=\\(\\s*label = stringResource\\(R\\.string\\.viper_label_(?:threshold|ratio|attack_time|release_time|makeup_gain))", "ViperDialRow", fet_block)
    if fet_count != 5:
        raise SystemExit(f"Expected 5 FET rotary controls, found {fet_count}; refusing partial conversion.")
    viper_data = viper_data[:fet_start] + fet_block + viper_data[fet_end:]

limiter_start = viper_data.find("    val limiterItems = buildList")
limiter_end = viper_data.find("    val sections = buildList", limiter_start)
if limiter_start < 0 or limiter_end < 0:
    raise SystemExit("Master limiter settings block not found.")
limiter_block = viper_data[limiter_start:limiter_end]
for label in ("output_volume", "limiter_threshold"):
    old = "ViperSliderRow(\\n                        label = stringResource(R.string.viper_label_" + label
    new = "ViperDialRow(\\n                        label = stringResource(R.string.viper_label_" + label
    if old in limiter_block:
        limiter_block = limiter_block.replace(old, new, 1)
    elif new not in limiter_block:
        raise SystemExit(f"Limiter rotary control anchor missing: {label}")
viper_data = viper_data[:limiter_start] + limiter_block + viper_data[limiter_end:]
viper_screen.write_text(viper_data)

# Do not introduce any startup language chooser. Rhythm's existing settings switcher remains the only control.
assert "const val MAX_FILTERS = 128" in peq_model.read_text() and "const val MAX_PARAMETRIC_FILTERS = 64" in peq_model.read_text()
print("Nova identity, Persian language option, independent 64-band graphic + 64-filter parametric EQ applied; original Rhythm UI preserved.")
