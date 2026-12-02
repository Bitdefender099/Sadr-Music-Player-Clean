# Nova AI: Comprehensive Audio Format and Sound Quality Roadmap

Date: 2026-12-02

## Product promise and honest limits

The goal is broad practical compatibility, not an impossible promise that every audio file ever created will play. A file extension is not a decoder. Playback depends on the container, codec/profile, bit depth, sample rate, channel layout, DRM, damaged headers, device resources, and (for DLNA) the renderer's accepted formats.

Nova AI must:
- Discover a broad range of audio files.
- Identify the real container/codec where possible, not trust the filename extension alone.
- Show clear support status: supported natively, supported by bundled software decoder, supported after conversion, unsupported, encrypted/DRM, or damaged.
- Never silently label an unsupported file as playable or silently send its untouched original to DLNA when DSP is enabled.
- Prefer lossless paths when available and avoid needless lossy transcoding.
- Keep decoder/encoder licensing and patent obligations visible before bundling third-party codecs.

## 1. Format coverage

### Priority A: common everyday formats
MP3; AAC/ADTS; M4A/MP4 audio; ALAC; FLAC; WAV/PCM; AIFF/AIF; Ogg Vorbis; Opus; WMA; AMR-NB/WB.

### Priority B: audiophile and less common lossless formats
APE (Monkey's Audio); WavPack (WV); TTA; TAK; OptimFROG; Musepack (MPC/MPP); Shorten (SHN); lossless AAC variants where applicable; CAF; AU/SND; raw PCM.

### Priority C: high-resolution, DSD and disc-image formats
DSF; DFF/DSDIFF; DSD; SACD ISO (where lawful and technically feasible); cue sheets paired with supported image files; multi-track PCM WAV/FLAC; high bit-depth/high sample-rate PCM subject to decoder, DSP, output and hardware limits.

DSD modes:
- Native DSD only when the complete Android/USB DAC path supports it and can be verified.
- DoP only when the DAC advertises and correctly handles DoP.
- Otherwise convert DSD to PCM using a configurable high-quality decimation filter.
- Explain that applying EQ/DSP generally requires conversion to PCM; bit-perfect DSD and PCM DSP cannot be active simultaneously.

### Priority D: surround, broadcast and legacy formats
AC-3; E-AC-3; DTS core; DTS-HD variants; TrueHD; AMR; 3GP audio; MIDI Type 0/1 and relevant mobile ringtone formats; WebM/Matroska audio tracks. Multichannel decode/downmix must be explicit and tested. Do not promise surround bitstream passthrough while DSP is enabled.

### Containers and playlists
MP4/M4A; Matroska/MKA/MKV; Ogg; WAV/RF64/BWF where supported; AIFF; CAF; WebM; MPEG-TS/PS audio tracks; playlists M3U/M3U8/PLS/CUE. A container may hold codecs that are not all supported by a particular decoder build.

## 2. Decoder strategy

Current project baseline: AndroidX Media3 1.5.1, Android minSdk 26, compileSdk 35. Current code scans MIME types beginning with audio/ and a finite extension list. The current dependency set contains Media3 ExoPlayer but no declared FFmpeg decoder extension. The existing extension scanner has now been broadened, but this is discovery only, not proof of decode support.

Recommended staged implementation:
1. Keep Media3 platform decoding for common formats.
2. Add and build the Media3 FFmpeg decoder extension with a deliberately selected decoder set for FLAC, ALAC, APE if available in the selected build, WMA, WavPack, TTA, TAK, Musepack, AC-3/E-AC-3, DTS, TrueHD, and other legally/technically suitable decoders.
3. Add dedicated DSD decode support and a verified DSD-to-PCM path. Do not assume FFmpeg extension provides every DSD feature.
4. Build a decoder capability probe and a test corpus covering different profiles, bit depths, sample rates, channel counts, VBR, gapless metadata, tags, embedded artwork, seeking, and malformed files.
5. For formats without a safe bundled decoder, offer an optional user-directed conversion workflow rather than claiming playback.
6. Preserve source metadata and gapless delay/padding when decoder APIs expose it.
7. Support SAF/content URIs and seekable/non-seekable providers; don't assume every URI is a local filesystem path.

### Compatibility UI
Each file's details should report:
- Container and detected codec
- Sample rate, bit depth, channel count, bitrate where available
- Decoder selected (Android hardware/software, Media3 extension, or Nova software decoder)
- Whether DSP is available
- Whether bit-perfect output is possible (normally no when DSP is active)
- Whether the current DLNA renderer can accept it directly or needs transcoding

## 3. DSP and sound-quality feature catalogue

Features are grouped by purpose. Each must have a plain-language explanation, conservative default, on/off or reset behavior, CPU/battery cost, and compatibility notes. Do not add every effect to one always-on chain.

### Core correction and equalization
- Parametric EQ with up to 64 bands, adjustable frequency/gain/Q, per-band bypass, editable values, and safe gain staging.
- Graphic EQ presets and custom curves; octave/third-octave layouts may be offered as views over the same underlying filter model.
- Low shelf, high shelf, peaking, low-pass, high-pass, band-pass, notch and all-pass filters.
- Preamp/input trim and output trim.
- Automatic Custom state after manual edits; user presets, import/export and per-output profiles.

### Dynamics and loudness
- Peak limiter and true-peak limiter with ceiling, attack, release and lookahead where feasible.
- Single-band compressor, expander/gate and multiband compressor.
- Loudness normalization using ReplayGain track/album tags and EBU R128/BS.1770 analysis.
- Clipping/true-peak meter and headroom indicator.
- Optional transient shaper, with clear warning that it changes dynamics.
- Loudness matching must not silently alter system volume.

### Spatial, stereo and headphone processing
- Left/right balance and channel swap.
- Mono fold-down with correct gain handling.
- Stereo width control with mono-compatibility/phase warning.
- Crossfeed for headphone listening, with adjustable amount and cutoff.
- Headphone/speaker correction profiles using measured frequency-response data.
- Parametric room correction and convolution FIR filters, with user-imported impulse responses.
- Optional binaural/HRTF spatialization only as an opt-in effect; explain it is subjective and may alter imaging.
- Channel routing and downmix matrices for multichannel sources.

### Creative effects (optional, disabled by default)
- Reverb, delay, chorus, flanger, phaser.
- Harmonic exciter/saturation and tape/tube coloration models.
- Bass enhancement, subharmonic synthesis and dynamic bass.
- Pitch shift and time stretch with quality/latency trade-offs.
- De-esser and voice-presence processing.
These are sound-design effects, not universal fidelity improvements. They must be clearly separated from neutral/correction tools.

### Sample-rate, precision and digital conversion
- High-quality sample-rate conversion with selectable quality/CPU modes and correct anti-alias filtering.
- 64-bit floating-point DSP processing pipeline where practical.
- Dither and noise shaping only when reducing bit depth; selectable algorithms and explanations.
- Integer/float PCM handling, clipping detection and correct quantization.
- Optional oversampling for nonlinear effects, not as a blanket "Hi-Res enhancer".
- No artificial upsampling presented as adding source detail. Upsampling can improve processing/format compatibility but cannot recreate information absent from the recording.

### Playback integrity and output
- Gapless playback distinct from crossfade; crossfade default OFF.
- ReplayGain and album-vs-track mode.
- Exclusive/direct USB output where Android, USB driver, DAC and app path permit; report actual negotiated format.
- USB DAC capability detection, hot-plug handling and fallback.
- Android output sample-rate/format reporting; don't claim bit-perfect if the system mixer resamples or effects are active.
- Bluetooth codec display based on actual Android negotiated codec; do not claim the app can force unsupported codecs.
- Codec negotiation explanation for SBC, AAC, aptX family, LDAC and other codecs only when device/headphones support them.
- DLNA output must decode -> shared DSP -> encode/package in a renderer-supported format -> serve processed audio. Never send original source file as a fallback while claiming DSP is applied.
- Per-output DSP profiles may differ by user choice, but all profiles must use the same processing engine and clearly indicate active profile.
- No hidden crossfade or overlap.

## 4. Shared DSP engine requirement

Local playback, Bluetooth (through Android local output), and DLNA must consume the same shared DSP configuration and algorithm implementations. Presets update only EQ-related parameters and any explicitly documented headroom value; they must not change renderer discovery, transport, Bluetooth codec, USB mode or other unrelated routing.

For DLNA, decode the source into PCM, run the shared DSP engine, convert to a renderer-supported output format, and stream the processed result. If settings change mid-playback, update the stream safely or restart/rebuffer at the current position. The current DLNA implementation has a decoded PCM -> shared DSP -> PCM tap -> live WAV HTTP path. The network-only tap converts mono/stereo post-DSP PCM to fixed 48 kHz stereo PCM16 using a stateful 32-tap, 1024-phase FIR resampler. It must not be marked physically validated until tested on the Sony BDV-E880.

## 5. UI design requirements

- Beginner mode: simple named controls, one-sentence explanation, recommended starting point.
- Advanced mode: exact values, plots/meters and technical details.
- Every setting has What it does / What you may hear / When to use / Trade-off / Reset.
- "Neutral / fidelity" and "creative effects" must be separate sections.
- Each processing module has independent bypass and master bypass.
- Show processing order and signal-flow view.
- Show CPU load/latency and clipping warnings where measurable.
- Provide per-output profiles: Phone, Bluetooth headphones, USB DAC, DLNA/Sony.
- AI/Smart Tune must show the proposed changes and reason, allow preview/A-B, undo, and never silently alter output routing. It must not claim to measure headphones or room acoustics without actual measurements.

## 6. Licensing and legal review

Before adding a codec library or algorithm:
- Verify its current source and binary license, patents/royalties, redistribution rights, attribution and notice obligations.
- Check the license of every decoder enabled in the FFmpeg build and its dependencies.
- Avoid assuming that "open source" means every codec can be freely redistributed in every country or app store.
- Do not bundle proprietary MQA decoding or other licensed technology without explicit rights.
- Keep an in-app third-party notices page and publish source/build configuration as required by licenses.

## 7. Acceptance test matrix

For each supported codec/container combination:
- Open, play, pause, resume, seek, next/previous, gapless boundary, metadata/artwork, and app backgrounding.
- Test 16/24/32-bit PCM where applicable; sample rates from 8 kHz through high-resolution rates supported by decoder and output.
- Test mono, stereo and supported multichannel layouts.
- Test damaged headers, truncated files, variable bitrate, very long files and non-ASCII filenames.
- Verify DSP on/off, preset change, clipping protection and CPU/battery impact.
- Verify DLNA processed output separately on the Sony BDV-E880; successful UPnP Play alone is not proof of decoded audio.
- Verify USB and Bluetooth negotiated output separately.
- Maintain a public compatibility matrix listing tested device, OS, decoder, format/profile and result.

## 8. Release status at time of writing

- Audio file discovery extension list: broadened in MainActivity.kt; this does not guarantee all listed formats decode.
- Local parametric EQ: existing Media3 AudioProcessor path.
- Broad software decoder coverage: not yet integrated.
- DSD native/DoP/PCM fallback: not yet integrated.
- Advanced DSP catalogue: specification only; not all effects exist in code.
- Shared DSP processing for DLNA: implemented in code through ExoPlayer processor order (DSP then PCM tap) and live WAV HTTP serving; physical Sony BDV-E880 playback and rate compatibility remain unverified.
- DLNA disconnect recovery: implemented; a failed GET stream disables the tap, clears the queue and restores local phone volume.
- DSP regression tests: added for bypass, flat response, preamp gain and parameter bounds. PCM tap tests cover PCM16/float conversion and local passthrough.
- Build verification: a manual compile-and-unit-test workflow exists and does not produce an APK; it has not yet been run against the latest commits.
- Localization: English default plus Persian, Russian and Arabic in-app dictionaries; Russian/Arabic require fluent review and resource-bundle migration remains.
- Album artwork: embedded artwork display and optional MusicBrainz/Cover Art Archive lookup with local cache; online lookup is off by default.
- Artist identity: offline alias recognition for selected known artists and optional MusicBrainz matching for the selected track; this is not acoustic fingerprinting.
- MediaSessionService now owns the ExoPlayer instance, shared DSP and DLNA PCM tap; the Compose UI connects through MediaController and media metadata is attached to queue items. Foreground notification, lock-screen controls, background survival and reconnect behavior still require compile/device verification.
- Broad software decoder coverage, DSD native/DoP, guaranteed 48 kHz DLNA conversion, true-peak limiting, and the full RocoPlayer-style DSP catalogue remain future work.
- Universal playback guarantee: technically impossible; target is maximum practical coverage with explicit capability detection and tested fallbacks.


## Latest implementation status (2026-12-02)

- The FIR phase coefficients are stored in one contiguous array to reduce small-object allocation and improve locality.
- The DLNA tap converts decoder callbacks in bounded 2,048-frame chunks using reusable scratch storage. A 100,000-frame regression case checks packet bounds and byte-for-byte local PCM preservation.
- Chunked FIR output is compared against a single-pass reference to detect discontinuities at chunk boundaries.
- Seeking and same-format track transitions clear queued remote packets and request an audio-thread FIR reset so old filter history does not bleed into the new position.
- The DSP processor reuses its output buffer only after downstream consumption and does not overwrite a still-pending buffer. It has a byte-preserving bypass when all DSP stages are inactive.
- Regression tests cover the above behaviors, all 64 active EQ bands, stereo symmetry, and FIR coefficient determinism.
- Latest GitHub Actions run visible during this update is run 144 on an earlier commit. The latest changes have not yet been confirmed by CI. No Sony BDV-E880 hardware test or Galaxy S20 FE performance benchmark is claimed.
