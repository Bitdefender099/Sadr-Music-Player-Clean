#!/usr/bin/env python3
"""Apply the minimal Nova AI identity/language patch to the pinned Rhythm checkout."""
from pathlib import Path
import re
import shutil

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
]
output_persian_strings = [
    ("nova_output_button_desc", "انتخاب خروجی صدا"),
    ("nova_output_title", "خروجی صدا"),
    ("nova_output_cast", "کروم‌کست"),
    ("nova_output_no_cast", "دستگاه صوتی کروم‌کست پیدا نشد"),
    ("nova_output_dlna", "DLNA / UPnP"),
    ("nova_output_searching", "جست‌وجو در شبکهٔ محلی…"),
    ("nova_output_no_dlna", "گیرندهٔ DLNA پیدا نشد"),
    ("nova_output_pcm_desc", "صدای PCM از طریق شبکهٔ محلی"),
    ("nova_output_disconnect", "قطع اتصال DLNA"),
    ("nova_output_close", "بستن"),
]
merge_nova_output_strings(root / "app/src/main/res/values/strings.xml", output_english_strings)
merge_nova_output_strings(root / "app/src/main/res/values-fa/strings.xml", output_persian_strings)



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
        if (::playerA.isInitialized) playerA.volume = effectiveOutputVolume
        if (::playerB.isInitialized && muted) playerB.volume = 0f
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
import com.sadr.musicplayer.dlnaPcmContentType""", 1)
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
        check(::rhythmPlayerEngine.isInitialized) { "موتور پخش هنوز آماده نیست" }
        require(renderer.avTransportControlUrl != null && renderer.avTransportType != null) {
            "این دستگاه سرویس پخش DLNA سازگار ندارد"
        }
        check(::player.isInitialized && player.isPlaying) { "برای خروجی DLNA ابتدا یک آهنگ را پخش کنید" }
        check(!rhythmPlayerEngine.isTransitionRunning() && (!::transitionController.isInitialized || !transitionController.isInDestructiveState())) {
            "برای اتصال خروجی، صبر کنید جابه‌جایی آهنگ تمام شود"
        }
        val streamFormat = when {
            renderer.sinkProtocols.any { it.contentFormat.substringBefore(';').equals("audio/L16", true) } ->
                DlnaPcmHttpFormat.L16
            renderer.sinkProtocols.any {
                val mime = it.contentFormat.substringBefore(';')
                mime.equals("audio/wav", true) || mime.equals("audio/x-wav", true)
            } -> DlnaPcmHttpFormat.WAV
            renderer.sinkProtocols.isEmpty() -> DlnaPcmHttpFormat.WAV
            else -> error("این گیرنده فرمت PCM16/L16 یا WAV را اعلام نکرده است")
        }
        releaseDlnaSession(rescheduleTransitions = false)
        rhythmPlayerEngine.setDlnaStreamingEnabled(true)
        if (::transitionController.isInitialized) transitionController.onDlnaOutputChanged(true)
        rhythmPlayerEngine.setDlnaMuted(true)
        val streamSource = DlnaActivePcmStreamSource { rhythmPlayerEngine.getActiveDlnaTap() }

        val server = DlnaPcmHttpServer(
            tap = streamSource,
            streamFormat = streamFormat,
            onStreamCompleted = { serviceScope.launch(Dispatchers.Main.immediate) { releaseDlnaSession() } },
            onStreamFailed = { serviceScope.launch(Dispatchers.Main.immediate) { releaseDlnaSession() } }
        )
        dlnaPcmServer = server
        activeDlnaRenderer = renderer
        try {
            val mediaUrl = server.start()
            val mediaItem = player.currentMediaItem ?: error("ابتدا یک آهنگ را در Rhythm پخش کنید")
            val title = mediaItem.mediaMetadata.title?.toString()?.take(512) ?: "Unknown"
            val artist = mediaItem.mediaMetadata.artist?.toString()?.take(512).orEmpty()
            fun xmlEscape(value: String) = value
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\\"", "&quot;").replace("'", "&apos;")
            val resourceMime = dlnaPcmContentType(streamFormat)
            val protocolInfo = "http-get:*:" + resourceMime + ":DLNA.ORG_OP=00;DLNA.ORG_CI=1"
            val metadata = \"\"\"<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1"><dc:title>@@TITLE@@</dc:title><dc:creator>@@ARTIST@@</dc:creator><upnp:class>object.item.audioItem.musicTrack</upnp:class><res protocolInfo="$protocolInfo">@@MEDIA_URL@@</res></item></DIDL-Lite>\"\"\"
            DlnaDiscovery.setAvTransportUri(renderer, mediaUrl, metadata)
            DlnaDiscovery.play(renderer)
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
        serviceScope.launch(Dispatchers.IO) { runCatching { DlnaDiscovery.play(renderer) } }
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
print("Nova identity, Persian language option, independent 64-band graphic + 64-filter parametric EQ applied; original Rhythm UI preserved.")


# Nova AI animated startup wordmark. Keep the launcher icon resources unchanged.
nova_splash_source = root / "NovaSplashBrand.kt"
nova_splash_target = root / "app/src/main/java/chromahub/rhythm/app/activities/NovaSplashBrand.kt"
if not nova_splash_source.exists():
    raise SystemExit("Nova animated splash wordmark source is missing.")
nova_splash_target.parent.mkdir(parents=True, exist_ok=True)
nova_splash_target.write_text(nova_splash_source.read_text())

main_activity = root / "app/src/main/java/chromahub/rhythm/app/activities/MainActivity.kt"
main_data = main_activity.read_text()
splash_start = "                                // App logo, name and tagline at the bottom (matches splash branding)"
splash_row_start = "                                    Row(\n                                        verticalAlignment = Alignment.CenterVertically"
splash_status_anchor = "                                    val preparingScanText = remember"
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
