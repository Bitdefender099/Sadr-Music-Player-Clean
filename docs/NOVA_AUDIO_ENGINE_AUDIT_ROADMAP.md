# Nova Audio Engine: Neutron + Symfonium Audit and Implementation Roadmap

Audit date: 2026-12-11  
Nova branch: `nova/rhythm-foundation`  
Pinned playback foundation: Rhythm `e50a20ca4ee748ee941dc0e86701810eba5ca68e`  
Purpose: implement independently the useful engineering capabilities evidenced in Neutron 2.23.3 and Symfonium, with measurable parity tests. This document records observed evidence, not assumptions based on marketing labels.

## 1. Audit inputs and confidence

### Neutron 2.23.3
- APK asset was downloaded by GitHub Actions and JADX completed with exit status 0.
- Decompiled Java output is small (214 source files); the main engine is in native `libneutronmp.so` (about 29.2 MB), with separate codec, USB and MPEG native libraries.
- `NeutronMP.java` exposes a JNI bridge for settings, lifecycle, core actions, USB-device events and UI input. Most DSP/renderer internals therefore cannot be reconstructed reliably from Java source alone.
- The native library contains concrete feature identifiers and UI/configuration strings for DSP, EQ, USB, DSD, UPnP/DLNA and Chromecast. These prove that the corresponding controls/paths exist in this build, but do not by themselves prove every algorithm, supported format or quality claim.
- Evidence includes: `EQBANDS`, `EQCHANNELS`, `EQFm`, `EQK-`, `SETTING__DSP_FRC`, `SETTING__DSP_COMPRESSOR`, `SETTING__DSP_AGC`, `SETTING__DSP_CROSSOVER`, `ReplayGain`, `ResampleQ`, `DitherType`, `CrossfadeIn/Out`, `Sfx64Bit`, `Sfx32BitOutput`, `SfxDirectUSB`, `SfxExclusive`, `SfxDoPToDSD`, `SfxPCMToDSD`, `HiResAudioUSB`, `UPnPDMR`, `UPnPStreamSizeType`, `UPnPMetaFileFallback`, `PresetBindUPNP`, `player__bitperfect`, and Google Cast discovery identifiers.
- Neutron exposes graphic EQ and parametric EQ presets from 4 bands through 20, 30, 40, 50 and 60 bands. Filter identifiers include peaking EQ, low/high shelves, low/high pass, band-pass, band-stop/notch and custom. Preamp, gain range, output gain, limiter, compressor, dither/noise-shaping, resampling quality, oversampling, ReplayGain (EBU R128), crossfeed, crossover, FRC and crossfade are evidenced.
- USB/Hi-Res evidence includes 32-bit output, 64-bit processing, direct/exclusive USB, USB Audio 1.0 fallback, device-specific USB paths, DoP, PCM-to-DSD conversion/oversampling and DSD512/DSD1024 identifiers. Actual device support remains hardware-dependent.
- UPnP/DLNA and Chromecast are present in the native engine. Output-specific preset binding for UPnP is evidenced. Exact transport recovery and DSP-chain implementation are not visible in the decompile.

### Symfonium
- APK asset was downloaded and JADX extracted 15,983 artifact files, including 15,594 Java source files. JADX reported 688 class-decompilation errors (about 99.99% of class count processed); this is a partial decompile, not pristine source.
- Its application model and selected renderer/audio classes remain readable. Native libraries include FFmpeg components, `libswresample`, `libsymffmpeg`, `libsymfonik`, and tag parsing.
- `DynamicAudioProcessorConfig` explicitly models AutoEQ, GEQ, PEQ, preamp, compressor, limiter, high-resolution volume/bass/compressor/limiter/virtualizer profiles, bass boost, virtualizer, crossfeed and skip-silence.
- `PeqBand` stores frequency, gain, Q/slope, filter type, channel selection, enabled state and shelf parameterization. Observed filter types include PK, LSC, HSC, LP, HP, BP and BN. The model does not impose a fixed PEQ band count.
- `EqualizationProfile` contains preset frequency layouts of 5, 10, 15 and 31 points. This is a graphic/preset model, distinct from the arbitrary-list PEQ model.
- `PcmAudioDirectTransformNativeBridge` exposes native PCM create/process/drain/flush/release operations using direct ByteBuffers and numeric arrays. `ExclusivePcmCrossfadeNativeMixer` provides a native PCM mixing path. DSD bridges expose PCM-to-DSD modulation/carrier and WavPack DSD/PCM decode operations.
- Direct PCM output configuration stores sample rate, bit depth and channel count. Direct DSD configuration stores route family, carrier rate, channels, transport and bit order.
- ReplayGain is a first-class playback setting. The renderer planner logs decisions about direct output, transcoding, selected target format, unsupported reasons, PCM sample-rate constraints, DSD downmix/resampling and renderer capabilities.
- UPnP renderer settings include gapless, alternative flags, use-renderer-capabilities, stop-on-external-changes, cached-version preference and bitrate override. Protocol-info/content-feature generation explicitly handles LPCM and common audio formats; the planner includes a Sonos fallback.
- Chromecast uses the Cast SDK and a renderer lifecycle. Its capability profiles include FLAC, AAC, MP3, Opus and Vorbis paths, and its load code sends title/artist/album metadata and records load diagnostics. A proxy-Cast option and stop-casting-on-end setting are modeled.
- The decompile shows a capability-aware renderer/transcode architecture. It does not establish that every DSP effect is applied to every renderer mode. That must be tested in Nova rather than assumed.

## 2. Comparative feature matrix

| Area | Neutron evidence | Symfonium evidence | Nova audited state / gap |
|---|---|---|---|
| Graphic EQ | Variable-band graphic EQ | 5/10/15/31-point graphic profiles | Nova build patch targets 64 graphic filters; verify visible UI, persistence and all output routes |
| Parametric EQ | 4–60-band presets; PK/shelves/pass/band-pass/band-stop/custom identifiers; channel/band controls | Arbitrary PEQ list; frequency, gain, Q/slope, type, channel, enable and shelf parameterization | Nova patch raises total engine capacity to 128 (64 graphic + 64 PEQ) and parser cap to 64 PEQ; still lacks per-channel selection, BP/BN and shelf parameterization |
| AutoEQ | FRC and profile/output binding identifiers; internal algorithm opaque | AutoEQ profile is part of dynamic DSP config | Nova stores native AutoEQ text and bypasses 10-point fitting only when bass/tilt adjustments are zero; non-zero shaping still falls back to the legacy 10-point curve and loses native filter precision |
| Preamp/headroom | Preamp, output gain, gain ranges and limiter identifiers | Separate preamp values in dynamic DSP config and PEQ profile | Nova has PEQ preamp and dense 1/192-octave headroom scan; verify final chain headroom and limiter |
| Dynamics | Compressor, AGC and limiter identifiers | Compressor and limiter profiles, including high-resolution variants | Need a documented, tested limiter/compressor path and deterministic attack/release/threshold tests |
| Spatial | Crossfeed, crossover, surround and other effect identifiers | Crossfeed and virtualizer profiles | Nova has spatialization/Viper; no audited evidence of channel-aware crossfeed/crossover parity |
| ReplayGain | ReplayGain and EBU R128 identifiers | Explicit ReplayGain settings and FFmpeg fallback flag | Nova has ReplayGain processor; validate track/album mode, R128, peak handling and placement relative to EQ/preamp |
| Resampling | Resample quality and oversampling settings | FFmpeg + libswresample and renderer-specific format planning | Nova DLNA uses a dedicated 32-tap, 1024-phase windowed-sinc resampler to 48 kHz stereo; no evidence yet of user-selectable quality tiers across all routes |
| Dither | Dither and noise-shaping settings | Native PCM transforms are present; specific dither behavior not proven by this decompile | Nova DLNA PCM16 quantizer uses TPDF dither with first-order noise shaping; validate local/USB paths separately |
| Crossfade/gapless | Crossfade in/out/manual identifiers | Native PCM crossfade mixer and UPnP gapless setting | Nova has two ExoPlayer decks and crossfade; DLNA renderer gapless/transition continuity remains unverified |
| Bit-perfect / USB | Bit-perfect, direct/exclusive USB, 32-bit and USB compatibility controls | Direct PCM/DSD route models and USB device-specific bridges | Nova has a bit-perfect USB policy/provider and post-amp provider; test bit-exact pass-through, route fallback and DSP exclusion |
| DSD | DoP, PCM-to-DSD, oversampling and DSD512/1024 identifiers | DSD direct config, modulator/carrier and WavPack DSD bridges | No verified Nova DSD/DoP implementation; do not label as supported until end-to-end hardware tests pass |
| DLNA | Native UPnP/DLNA renderer, DMR and stream-size/metadata fallback settings; UPnP preset binding | Dedicated UPnP renderer, protocol-info/content features, renderer-capability planner, gapless and transcode planning | Nova has post-DSP PCM tap, bounded queue, HTTP server, SOAP/SSDP logic, L16/WAV and 48 kHz resampling. Known renderer disconnect/reset issues remain; adaptive capability planning and remote-state-confirmed handoff need work |
| Chromecast | Native Google Cast discovery/renderer identifiers | Cast SDK, codec profiles, metadata, lifecycle callbacks, diagnostics and proxy setting | Nova reuses processed PCM tap and sends live WAV; needs receiver capability negotiation, robust session-suspension recovery, seek/metadata and sustained-stream validation |
| Diagnostics | Native engine identifiers; exact internal diagnostics unavailable | Cast load diagnostics and renderer planner logs | Nova has copyable crash/DLNA diagnostics; add per-stage DSP/output telemetry and persistent session traces |

## 3. Nova findings that must drive implementation

### 3.1 DSP tap placement
The Nova build patch adds a separate PCM tap to each of the two ExoPlayer decks. The tap is appended after the regular processor list and Sonic, so it is intended to observe the post-processor signal, not the compressed source file. The regular list includes downmix/sample-rate cap, ReplayGain, PEQ, bass/spatial/mono, Viper, deck EQ and haptics processors when enabled. This is the correct architectural direction for processed DLNA/Cast output.

Required proof: an integration test must compare the PCM observed at the tap with the signal after the complete local processor chain for the same deterministic input, including EQ, ReplayGain, preamp and playback-rate processing. A code comment is not proof of signal equivalence.

### 3.2 Nova DLNA output format
- The network tap is intentionally independent of local playback.
- The current resampler outputs 48 kHz, stereo, signed PCM16; its FIR is 32 taps with 1024 fractional phases.
- The format selector prefers explicitly advertised 48 kHz stereo L16; a narrow profile-only fallback exists for renderers that advertise LPCM without rate/channel parameters.
- The Sony BDV-E880 user test indicates 48 kHz stereo is the stable target. Do not change the Sony default to 96 kHz or blindly follow source rate.
- The PCM queue is bounded and packets are capped at 16 KiB. Increasing queue capacity alone cannot cure a slow/disconnected renderer.
- Existing failure evidence includes Sony broken-pipe/no-audio sessions and an Android receiver reset/consumer lag. These are unresolved integration defects, not cosmetic warnings.
- The current local-mute gate is tied to the first successful packet write. That proves bytes reached the HTTP socket, not that the renderer entered PLAYING or emitted audible sound. Keep local playback audible until transport-state confirmation, with a user-selectable fallback.

### 3.3 Nova Chromecast output
Nova currently shares the processed PCM tap with the Cast session and serves a live WAV stream. This guarantees the Cast path is sourced from the processed tap when the session is healthy, but it is not yet equivalent to Symfonium's capability-aware codec planning. Validate receiver acceptance, unknown-length/live-stream behavior, seek semantics, metadata updates, session suspension, reconnection and long-duration stability before calling Chromecast parity complete.

### 3.4 AutoEQ precision defect
The pinned upstream PEQ model starts with a 20-filter cap and its AutoEQ manager fits a 10-band profile into a parametric curve. Nova's build patch raises the common engine limit to 128, adds a 64-filter AutoEQ parser limit, stores the original ParametricEQ text, and bypasses 10-point fitting when no extra bass/tilt shaping is requested. However:
1. The 10-point `bands` field remains as a legacy summary.
2. When bass gain or tilt is non-zero, the manager still invokes `curveFrom10BandProfile`, so the imported native filter set is discarded and refitted from 10 points.
3. Nova's filter enum still has only PK, LSC, HSC, LP and HP. It lacks the Symfonium-observed BP/BN filter types.
4. Nova's filter model has no L/R channel selector or explicit shelf-slope parameter.
5. The 64-filter parser cap must be enforced consistently in import, serialization, editing, processing and export, with no silent truncation.

This is the first DSP correctness item to close.

## 4. Implementation roadmap

The roadmap is ordered by audio correctness and output reliability, not by UI visibility. Implement each phase as a coherent change set with tests. Do not weaken existing CI checks to obtain a green build.

### Phase 0 — Audit baseline and reproducibility
1. Keep the Neutron and Symfonium APK-analysis workflows reproducible; fix the Neutron download command and preserve partial JADX output (completed in the analysis repository).
2. Make native-library strings and JNI/API inventories part of the analysis artifacts; source-only regex indexing misses native-only capabilities.
3. Record the exact upstream commit, Nova patch commit, APK version, artifact digest and test results for every comparison.
4. Add an automated Nova audio-feature inventory that checks model limits, supported filter types, processor order and output tap placement.

Acceptance: an audit report can be regenerated from pinned APKs and Nova commits without relying on empty regex indexes or undocumented recollection.

### Phase 1 — One canonical DSP graph for every output
1. Define a typed DSP graph and immutable per-track DSP snapshot. The order must be explicit: decode → float PCM → channel/layout conversion → ReplayGain → GEQ/PEQ → tone/spatial effects → preamp/headroom → dynamics/limiter → output resampler → dither/quantizer → output encoder/transport.
2. Keep Bit-Perfect as a separate exclusive mode. It must bypass all sample-changing DSP and expose the exact negotiated output format.
3. Make Local, Bluetooth, USB, DLNA and Cast consume the same processed PCM graph where their output contract permits it. Output-specific conversion must occur only after the shared DSP stage.
4. Add stage telemetry: input/output sample rate, channel count, bit depth, peak/RMS, clipping count, queue depth, dropped frames, resampler ratio, active filters and route mode.

Acceptance: deterministic PCM integration tests prove that local/DLNA/Cast taps receive the same processed signal before route-specific conversion; no output silently falls back to raw media.

### Phase 2 — Full PEQ/GEQ and lossless AutoEQ
1. Preserve every imported native AutoEQ filter, its order, type, frequency, gain, Q and enabled state.
2. Eliminate the 10-band round-trip whenever native ParametricEQ text is available. Apply optional bass/tilt shaping by composing explicit filters or by a tested curve-fitting step that never discards the original filters; report when the 64-filter budget is exceeded rather than silently truncating.
3. Keep 64 graphic bands and 64 parametric filters as separate user-facing banks and enforce their independent limits.
4. Add BP and BN/notch filters, channel targeting (ALL/LEFT/RIGHT), shelf slope/parameterization and import/export round-trip.
5. Use stable RBJ biquad coefficient generation, double-precision coefficient math, smoothed parameter changes, subnormal flushing, finite-value guards and coefficient caching.
6. Compute shared headroom over the combined active EQ response using a dense frequency grid, then enforce the limiter as the final safety net.
7. Add UI graph editing and frequency/Q/gain numeric entry without reducing the number of filters to fit the display.

Acceptance tests: 64 imported filters survive parse→store→load→apply→export unchanged; non-zero bass/tilt does not collapse native filters; left-only/right-only tests affect only the selected channel; BP/BN and shelf-slope frequency responses match reference calculations; no NaN/Inf or clipping under worst-case boost.

### Phase 3 — Core DSP parity
1. Track/album ReplayGain with R128/peak handling and documented preamp interaction.
2. True-peak-aware limiter with attack/release/lookahead and release-tail tests.
3. Compressor with threshold, ratio, knee, attack, release and makeup gain.
4. Crossfeed with channel isolation and mono-compatibility tests.
5. Optional crossover, AGC, surround/virtualizer and FRC/room-correction modules. Keep creative effects (reverb/chorus/etc.) separate from the hi-fi chain and disabled by default.
6. Dither modes including TPDF and selectable noise shaping at integer output conversion.
7. Resampler quality presets with measured passband, stopband, alias rejection, latency and CPU use.
8. Gapless and crossfade with sample-accurate transition tests and no duplicated/lost frames.

Acceptance: every DSP block has independent response/behavior tests, chain-order tests and a bypass identity test. No feature is exposed as complete solely because a setting exists.

### Phase 4 — Local, Bluetooth and USB output engineering
1. Verify negotiated AudioTrack formats and device sample-rate support; report actual output rate/depth rather than source-file metadata.
2. Keep Bit-Perfect exclusive mode separate from all DSP modes, with explicit reasons when Android/device routing prevents bit-perfect output.
3. Complete USB exclusive/direct path, UAC1/UAC2 compatibility, device detach/reattach, volume ownership and fallback handling.
4. Implement 24/32-bit output only where the actual route accepts it. Never imply Android's internal path preserves 32-bit output without measurement.
5. Add DoP and native DSD only after decoder, transport, DAC capability and fallback behavior are tested end-to-end. PCM-to-DSD is optional and must not be presented as higher fidelity by default.

Acceptance: bit-perfect tests compare source and output bytes; USB hot-unplug tests recover without wedging playback; format negotiation is visible and auditable.

### Phase 5 — DLNA/UPnP renderer reliability
1. Build renderer profiles from SSDP device identity, service descriptions, ConnectionManager protocolInfo and renderer quirks.
2. Parse SOAP XML namespace-independently and validate AVTransport/RenderingControl responses. Handle faults, empty fields, malformed XML, timeouts and stale service URLs.
3. Plan output from explicit renderer capabilities: direct source, lossless direct PCM, PCM transcode, or compressed transcode. Include reasons and a renderer-specific fallback profile.
4. Implement robust HTTP semantics: correct MIME/profile, Content-Length or chunked/live framing, byte order, connection lifecycle, GET/HEAD/range behavior where needed, metadata/album-art URLs and clean stream termination.
5. Add backpressure, bounded memory, generation-safe queues, slow-client detection, reconnect and cancellation. A bigger queue is not a substitute for a healthy consumer.
6. Separate transport state from socket state. Use SetAVTransportURI/Play confirmation and GetTransportInfo/position polling; do not mute local playback just because one PCM packet was written.
7. Implement gapless/next-track handoff only for renderers that prove support; otherwise use a controlled stop/start transition.
8. Preserve the Sony BDV-E880 tested 48 kHz stereo PCM16 profile as a known-good profile, with no forced 96 kHz mode.

Acceptance: automated SOAP/protocol tests plus real-device soak tests on Sony BDV-E880, Samsung TV and Android receiver; at least 30 minutes per renderer with no unbounded queue, stuck session or silent local-output state.

### Phase 6 — Chromecast renderer parity
1. Detect Cast devices and session lifecycle through the Cast SDK; handle session start/end/suspend/resume and receiver restarts.
2. Negotiate receiver-compatible codecs/container/sample rates using explicit capability profiles. Prefer direct compatible media when DSP is off; use processed PCM/transcode when DSP is on.
3. Compare live WAV with seekable/segment-based delivery. Select the transport the receiver actually supports; do not assume all Cast receivers accept an unknown-length WAV stream.
4. Implement metadata/art updates, seek, pause/resume, volume, queue transitions, cancellation and diagnostic snapshots.
5. Keep local audio audible until the receiver confirms media loaded and playback state is PLAYING; recover local output on every failure path.

Acceptance: test Google/Nest Cast and at least one Android TV receiver for 30-minute playback, DSP on/off, seek, pause, route switching, network interruption and session suspension.

### Phase 7 — Advanced and intelligent features
1. Headphone AutoEQ database with source/version provenance, native PEQ preservation and safe user overrides.
2. Optional room correction using pink-noise measurement and phone microphone only after microphone calibration/permission, repeatability and privacy behavior are specified.
3. Artist profiles and AI EQ suggestions must be user-specific, editable, explainable and never hard-coded as a universal preset.
4. Add listening-history learning only with explicit controls and local-first data handling.

Acceptance: recommendations are optional and reversible; the core playback engine works fully offline without AI or network services.

## 5. Immediate implementation order

1. Fix AutoEQ loss: preserve imported native filters even when bass/tilt controls are used; add tests that prove no 10-point reduction occurs.
2. Complete PEQ parity: BP/BN, L/R targeting, shelf slope and import/export round-trip.
3. Prove DSP tap equivalence across Local, DLNA and Cast with deterministic PCM tests.
4. Fix DLNA handoff and renderer state handling before expanding format count.
5. Add Cast capability negotiation and session recovery.
6. Implement missing limiter/compressor/dither/resampler controls only after the shared graph is stable.
7. Treat DSD/DoP and room correction as later gated features, not checkboxes.

## 6. Rules for implementation

- Learn architecture and behavior from Neutron/Symfonium, but write Nova's implementation independently. Do not copy proprietary source or decompiled code.
- Do not call a feature complete until its processing path, output path, persistence and regression tests all pass.
- Keep local playback working when network renderers fail.
- Do not mute local playback based only on a socket write.
- Do not increase queue sizes to hide a slow consumer.
- Do not claim hi-res, bit-perfect, DSD or 32-bit output without route-level evidence.
- Preserve existing tests and add new ones; never weaken CI to get a successful APK.
- Deliver a signed, installable APK only after package identity, signing, packaged resources and artifact checks pass. Emulator runtime verification must be reported separately if the runner itself is unavailable.
