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


## DLNA / UPnP renderer compatibility (planned)

The DLNA sender must negotiate with each renderer instead of assuming a fixed format list. The Sony BDV-E880's actual capabilities must be queried at runtime.

### Discovery and capability negotiation

1. Discover renderers with SSDP search targets `ssdp:all`, `upnp:rootdevice`, and `urn:schemas-upnp-org:device:MediaRenderer:1`. Repeat searches with bounded retry/backoff and listen for SSDP `NOTIFY` advertisements as well as search responses.
2. On Android, hold a `WifiManager.MulticastLock` while multicast discovery/listening is active and release it reliably afterward.
3. Fetch and defensively parse the device-description XML. Tolerate harmless quirks in older devices; validate service types/control URLs and handle missing or malformed fields without crashing.
4. Query ConnectionManager `GetProtocolInfo`; parse the `Sink` protocolInfo entries, including protocol, network, content-format/MIME type and DLNA profile/parameters. Cache per renderer identity and refresh when its services change.
5. For each track, compare container, codec, sample rate, channels, bit depth and DLNA profile with the advertised Sink entries. Direct-stream the original only when the exact representation is compatible. A MIME string match alone is insufficient.

### Format negotiation and transcoding

The following are candidate formats to recognize, not a guarantee of universal DLNA support:
- MP3: commonly `audio/mpeg`.
- AAC: may be `audio/mp4` or `audio/vnd.dlna.adts`; inspect the exact profile.
- WMA: may be `audio/x-ms-wma`.
- WAV: may be `audio/x-wav`.
- FLAC: may be `audio/flac`, subject to profile/parameter restrictions.
- AC-3: may be `audio/vnd.dolby.dd-raw`, only if advertised.
- LPCM: negotiate exact rate, channel count and bit depth. Where the selected DLNA LPCM representation requires network byte order, serialize signed 16-bit samples as big-endian. Never pass Android little-endian PCM bytes through unchanged and assume they are valid network LPCM.

Do not assume AAC, WMA, FLAC, AC-3 or LPCM is universally mandatory or supported. Honor the complete protocolInfo/profile constraints.

Per-track decision order:
1. Direct-stream the original when its exact protocol/profile is advertised.
2. Otherwise transcode to a compatible lossless format/profile advertised by the renderer (for example a supported FLAC, WAV or LPCM mode).
3. For LPCM, use only an advertised rate/channel/bit-depth combination; 44.1 or 48 kHz is not guaranteed unless advertised. Ensure correct big-endian serialization.
4. If no compatible lossless mode exists, use a supported compressed format and accepted bitrate. MP3 320 kbps is a quality target, not a universal compatibility guarantee.
5. If no usable representation is advertised, report the incompatibility rather than repeatedly sending unsupported media.

FFmpeg may provide decoding/transcoding; consider libsoxr for high-quality sample-rate conversion when needed. These are planned dependencies, not yet implemented or bundled. Avoid transcoding when direct streaming is valid.

### DLNA HTTP media server

- Return correct `Content-Type` and a `contentFeatures.dlna.org` response header consistent with the actual resource and supported operations. Never invent a DLNA profile string.
- Handle `transferMode.dlna.org` according to the renderer and operation; do not blindly return a fixed value for every request.
- Prefer accurate `Content-Length` when final length is known. Some legacy renderers may mishandle chunked transfer, but chunked encoding is not universally forbidden. For unknown-length live transcoding, use a tested compatible strategy (chunked or connection-close delimiting where valid); never send a false length.
- Support HTTP `Range` / `206 Partial Content` for seekable resources with correct `Content-Range` and bounds. Transcoded seek requires a seekable transcoder or a deliberate restart/discard strategy; do not claim range support unless correct.
- Keep media URLs reachable over the LAN and test firewall, phone sleep, Wi-Fi isolation and DHCP changes.

### Gapless / next track

Use AVTransport `SetNextAVTransportURI` to preload the next track only when supported by the renderer. Otherwise set the next URI after the current track ends. Gapless behavior is renderer-dependent and must be tested; the command alone does not guarantee seamless playback. Keep gapless distinct from crossfade.

### Implementation and verification checklist

- SSDP multi-target discovery, repeated searches, NOTIFY listening and MulticastLock lifecycle.
- Defensive device-description/service parsing.
- ConnectionManager `GetProtocolInfo` parsing and per-renderer capability cache.
- Per-track direct-stream/transcode selection based on exact Sink protocolInfo/profile.
- Correct LPCM endianness and negotiated rate/channel/bit-depth.
- HTTP content type, DLNA headers, content length/transfer encoding and byte-range behavior.
- AVTransport current/next URI handling and tested gapless fallback.
- Test against the physical Sony BDV-E880 on the same LAN; test MP3 and only the other formats its own Sink response advertises. Log selected protocol/profile and HTTP/UPnP errors.

**Status:** Design requirement only. DLNA discovery, negotiation, transcoding, HTTP serving and next-URI behavior are not implemented until code exists and is verified against the physical BDV-E880.
