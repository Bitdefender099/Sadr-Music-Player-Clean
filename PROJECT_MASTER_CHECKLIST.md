# Nova AI project master checklist

> گزارش جامع تاریخچه، نیازمندی‌ها و تفکیک پیشنهادهای کاربر، Claude، Gemini و دستیار: [PROJECT_FULL_HISTORY_AND_STATUS_FA.md](PROJECT_FULL_HISTORY_AND_STATUS_FA.md)


This is the canonical project backlog. Keep it updated in every development phase. A feature is not "complete" merely because a UI label or class exists.

## Status definitions
- [ ] Not implemented
- [~] Implemented in code, not yet verified
- [x] Verified by an automated test or documented device test
- [!] Known defect / investigation required

Never mark hardware-dependent playback, audio quality, codec negotiation, or receiver compatibility as verified without testing on the actual route/device. Keep code, compile, automated-test, and physical-device status separate.

## 1. Build, project hygiene and release
- [x] Run Gradle Kotlin compilation and unit tests on main commit `b3a64e17cce82219296d69cae12266f476cd4bc4` (GitHub Actions run [46956148193](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46956148193)); later merged changes are listed separately below and require the latest main run to complete.
- [ ] Resolve every compile warning/error and test failure.
- [x] Add compile/unit-test CI workflow with manual dispatch and push/PR triggers; latest run passed and does not assemble or upload APKs.
- [ ] Keep APK build workflow manual-only; do not create intermediate APKs during development.
- [ ] Verify app versioning, signing/release configuration, min/target SDK and permissions.
- [ ] Verify clean install, upgrade install, app data migration and uninstall/reinstall behavior.
- [ ] Add crash reporting only with explicit privacy review and user consent.
- [ ] Prepare release notes, known limitations and a reproducible test checklist.

## 2. Playback engine and lifecycle
- [~] Media3 ExoPlayer ownership moved to MediaSessionService.
- [~] Activity connects through MediaController.
- [ ] Compile and verify service/controller connection, service recreation and process death.
- [ ] Verify playback while screen is off, Activity is swiped away, and app returns from background.
- [ ] Verify notification, lock-screen metadata, play/pause/next/previous and headset controls.
- [ ] Verify audio focus, noisy-route pause, Bluetooth connect/disconnect and route changes.
- [ ] Verify queue, seek, repeat, shuffle, gapless transitions and metadata updates.
- [~] Replace the nullable Service singleton with observable `StateFlow` service state; Activity releases `MediaController` on stop. Process recreation and full service/UI integration still need device tests.
- [ ] Handle audio errors, decoder failures, storage permission revocation and service shutdown cleanly.

## 3. DSP and sound engine
- [~] 64-band parametric EQ with frequency, gain and Q controls.
- [~] Presets: Flat, Rock, Pop, Jazz, Classical, Hip-Hop, Electronic, Acoustic, Vocal, Bass Boost, Treble Clarity and Lounge.
- [~] Preamp, compressor and sample-peak limiter.
- [~] Persist DSP settings and custom preset changes.
- [ ] Verify DSP settings survive service recreation and remain consistent across local, Bluetooth, Cast and DLNA routes on physical devices.
- [ ] Verify no clipping, channel bleed, clicks, zipper noise or state leakage between tracks.
- [x] Automated frequency-response, gain, channel-isolation, clipping and sample-format regression tests are present; current main CI run [47520781960](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47520781960) passed all five stages.
- [ ] Improve limiter if required: true-peak oversampling/look-ahead, with CPU and latency measurements.
- [~] Quality-controlled FIR resampling is present (32-tap / 1024-phase for the current DLNA conversion path); broader route/quality measurements remain open.\n- [x] Add TPDF dithering with noise shaping for PCM bit-depth reduction; PR #71 merged and CI verified in run [47412847092](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47412847092).
- [ ] Validate 16-bit and float processor paths and document output bit-depth limits.
- [ ] Gapless playback and DSP state continuity must be verified with test tracks.

## 4. Audio output and wireless transfer technologies

### Bluetooth
- [~] Basic Android output-route discovery for connected Bluetooth outputs.
- [ ] Report active Bluetooth profile/route accurately (A2DP, headset/SCO, BLE Audio where exposed).
- [ ] Read active codec and negotiated sample rate/bit depth/bitrate only where Android APIs expose reliable values.
- [ ] Display supported vs currently negotiated codec separately; never infer LDAC/aptX support from brand/model alone.
- [ ] Add permission-safe nearby Bluetooth device discovery and explicit user-initiated pairing/selection where appropriate.
- [ ] Test SBC, AAC, aptX family and LDAC only on compatible phone + receiver combinations.
- [ ] Measure route stability, reconnect behavior and latency; do not label codec bitrate as audio-quality score.

### Google Cast / Chromecast
- [~] Add official Google Cast SDK 22.3.1 with stable MediaRouter 1.8.1, Default Media Receiver configuration and in-app Cast route picker; local-file handoff, remote pause/resume, seek timeline and session-end cleanup are implemented and PR CI-verified, but receiver discovery and actual playback/control still need device verification.
- [ ] Discover Cast receivers on the local network and show receiver name/status.
- [~] Add visible Cast session lifecycle/status, connect/disconnect cleanup, remote pause/resume and seek controls; code and PR CI verified, physical reconnect/control behavior remains untested.
- [~] Show remote stream position/duration and allow seeking through the Cast RemoteMediaClient; polling and command feedback are implemented, but seek accuracy and receiver-specific behavior need physical-device validation.
- [~] Chromecast DSP playback is implemented through a buffered AAC/MP4 export using an independent processor built from a frozen DSP settings snapshot, then served over the local HTTP endpoint. PR #77 and main-branch CI passed; physical receiver playback and codec compatibility remain unverified.
- [~] Local-file handoff uses a tokenized, bounded local HTTP server with GET/HEAD and single byte-range support, MIME validation, LAN-first interface selection, lifecycle cleanup and request-framing hardening; format compatibility still requires real receiver testing.
- [ ] Test Chromecast generations and Google TV devices; document codec/container limitations.
- [ ] Show active Cast route and distinguish it from Bluetooth and DLNA.

### DLNA / UPnP
- [~] Discover DLNA/UPnP renderers.
- [~] Experimental post-DSP PCM tap and local WAV-over-HTTP stream.
- [~] Validate processor order: decoder -> DSP -> PCM tap -> network stream; code order and a unit test exist, but latest CI is pending.
- [x] Replace blocking DLNA PCM queue writes with non-blocking offers; CI regression test passed, confirming local PCM remains available on overflow. Physical disconnect/reconnect tests remain pending.
- [~] Non-blocking queue overflow fails remote DLNA without blocking local PCM; an Activity-side monitor detects overflow even if the socket writer stalls and restores local audio. A mid-stream PCM sample-rate/channel-count change now also fails the live WAV stream rather than silently continuing under an invalid WAV header; a JVM regression test verifies local PCM continues. DLNA has explicit pause/resume controls; Stop restores local audio immediately and sends SOAP Stop best-effort. Screen disposal also disables the tap, clears packets, closes the HTTP server and restores local volume. Physical disconnect/reconnect and socket-stall tests remain.
- [ ] Add explicit negotiated/output format selection, beginning with 16-bit stereo 48 kHz for Sony BDV-E880 testing.
- [~] Implement high-quality resampling to selected DLNA output format before PCM tap; current network output is fixed 48 kHz stereo PCM16 using 32-tap/1024-phase FIR, while renderer-specific format negotiation remains open.
- [~] Pause/resume and Stop controls are wired to AVTransport SOAP actions. Live WAV format changes are now detected and fail safely to local playback; same-format track transitions/seeks still need hardware validation, and format changes currently require stopping/restarting the DLNA session. Validate actual receiver behavior, WAV framing, short/long tracks, seeking and reconnect on hardware.
- [ ] Verify DSP audibly affects Sony BDV-E880 output; keep warning until confirmed.
- [ ] Test other DLNA renderers and publish per-device compatibility notes.

### Wi-Fi Direct / peer-to-peer Wi-Fi
- [~] Add Wi-Fi Direct peer discovery using WifiP2pManager, runtime permissions and peer list UI; connection and audio protocol remain unimplemented.
- [ ] Show peer capabilities only when discoverable/reported; avoid assuming every Wi-Fi speaker supports P2P.
- [ ] Add transfer only for an explicitly supported receiver protocol. Wi-Fi Direct is a network transport, not a universal audio playback protocol.
- [ ] Test group owner/client lifecycle, permissions, reconnect and battery impact.

### AirPlay / AirPlay 2
- [ ] Research legal and technical interoperability options; do not imply official Apple certification.
- [ ] Only implement discovery/streaming if a compatible, lawful protocol implementation is available.
- [ ] Clearly label unverified or unsupported receiver types.

### Other routes
- [~] Android reports some connected USB audio and HDMI output device metadata.
- [ ] Add dedicated USB DAC route handling and capability display; bit-perfect only when the full Android/device/DAC path proves it.
- [ ] Investigate HDMI audio route reporting and compatibility; ARC/eARC receiver capabilities may not be readable from a phone.
- [ ] Distinguish Miracast screen casting from audio-only casting; include only if Android/device support makes it usable.
- [ ] Add proprietary Wi-Fi speaker protocols only when a concrete, documented device ecosystem is selected.

## 5. Device benchmark and buying comparison
- [~] Initial connected-route metadata report and limited capability index.
- [~] Initial DLNA sink-protocol display.
- [ ] Replace single overall score with separate evidence-based categories: reported formats, negotiated route, stability, latency, dropouts and measured acoustic response (only with a calibrated measurement method).
- [ ] Distinguish "supported", "reported", "currently negotiated", "measured" and "unknown" values.
- [ ] Add per-technology benchmark tabs: Bluetooth, Cast, DLNA, Wi-Fi Direct, USB and HDMI.
- [ ] Add repeatable test sequence, sample test tones/files, warm-up and measurement instructions.
- [ ] Add side-by-side saved reports for two speakers/headphones.
- [ ] Include data provenance and confidence level for every reported field.
- [ ] Never invent chipset, CPU power, amplifier wattage, driver specs, codec bitrate or sound-quality score when the connected device does not expose verifiable data.
- [ ] Allow manual model number entry and optional trusted-spec lookup, with source links and date; do not equate marketing specs with measurements.
- [ ] Add user-controlled export/share of benchmark report.

## 6. Formats, codecs and library
- [ ] Inventory actual decoder support, not just file extensions.
- [ ] Add and verify required codecs through maintained, license-compatible dependencies.
- [ ] DSD native/DoP only with compatible USB DAC; implement PCM fallback and clear route-specific status.
- [ ] Verify FLAC, ALAC, WAV, AIFF, MP3, AAC, Ogg/Opus, APE and other claimed formats using real test files.
- [ ] Add corrupt/unsupported file handling and metadata edge-case tests.
- [ ] Verify folder/library scanning, SAF permissions, sorting, search, favorites and queue restoration.

## 7. Artwork and artist metadata
- [~] Embedded artwork and opt-in online Cover Art Archive lookup with local cache.
- [x] Offline artist alias normalization for all six featured artists: Ebi, Moein, Hayedeh, Ghomayshi, Shadmehr and Yas; whole-token matching and Persian/Arabic character variants are covered by JVM tests.
- [~] Optional MusicBrainz artist metadata matching with conservative confidence threshold.
- [ ] Test privacy disclosures, cache expiry, offline behavior, false matches and large artwork memory use.
- [ ] Keep all online metadata lookups opt-in and never upload audio files.

## 8. UI, accessibility and localization
- [~] Persian/English/Russian/Arabic language options and first-run language choice.
- [~] Language choice can be changed later from app UI.
- [ ] Audit that language selector is in Settings/menu, not an accidental standalone first-run-only feature.
- [ ] Finish resource-based localization and human review of Russian/Arabic.
- [ ] Verify RTL layouts, font scaling, TalkBack labels, contrast and touch target sizes.
- [ ] Finish polished player, library, queue, settings, benchmark and receiver screens.
- [ ] Keep brand strings exactly: "Nova AI" and "Smart Music & DLNA Player".
- [ ] Confirm Shikardos Audio inspiration/reuse only if license permits; otherwise maintain original UI.

## 9. Privacy, security and networking
- [ ] Review local HTTP server exposure, bind interface, access controls and lifecycle.
- [ ] Avoid broad cleartext traffic allowance if narrower network security config can work.
- [ ] Review backup behavior and sensitive preferences.
- [ ] Explain metadata sent to MusicBrainz/Cover Art Archive and keep online lookup opt-in.
- [ ] Review Bluetooth and nearby Wi-Fi runtime permission rationale.
- [ ] No streaming-service integrations: Spotify, TIDAL, Apple Music, SoundCloud, Amazon Music, YouTube Music or similar remain explicitly out of scope.

## 10. Device test matrix
- [ ] Samsung Galaxy S20 FE / Android 13: local playback, Bluetooth headphones, screen-off playback and route switching.
- [ ] Sony BDV-E880: DLNA discovery, 16-bit stereo 48 kHz PCM, DSP audibility, seek, short/long tracks and disconnect recovery.
- [ ] At least one Google Chromecast / Google TV Cast receiver.
- [ ] At least one Bluetooth speaker and one Bluetooth headphone, recording actual negotiated codec where accessible.
- [ ] At least one USB DAC if supported hardware is available.
- [ ] Record Android version, app commit, device firmware, route, format and test result for every test.

## Current known release blockers
1. Main commit `698c82002957ae121b0d2a761e2fd45f3251c665` passed all five main-branch CI stages in run [47520781960](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47520781960): Kotlin compilation, unit tests, Android lint, debug package assembly and verification summary.
2. MediaSessionService/MediaController lifecycle and the DSP → visualizer → DLNA PCM tap chain are present in code; service/process recreation, screen-off playback, notification controls and long-run lifecycle still need physical-device verification.
3. Sony BDV-E880: actual DSP audibility, 16-bit stereo 48 kHz playback, seeking, track transitions and disconnect/reconnect recovery remain unverified on the physical receiver.
4. Chromecast: DSP-processed AAC/MP4 export and HTTP delivery are implemented; actual receiver discovery/playback, remote controls, seek accuracy, codec compatibility and cleanup need a physical Chromecast/Google TV test.
5. Bluetooth: active codec and negotiated format reporting, plus SBC/AAC/aptX/LDAC device-matrix testing, remain incomplete.
6. UI/language/accessibility review, app upgrade/migration, release signing and store-specific billing integration remain open.
7. No release APK has been produced, by design; keep APK generation for the release-candidate stage.

## DSP robustness follow-up (2026-12-02)
- [x] Guard preamp, compressor, limiter and EQ band updates against NaN/Infinity values.
- [x] Sanitize direct assignments to public preamp/compressor/limiter properties, not only update-method calls.
- [x] Replace non-finite float decoder samples with silence before they enter the EQ/dynamics state.
- [x] Add JVM regression tests for invalid dynamics settings, EQ band values, bulk gain updates and direct property assignments.
- [ ] Verify CI result for commits `f3e24615319000efa5d8dc4915d64410d0df3237`, `711d9d1a5fa1f108b10b749723875123e27b5c37`, `8520860326f21228a1409bbfacdca8a69afb1079` and `68d6f1765c7cd8c363b13e0a693daa8cfe169c39`.
- [ ] Add end-to-end DSP signal tests for frequency response, clipping, channel isolation, parameter transitions and long-run stability.


## DLNA network resampling follow-up (2026-12-02)
- [x] Add a network-only stateful PCM resampler with fixed 48 kHz stereo PCM16 output.
- [x] Preserve local PCM pass-through; do not alter local playback sample rate in the DLNA tap.
- [x] Convert mono to dual-mono and reject multichannel input until an explicit downmix matrix is implemented.
- [x] Add tests for 44.1 kHz conversion, decoder-buffer boundary continuity, reset and fixed WAV format.
- [ ] Verify CI compilation and JVM tests for resampler commits `b9a249c017e880757d50e1a353acc8fb54eb8f4b`, `24b8ff86138c23b28377811a6e4871164c678150`, `ca0981befc78c260c51be2723fefa6856d72677e`, `abce563c8c49184e70c3f15e11712232328e7cd8`, `c9e4e3beae724ab1a9d6d371e63de4f818bd941e` and `9f535946425ae6a3e6519bb7e3e78a056d166287`.
- [x] Replace linear interpolation with a 32-tap, 1024-phase windowed-sinc FIR resampler; add passband and alias-rejection regression tests. CI and device performance/quality verification remain pending.
- [~] Add end-of-stream final-frame draining; evaluate dither/noise shaping for 32-bit/float-to-16-bit conversion.
- [ ] Measure allocations, CPU, startup latency and queue stability on Galaxy S20 FE.
- [ ] Verify 16-bit/48 kHz stereo playback, DSP audibility and long-track stability on Sony BDV-E880.


## DLNA resampler lifecycle safety (2026-12-02)
- [x] Replace direct cross-thread resampler resets from stream enable/disable, clear, flush and reset with an atomic reset request.
- [x] Apply pending resets on the audio thread immediately before resampling or finalization, without adding a blocking lock to the audio callback.
- [x] Add a regression test for stopping and restarting the DLNA stream and confirming that the new stream starts with its own first sample.
- [ ] Verify CI compilation and JVM tests for lifecycle commit `19bcf1ed2a90a5cfe286d3789739b28ff34a5c8a` and test commit `01dd7c25653a3c4ca4d6c97415f3014ffb447a1f`.
- [ ] Review stream finalization call sites and ensure all resampler operations remain serialized on the Media3 audio-processing thread.


## Polyphase FIR resampler upgrade (2026-12-02)
- [x] Replace linear interpolation with 32-tap, 1024-phase windowed-sinc polyphase FIR.
- [x] Scale cutoff against input Nyquist and output/input ratio to suppress aliases during downsampling.
- [x] Use a bounded 128-frame stereo history ring rather than retaining the entire track.
- [x] Delay output until FIR future samples are available and flush the finite stream with edge extension.
- [x] Add passband, 30 kHz alias-rejection, 192 kHz input, chunk-boundary and EOS frame-count tests.
- [ ] Verify CI compilation and JVM tests for resampler implementation commit `323cbec50f92f276b5c4e7bbe53e8361f024dbf2`, test commit `d6966991e8c6da5d43265d1eaf5c6f5e5dbab4be` and cutoff correction commit `b467a13b880c44ab5ca0504454faa90b4482d156`.
- [ ] Measure CPU, allocation rate, startup latency and long-track stability on Galaxy S20 FE.
- [ ] Verify actual 48 kHz stereo output, audible DSP effect, and no artifacts on Sony BDV-E880.


## FIR stream transition hardening (2026-12-02)
- [x] Flush the previous FIR tail before changing decoder sample rate within the same fixed-format DLNA WAV stream.
- [x] Preserve the fixed 48 kHz stereo PCM16 output format across source-rate transitions.
- [x] Adapt tap tests to FIR startup latency instead of assuming two-frame input immediately creates a network packet.
- [x] Add/retain regression coverage for queue overflow, local playback continuity, stop/restart, EOS tail delivery and 44.1-to-48 kHz transitions.
- [ ] Verify latest CI run for test correction commit `592e4cfda4e80fe706cc4f6e29b49a83ebd002ae`; prior run `0bbc707b3f97bb7f98be12e09754f6578103c82f` still failed only because the EOS test had not consumed the local Media3 output buffer.


## DLNA audio-thread allocation reduction (2026-12-02)
- [x] Write FIR output PCM16 directly into the returned byte array.
- [x] Calculate exact FIR output capacity and assert the emitted byte count matches it.
- [x] Reuse the stereo float conversion scratch buffer on the Media3 audio thread.
- [x] Pass the active frame count to the resampler so unused scratch capacity is ignored.
- [x] CI passed for direct-byte FIR output (run 86) and exact-sized FIR output allocation (run 87).
- [x] Verify CI for wide sample-rate ratio tests (run 88) and reusable scratch-buffer regression test (run 91).
- [ ] Profile allocations, CPU and garbage collection on a real Android device.
- [ ] Verify DLNA playback and long-run stability with Sony BDV-E880.


## Batched audio-engine hardening (2026-12-02)
- [~] Flatten the FIR coefficient table from 1,024 small arrays into one contiguous 32,768-value table; deterministic reset test added.
- [~] Bound decoder-to-FIR conversion scratch memory to 2,048 stereo frames and process larger decoder buffers in continuous chunks.
- [~] Add a regression test comparing chunked DLNA conversion byte-for-byte with a single-pass FIR reference.
- [~] Verify that large decoder buffers preserve the local playback PCM byte-for-byte while remote packets remain <=16 KiB and frame-aligned.
- [~] Reset FIR history after seek and same-format track transitions by requesting an audio-thread reset when queued remote packets are discarded; regression test ensures pre-seek samples do not leak into the new position.
- [~] Reuse the DSP output ByteBuffer only after Media3 has consumed it; allocate a separate buffer if the previous output is still pending, and release the reusable reference on flush.
- [~] Add 64-active-band stereo and DSP-disabled PCM pass-through tests.
- [ ] Verify compilation and all new JVM tests on CI; latest GitHub Actions run visible at this update is still run 144 on an earlier commit. No current-commit test result is available.
- [ ] Measure allocations, CPU, garbage collection and latency on Galaxy S20 FE; verify audible output and long-run stability on Sony BDV-E880.


## Consolidated hardening batch (2026-12-02)

- [~] Validate EQ preset curves at construction: at least two anchors, finite positive frequencies, finite gains, and strictly increasing anchor frequencies.
- [~] Make preset lookup return neutral gain for NaN/Infinity input instead of allowing non-finite values into interpolation.
- [~] Add built-in preset catalog tests for unique IDs, ordered anchors, finite bounded curves and invalid-curve rejection.
- [~] Expand offline artist normalization tests for punctuation, whitespace and Arabic/Persian Yeh variants.
- [~] Expand FIR tests for out-of-range input saturation, non-finite input silence, empty-chunk continuity and frame-count bounds.
- [~] Apply the same Wi-Fi/Ethernet-first, VPN/cellular-tunnel-excluding interface selection policy to both live PCM streaming and local-file DLNA serving.
- [~] Harden local-file HTTP parsing: require a valid HTTP/1.0 or HTTP/1.1 request line, enforce aggregate header limits including CRLF, and reject incomplete headers.
- [~] Extract single-byte-range parsing into a pure internal function and add tests for closed, open-ended, suffix, clamped and invalid ranges.
- [~] Guard LocalMediaHttpServer start/close against the old accept thread racing an immediate restart; wait for worker exit and refuse restart while it remains alive.
- [ ] Verify current main compilation and full JVM test suite in GitHub Actions. Latest changes are committed but no CI result is confirmed yet.
- [ ] Exercise local-file HTTP handoff, restart behavior and byte-range requests against the Sony BDV-E880 or another real DLNA renderer.


## Playback, discovery and capability-reporting hardening (2026-12-02)

- [~] Align SSDP discovery interface selection with the LAN-first policy used by DLNA HTTP servers; exclude VPN and cellular tunnel interfaces and prefer Wi-Fi/Ethernet.
- [~] Validate SSDP renderer description URLs as HTTP(S), require a host, reject embedded credentials, and cap the number of discovered locations.
- [~] Bound renderer description and SOAP XML response reads to 1 MiB and disable automatic HTTP redirects during device-description/control requests.
- [~] Remove the synthetic audio-route capability score. The UI now distinguishes Android-reported format metadata from an active negotiated format or measured acoustic quality.
- [~] Add tests for safe SSDP URL validation and honest audio-route evidence wording.
- [~] Make MediaSessionService teardown release the DLNA tap, media session and ExoPlayer independently so one cleanup failure does not block the rest.
- [~] On Media3 playback/decoder error during DLNA, invalidate the remote session, close the stream, restore local volume immediately and send best-effort SOAP Stop.
- [ ] Verify current main compilation and full JVM test suite in GitHub Actions; current HEAD has not yet been confirmed by a completed run.
- [ ] Verify Cast receiver discovery, DSP-processed AAC/MP4 playback, pause/resume, seek accuracy, disconnect/reconnect and cache-file cleanup on actual Chromecast/Google TV hardware.
- [ ] Verify Bluetooth negotiated codec reporting on supported physical devices; no codec is inferred from device brand/model.
- [ ] Verify local-file and processed-PCM DLNA playback, pause/resume/seek/track transitions and long-run reconnect behavior on Sony BDV-E880.


## CI findings and regression-test correction (2026-12-02)

- GitHub Actions runs 148 and 150 failed in an existing output-buffer reuse test. The assertion compared exact PCM samples while the processor's DSP path was enabled, so the test mixed buffer ownership with sample quantization behavior.
- The test now explicitly disables DSP for that case, isolating the intended buffer-reuse contract; the unread-buffer test remains responsible for checking that pending output is not overwritten.
- This is a test correction, not evidence that the full suite passes. The corrected test and the latest discovery/service changes still require a completed CI run on the current HEAD.
- The verification workflow now cancels obsolete runs for the same branch, avoiding a backlog of builds for earlier commits.


## Additional DSP and resampler regression coverage (2026-12-02)

- [~] Add DSP tests proving non-finite EQ/preamp/compressor/limiter controls fall back to safe defaults.
- [~] Add PCM-float tests proving NaN and infinite input samples become silence while finite samples remain intact.
- [~] Add FIR sample-rate-transition test: flush the prior rate's delayed tail before starting the new decoder-rate segment, and verify exact combined output frame count.
- [~] Reject interleaved stereo buffers with an incomplete final frame instead of silently ignoring the trailing channel sample.
- [~] Add FIR tests for incomplete stereo-frame rejection and normalized PCM16 clipping.
- [x] Current main compile, unit tests, Android lint, debug package assembly and verification summary all passed in run [47520781960](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47520781960).


## DLNA PCM HTTP request hardening (2026-12-02)
- [~] Require exact HTTP/1.0 or HTTP/1.1 request-line structure with single-space separators for the live PCM endpoint.
- [~] Reject malformed request lines, ambiguous whitespace, non-ASCII/control characters and non-CRLF line endings.
- [~] Add unit tests for GET/HEAD parsing, malformed requests and unsupported methods.
- [ ] Verify CI for commit `f0483e5c9ceda57179a4798d08e34349f4cdad67` (run [46955542219](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46955542219)).


## Latest merged reliability and localization work (2026-12-02)
- [x] Validate DLNA live-PCM HTTP header field names; reject malformed names and obsolete folded headers. PR #2 passed CI run [46956768241](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46956768241).
- [x] Complete Russian and Arabic translations for every key in the English UI map and add a locale-coverage regression test. PR #3 passed CI run [46956915380](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46956915380). Human linguistic review remains required.
- [x] Detect malformed partial PCM frames in the DLNA tap; fail only remote streaming and preserve every byte for local playback. PR #4 passed compile and JVM tests in CI run [46957126632](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46957126632).
- [ ] Verify the combined main branch after these merges in run [46957359219](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46957359219).
- [ ] Physical validation of the DLNA stream and all audio-route behavior remains open.


## Chromecast and local-media HTTP delivery (2026-12-03)

- [x] Add local-file handoff to an active Cast session, with title/artist/album metadata and a temporary tokenized HTTP endpoint. PR #7 passed CI run [46960611242](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46960611242).
- [x] Add remote pause/resume controls with localized success/failure messages. PR #8 passed CI run [46961159324](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46961159324).
- [x] Reject ambiguous HTTP request-body framing in the local media server. PR #9 passed CI run [46961615749](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46961615749).
- [x] Observe Cast session lifecycle, invalidate pending handoffs and close the temporary media server when the receiver session ends; remove the listener when the screen is disposed. PR #10 passed CI run [46961818203](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46961818203).
- [x] Combined main branch after PR #10 passed CI run [47039637970](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47039637970).
- [ ] Verify receiver discovery, local-file playback, pause/resume, disconnect/reconnect and supported container/codec combinations on physical Chromecast/Google TV hardware.
- [x] Implement DSP-processed Cast export: Media3 Transformer renders the selected local track to buffered AAC/MP4 using a separate processor created from the captured EQ, preamp, compressor and limiter settings. PR #77 and main-branch CI passed. This is a buffered transcode, not live PCM streaming.
- [ ] Validate the local HTTP server and byte-range behavior against real renderers; passing JVM tests is not a hardware compatibility claim.


## DSP verification batch (2026-12-03)
- [x] Add a one-second, 48 kHz stereo float regression test for the linked limiter: output remains finite, the configured -1 dB ceiling is respected, and the left/right amplitude ratio is preserved.
- [x] Verify the one-second stereo limiter regression in GitHub Actions run [47041368787](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47041368787).
- [x] PR #15 merged: Cast local-file serving now uses AssetFileDescriptor.createInputStream() so provider slice boundaries are honored. Android ContentResolver/provider behavior still requires device validation.


## EQ preset regression batch (2026-12-03)
- [x] Add regression coverage that built-in presets update EQ gains only and never alter master bypass, preamp, compressor or limiter settings.
- [x] Verify every built-in preset maps safely to all 64 EQ bands with finite, bounded values.
- [x] Verify preset isolation and all 64-band coverage tests in GitHub Actions run [47041935677](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47041935677).


## Audio library discovery hardening (2026-12-03)
- [x] Move the audio-extension catalogue into a reusable, unit-testable discovery component instead of rebuilding the set for every file.
- [x] Traverse SAF folders iteratively and close each parent cursor before querying child directories, avoiding recursive cursor nesting and stack growth on deep folder trees.
- [x] Add tests for case-insensitive extensions, MIME-based discovery, unknown formats and false-positive rejection.
- [x] Verify scanner refactor compilation and JVM unit tests in GitHub Actions run [47042381278](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47042381278).
- [ ] Test folder traversal, permission revocation and provider failures against multiple real SAF providers before declaring broad folder compatibility.


## SAF provider fault isolation (2026-12-03)
- [x] Isolate SAF query/cursor failures to the affected directory so one inaccessible folder does not abort discovery for the rest of the selected tree.
- [x] Ignore blank document IDs/names and deduplicate audio document IDs during traversal.
- [x] Keep diagnostic logging limited to the exception class; do not log user file names, document IDs or content URIs.
- [ ] Verify permission revocation, cursor failures and partial provider outages with instrumented tests and real Android SAF providers.


## Latest verified feature batch (2026-12-05)

- [x] PR #74: add a post-DSP, read-only 32-band ambient visualizer processor and Compose visualizer. The service audio chain is `DSP → visualizer → DLNA PCM tap`, so analysis observes the processed signal without changing PCM. PR CI run [47494835381](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47494835381) and main CI run [47496154467](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47496154467) passed. Flash is optional and permission-gated; camera permission is only used for torch control. Actual phone/flash behavior still needs device testing.
- [x] PR #76: add validated, versioned custom EQ preset save/load/delete with Unicode names, 1–64 bands and safe frequency/gain/Q bounds. Applying a preset updates bands atomically and recalculates headroom. Main CI run [47501495365](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47501495365) passed.
- [x] PR #77: add DSP-processed Chromecast export using Media3 Transformer, AAC in MP4, isolated DSP processor snapshots, local HTTP file delivery and session cleanup. PR CI run [47519930329](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47519930329) and main CI run [47520781960](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47520781960) passed. Physical receiver playback remains open.
- [ ] Physical route testing remains the next evidence gate: Sony BDV-E880 DLNA, Chromecast/Google TV, Bluetooth codecs, ambient visualizer/flash and screen-off service behavior.


## Latest verification (2026-12-05, PR #79)
- [x] Fix Chromecast resource cleanup on Compose screen disposal by reading the latest server/export-file state in `DisposableEffect` via `rememberUpdatedState`; PR #79 passed all five verification stages in run [47532161433](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47532161433).
- [x] Merge PR #79 at commit `0500ce67c72610fb57caf9ddff0649a9c192ef75`; main-branch CI run [47534086832](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/47534086832) passed all five stages: Kotlin compilation, unit tests, Android lint, debug package assembly and verification summary.
- [ ] Physical Chromecast receiver discovery, playback, seek, disconnect/reconnect and resource cleanup remain unverified on hardware.
