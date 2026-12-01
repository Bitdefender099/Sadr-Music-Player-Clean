# GPTplayer DSP pipeline

This is the intended processing order and implementation contract. A stage must not be advertised as implemented until it exists in the playback path and has been tested on a device.

## Recommended signal flow

1. **Decode and internal precision** — Decode to PCM. Convert integer PCM to a floating-point working representation; use Float64/Double for DSP calculations and state. This preserves calculation headroom, but cannot recreate information absent from the source.
2. **Output-rate resampling** — Resample once to the selected endpoint rate before rate-dependent filters are configured. Bypass this stage when source and endpoint rates already match and bit-perfect mode is selected.
3. **Track gain / ReplayGain** — Apply track gain (preferably album gain when preserving album sequencing). Include clipping prevention and metadata fallback. This stage is per-track and precedes any cross-track mix.
4. **Gapless or crossfade** — Gapless is the default and means no inserted silence; it does not mix tracks. Crossfade is a separate, optional mode that overlaps and mixes adjacent tracks. Apply track gain before that mix.
5. **Preamp / headroom** — Apply user preamp before EQ and other boost stages. Reserve enough headroom for the combined maximum boost; do not rely on hard clipping as a limiter.
6. **Tone shaping** — Parametric/graphic EQ, followed by optional psychoacoustic bass enhancement and loudness compensation. Bass enhancement must be level-limited and user-switchable.
7. **Spatial processing** — Optional crossfeed, stereo widening, or HRTF. Widening must be bypassable and must not silently alter stereo compatibility.
8. **Headphone correction** — Optional AutoEQ profile or convolution correction selected for the actual headphone model. Do not apply headphone profiles to speakers/DLNA output.
9. **Dynamics** — Optional compressor. Keep this disabled by default and expose threshold, ratio, attack/release and makeup gain only when implemented.
10. **Digital volume** — Apply software volume in floating point. Hardware/system volume is separate and may sit downstream.
11. **True-peak limiter** — Final dynamics/safety stage, with oversampling or an equivalent true-peak estimate. It must not be described as a true-peak limiter if it only clips individual samples.
12. **Dither / quantization** — Only when converting floating point to a lower integer bit depth (for example 16- or 24-bit PCM). Dither is the final signal operation before integer packing. Do not dither float output or apply processing after dither.
13. **Endpoint output** — Route to Android AudioTrack, Bluetooth, DLNA/UPnP, or a supported USB/direct output path. These are different transports with different format and latency limits.

## Three mandatory rules

- **Unprocessed / bit-perfect mode:** provide a separate mode that bypasses every optional DSP stage, ReplayGain, crossfade, software volume, sample-rate conversion and dither. Preserve source PCM format/rate where the endpoint supports it. A normal Android AudioTrack/Media3 route may still be mixed or resampled by Android; do not promise end-to-end bit-perfect unless the selected output path is verified to avoid that.
- **Disabled means absent:** when a stage is off, omit it from the active processor chain rather than running a neutral/zero-value effect. Runtime changes may require rebuilding/reconfiguring the audio sink. No stage should consume CPU when disabled.
- **Precision:** keep DSP calculations in Float64/Double until the final endpoint conversion. This does not upgrade the source's actual resolution and does not guarantee that Android's downstream mixer or Bluetooth codec remains 64-bit.

## Important terminology corrections

- Upscaling cannot restore audio information removed by lossy compression. Optional harmonic enhancement or bandwidth extension may change perception, but must be labelled as enhancement, not recovery.
- Gapless and crossfade are not the same feature. Gapless preserves track boundaries without silence; crossfade deliberately overlaps tracks.
- Oboe is an audio API abstraction, not a guarantee of exclusive or bit-perfect USB output. AAudio/AudioTrack, USB direct access, Bluetooth and DLNA require separate capability checks and route-specific handling.
- Dither belongs only at integer bit-depth reduction and must be last.

## Current implementation status

- **Implemented in code:** 64-band cascaded biquad parametric EQ; independent frequency, gain and Q settings; Double-precision filter arithmetic; user preamp/headroom control before the EQ; PCM16 and PCM float input handling; a bypass switch for the EQ processor.
- **Not yet implemented:** full Float64 inter-stage audio bus, output-rate resampler control, ReplayGain, crossfade mixer, psychoacoustic bass, loudness compensation, crossfeed/widening/HRTF, headphone AutoEQ/convolution, compressor, true-peak limiter, final dither/bit-depth packer, true bit-perfect mode, and verified direct USB/Oboe output.
- **Important limitation:** the current EQ processor's bypass copies PCM through the Media3 processor; it is not by itself proof of an end-to-end bit-perfect route. The processor currently accepts PCM16/PCM float, and its arithmetic is Double, but this alone is not a full Float64 pipeline.

## Bluetooth, headphone enhancement, and streaming compatibility

### Bluetooth codec capability model

Bluetooth codec selection is negotiated by Android and the connected audio sink. The player must not claim that it can force a codec that the phone firmware or headset does not support. Codec availability and the active codec depend on both endpoints, Android's Bluetooth stack, OEM firmware, and (for some proprietary codecs) vendor licensing.

Planned behavior:
- Show the active Bluetooth codec and, where Android exposes reliable information, sample rate, bits per sample, and channel mode.
- Explain that codec selection is system-managed. Provide a shortcut/instructions to the relevant Android Bluetooth settings where possible; do not expose fake codec toggles.
- Detect and report supported/active codecs only through public APIs and permissions available to an ordinary app. Do not promise exhaustive codec discovery on every Android build.
- Treat SBC, AAC, aptX, aptX HD, LDAC, aptX Adaptive, aptX Lossless, and LHDC as endpoint-dependent options, not as a universal quality ranking. LDAC's high-bitrate mode can reach 990 kbps on compatible endpoints, but connection quality and negotiated mode matter.
- Treat LC3 and LE Audio as a separate Bluetooth transport family, not simply another A2DP codec. Support depends on Android version, controller, OEM implementation, and headset.
- Treat Auracast as a future/conditional broadcast feature requiring compatible LE Audio source and receivers. Do not imply that a normal app can enable missing system or hardware support.

Bluetooth output is not bit-perfect merely because the source is FLAC or Hi-Res. The selected Bluetooth codec and transport determine the transmitted representation. A high-resolution source may still be useful as a clean source for DSP, but it does not guarantee lossless delivery over Bluetooth.

### Headphone and output enhancements

Planned optional features:
- Output-route awareness: distinguish wired analog, USB DAC, Bluetooth headphones, and DLNA/network speakers. Do not apply headphone correction profiles to speakers.
- USB DAC capability display: report the actual format/rate capabilities exposed by Android and the selected route. Do not claim control over an internal DAC or amplifier when the platform does not expose it.
- Headphone profiles: user-selected parametric EQ profiles and, later, AutoEQ/convolution profiles for a specifically identified headphone model.
- Adaptive EQ: a transparent, user-controllable profile that can respond to selected output route or a user-selected listening profile. Avoid claiming biological hearing measurement without a supported calibration process.
- Personalized sound: allow user-created hearing/preference profiles, with an explicit calibration workflow if hearing tests are ever introduced.
- Optional bandwidth/harmonic enhancement inspired by the general goal of DSEE. It must be an original implementation, clearly labelled as enhancement, switchable, and disabled by default. It cannot restore information removed by lossy encoding and should normally be unnecessary for high-resolution sources.
- ANC is headphone firmware/hardware functionality. The player may link to the manufacturer's control app or explain where to configure it, but must not claim generic ANC control.
- Crossfeed remains an optional headphone-only DSP stage, bypassed for speakers and DLNA output unless explicitly selected.

### Streaming service integration policy

Potential future integrations include Qobuz, Tidal, Apple Music, Amazon Music, Spotify, and YouTube Music, but each must be evaluated separately. Direct playback requires an official supported API or SDK, account authorization, service terms compliance, and DRM handling where applicable. Do not scrape services, bypass DRM, or promise that a subscription or catalog can be accessed without the provider's approval.

Until a supported integration exists, GPTplayer should focus on local-file playback and provide informational compatibility guidance rather than presenting streaming services as built-in playback sources. Show source quality separately from output quality: a lossless streaming source can still be converted by Android DSP or compressed by Bluetooth.

### Implementation order

1. Bluetooth route/status panel: active codec and exposed format information, with clear unavailable/unknown states.
2. Output-route detection and separate headphone versus speaker DSP profiles.
3. User headphone profiles and route-aware EQ.
4. ReplayGain, gapless playback, crossfeed, and the remaining core DSP stages.
5. Optional experimental enhancement stage, measured and compared against bypass.
6. LE Audio/Auracast and streaming integrations only after device/API/service compatibility is confirmed.

No codec, enhancement, DAC control, ANC control, or streaming integration is to be labelled implemented until it is present in code and verified on a compatible device or service.
