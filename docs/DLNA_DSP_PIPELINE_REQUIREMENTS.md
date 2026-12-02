# Nova AI: DSP-Processed DLNA Output Requirement

## Non-negotiable product requirement

Every enabled Nova AI audio-processing control must affect every output path that Nova AI claims to support, including:
- Android local playback
- Bluetooth headphones and speakers, through Android's local playback path
- DLNA / UPnP renderers, including the Sony BDV-E880

DLNA must **not** simply expose the original music file when DSP is enabled. The renderer must receive audio that has already passed through the same active DSP settings used by local playback.

The distinction is:
- Preset selection changes the EQ curve only. It must not silently change DLNA discovery, transport, Bluetooth codec negotiation, USB routing, or unrelated settings.
- The shared DSP configuration and processing engine must affect the audio samples delivered to every output path.

## Current implementation audit (2026-12-02)

The local ExoPlayer audio sink installs the processors in this order:

`ParametricEqAudioProcessor -> DlnaPcmTapAudioProcessor`

The tap therefore receives PCM after the current shared DSP stage. It accepts PCM 16-bit and float, converts the network copy to interleaved signed 16-bit little-endian PCM, and places bounded packets in a queue. The original PCM continues to the Android audio sink for local/Bluetooth output.

For processed DLNA, MainActivity starts the local ExoPlayer decoder at the selected track and position, enables the tap, mutes the local player output to prevent double playback, and exposes the tapped PCM through `DlnaPcmHttpServer` as a live WAV stream. The WAV response uses connection-close framing and a streaming-size sentinel because the exact decoded PCM byte count is not known in advance. The renderer receives this generated WAV URL, not the original source URI.

The server handles HEAD capability probes separately from GET streaming. If the renderer disconnects or the PCM stream cannot start, the tap is disabled, its queue is cleared, and local phone playback volume is restored. This prevents a disconnected receiver from leaving the ExoPlayer audio thread blocked indefinitely.

**Implementation status:** the decoded -> DSP -> PCM tap -> WAV HTTP path exists in code. It is not yet validated on the Sony BDV-E880. Do not describe it as physically tested or production-compatible until the acceptance tests below pass.

## Required DLNA processing architecture

1. Read/decode the selected source file using Android-supported decoders into PCM frames. Support seek, cancellation, track changes, and bounded memory use.
2. Feed decoded PCM through a reusable DSP engine configured from the same live settings model as local playback. Do not create a separate EQ curve or a second set of user-facing values for DLNA.
3. Apply the active processing chain in a defined order. At minimum: input gain/preamp, 64-band parametric EQ, enabled tone/dynamics effects, true-peak protection where implemented, then output gain and format conversion. The exact order must be documented and consistent across output paths.
4. Convert the processed PCM into a format the selected renderer actually advertises in its UPnP ConnectionManager Sink protocol list. Do not assume that every renderer accepts WAV, FLAC, MP3, or a particular sample rate/bit depth.
5. Serve the processed output from a local HTTP endpoint with correct MIME type, Content-Length or supported streaming semantics, HEAD and byte-range handling where possible, and stable data for the duration of playback.
6. Publish the processed stream URL and accurate DIDL-Lite protocolInfo to the renderer, then issue Play. Preserve DLNA transport controls and handle stop, pause, resume, seek, track change, and cleanup.
7. Keep the renderer's accepted format and encoding visible in diagnostics. If no safe output format is supported, explain the incompatibility instead of silently falling back to the untouched source file.

## Sony BDV-E880 considerations

- Discover and inspect the actual Sink protocols reported by the receiver at runtime.
- The user's prior listening tests found 16-bit / 48 kHz PCM playback usable, while 16-bit / 96 kHz produced noise in their setup. Treat 48 kHz as a conservative candidate, not a universal guarantee.
- Do not hardcode an unsupported MIME type. Select only a format confirmed by the renderer's advertised protocols and validate by actual playback testing.
- The receiver must get processed PCM (or a correctly encoded lossless/lossy derivative of processed PCM), not the original URI.
- A successful UPnP Play response proves only that the command was accepted. It does not prove that audio was decoded, processed, or rendered correctly.

## Shared DSP state and live changes

- EQ presets, manual 64-band edits, Preamp, DSP master enable, and other implemented DSP controls must update a single shared configuration.
- When a user changes a setting during DLNA playback, the processed stream must reflect the new configuration. If the chosen renderer/streaming strategy cannot safely update an active stream, Nova AI must deliberately restart/rebuffer at the current track position and explain the brief interruption. Never pretend the active DLNA stream changed when it did not.
- Preset application changes only the parameters belonging to that preset (normally EQ band gains and a documented safe preamp value). It must not alter renderer selection, transport state, Bluetooth codec, USB mode, or unrelated DSP modules.
- Manual changes after a preset should mark the current curve as Custom without losing the ability to reselect a preset.
- DSP bypass must be explicit and must bypass the processing chain for all output paths consistently.

## Performance, fidelity, and safety

- Use bounded buffers and streaming/chunked processing; do not load entire long tracks into RAM.
- Avoid unnecessary lossy transcoding. Prefer a renderer-supported PCM/lossless format when reliable; otherwise use the best compatible format and disclose the conversion.
- Maintain sample/channel alignment and correct WAV/container headers if using a file-backed stream.
- Ensure seek and HTTP byte-range behavior is consistent with the encoded stream. If true seeking is not supported, disable it honestly in the DLNA UI rather than reporting false position.
- Prevent clipping after EQ boosts using headroom and a limiter where implemented. Do not promise bit-perfect output after DSP: EQ and other processing necessarily change samples.
- Battery/CPU load, startup delay, and temporary storage must be measured on real devices.

## Acceptance tests

1. Play the same source locally and through DLNA with Flat and verify the DLNA path is processed by the shared engine (not the raw URI).
2. Select a strong Bass Boost preset. Confirm that the Sony output changes audibly and that the renderer connection and selected device remain unchanged.
3. Change one EQ band while DLNA is playing. Confirm that the stream updates or that a documented restart/rebuffer occurs at the correct position.
4. Turn DSP off. Confirm that all processing is bypassed on both local and DLNA paths.
5. Set Preamp to a negative value and confirm the DLNA output level changes accordingly.
6. Test actual advertised formats and sample rates with the Sony BDV-E880. Verify listening output, not only successful SOAP responses.
7. Test pause/resume, stop, seek, next track, app backgrounding, network interruption, and cleanup.
8. Confirm that Bluetooth and local output continue using the same shared DSP settings.

## Honest release status

- Local playback has an ExoPlayer DSP AudioProcessor path.
- Processed DLNA is implemented in code using a PCM tap and live WAV HTTP server; it is **not yet physically verified** on the Sony BDV-E880.
- The DLNA network tap now performs actual stateful linear-interpolation resampling to fixed 48 kHz, stereo, signed PCM16. Mono input is duplicated to stereo; inputs with more than two channels fail the remote stream rather than using an undocumented downmix. Source-rate changes are handled by resetting the interpolation segment while keeping the WAV output format fixed. The local playback buffer remains pass-through and is not resampled by this network-only stage. Linear interpolation is a functional first implementation, not yet the final high-quality anti-aliasing resampler; downsampling quality, dithering/noise shaping and CPU cost still require dedicated work and measurement. The resampler now has an explicit end-of-stream drain that pads the final held sample to the rounded output frame count.
- Live WAV sentinel handling, HTTP connection-close behavior, HEAD probing and disconnect cleanup need real-device validation.
- DLNA seek/restart behavior, same-format track transitions, mid-track DSP changes, background playback, and network interruption recovery require further acceptance testing. A sample-rate or channel-count change during a live response currently triggers safe remote-stream failure and local-audio recovery; it does not yet perform an automatic stop-and-restart with a new WAV header.
- The Compose screen performs defensive cleanup on disposal: it disables the PCM tap, clears queued packets, closes its HTTP server, and restores local volume. This covers Activity recreation/removal while the playback service remains alive; abrupt process death can still prevent a receiver-side SOAP Stop.
- The UI now exposes dedicated DLNA Pause/Resume controls mapped to AVTransport Pause/Play. The Stop control immediately disables the tap, clears the queue, closes the server and restores local volume, then sends AVTransport Stop best-effort so an unresponsive renderer cannot delay local audio recovery.
- An Activity-side overflow monitor checks the tap independently of the HTTP worker. This covers the case where a slow renderer blocks the socket writer and prevents that worker from promptly observing queue overflow. On overflow, the UI stops the remote session best-effort and restores local playback. This is software-level recovery logic, not proof of receiver/network recovery on hardware.
- A successful UPnP Play response is not evidence that the receiver rendered the expected processed audio.


## Live WAV format-change guard (2026-12-02)

The PCM tap snapshots the active sample rate and channel count when DLNA streaming is enabled. If the decoder later calls `configure()` with a different sample rate or channel count while that WAV response is active, the tap marks the remote stream failed, clears queued packets, and disables network tapping. It still passes the new PCM through to Android's local audio sink. This is intentionally conservative: a WAV response cannot safely change its format after its header has been sent. A JVM regression test verifies the failure flag and continued local PCM output. Automatic DLNA stop-and-restart at the new track/seek position remains future work; no hardware compatibility is claimed.


## Fixed-format DLNA resampling (2026-12-02)

The network-only PCM tap now converts decoded post-DSP PCM to a fixed 48 kHz, stereo, signed 16-bit little-endian stream. A dedicated stateful linear interpolator carries fractional phase and the previous sample across decoder-buffer boundaries. It accepts mono or stereo input, sanitizes non-finite float samples, and rejects multichannel input rather than guessing a downmix. The local playback path continues to receive the original PCM bytes. JVM tests cover 44.1 kHz conversion, packet-boundary continuity, reset behavior, float conversion and bounded-queue overflow. These tests are committed but CI has not yet been observed for this series. Linear interpolation is an initial functional resampler, not a claim of audiophile-grade conversion; a band-limited polyphase/FIR resampler and dithering remain future work. No Sony hardware playback has been verified.


## DLNA end-of-stream sample drain (2026-12-02)

The resampler tracks input and output frame counts per source-rate segment. When the decoder signals end-of-stream, `finish()` emits any remaining frame(s) by holding the final sample so the total output length matches the rounded duration-based target for the fixed 48 kHz stream. The PCM tap queues this tail without blocking; if the bounded queue cannot accept it, remote streaming fails safely and local playback is unaffected. JVM tests cover 44.1, 48 and 96 kHz lengths, one-frame input, idempotent finish, chunk-boundary continuity and tap-level tail delivery. CI and Sony hardware playback remain unverified.

### Safe resampler lifecycle reset (2026-12-02)

- Stream enable/disable, clear, flush and reset operations now request a resampler reset through an atomic flag rather than mutating the stateful resampler from a UI/lifecycle thread.
- The audio thread consumes that request immediately before its next resampler operation. This avoids cross-thread mutation without adding a blocking lock to the audio callback.
- A regression test covers stopping and restarting the DLNA tap and verifies that the next network buffer begins from the new stream's first sample.
- The test and source change are committed, but GitHub Actions did not report a workflow run for these commits. Compilation and test execution therefore remain unverified.

### Polyphase FIR resampler upgrade (2026-12-02)

- Replaced the network-path linear interpolator with a 32-tap, 1024-phase windowed-sinc FIR resampler.
- The cutoff is scaled to the input Nyquist frequency and the output/input rate ratio. For downsampling this attenuates content above the 24 kHz Nyquist limit of the fixed 48 kHz output before decimation.
- A bounded 128-frame stereo ring buffer retains only the recent input history needed by the FIR; decoder buffers are not accumulated for the duration of a track.
- Output generation waits until future FIR samples are available. At end-of-stream, edge extension flushes the delayed output to the rounded target frame count instead of inserting a zero tail.
- Added passband, 30 kHz alias-rejection, 192 kHz input, chunk-boundary and exact-EOS-count tests.
- Important: the code and tests are committed, but GitHub Actions has not yet been verified for these commits. Frequency-response thresholds are regression tests, not a substitute for listening/measurement on the Galaxy S20 FE and Sony BDV-E880. CPU, allocation, and latency measurements remain open.

### Decoder sample-rate transitions and FIR startup latency (2026-12-02)

- When the decoder changes sample rate while the same live DLNA WAV response remains open, the resampler now flushes the previous segment's delayed FIR tail before resetting its history and processing the new rate. This prevents losing the last delayed samples of the old segment.
- The emitted bytes remain one fixed-format 48 kHz, stereo, signed PCM16 little-endian stream. The old-segment tail is concatenated before the new-segment body.
- FIR filtering has an intentional startup group delay: a packet is not emitted until the required future samples exist. Tests that previously expected a packet after only two or three input frames were updated to feed enough frames to cover this delay.
- The tap tests now also verify queue overflow while preserving local playback, stop/restart reset, end-of-stream tail delivery, and a 44.1 kHz to 48 kHz decoder transition.
- CI initially exposed six outdated short-buffer expectations. After adapting those tests, one remaining failure was only the Media3 test contract: the local output buffer had not been consumed before asserting `isEnded()`. That test was corrected in commit `592e4cfda4e80fe706cc4f6e29b49a83ebd002ae`; its verification run is pending.

### FIR packet allocation and audio-thread scratch reuse (2026-12-02)

- The FIR encoder now writes PCM16 little-endian bytes directly into its owned output array instead of writing to a temporary `ByteBuffer` and extracting another array.
- The process output frame count is calculated before allocation from the FIR look-ahead condition. The output array is sized to the exact number of frames; a runtime invariant checks that the FIR writes exactly that amount.
- The 48 kHz stereo float conversion buffer in `DlnaPcmTapAudioProcessor` is now reused on the Media3 audio-processing thread. It grows only when a larger decoder callback arrives. The resampler receives the active frame count explicitly, so stale capacity beyond the current input is never processed.
- These changes reduce temporary objects and repeated float-array allocation. They do not change the local playback PCM path or the fixed DLNA wire format.
- CI run 86 passed the first direct-byte-output change. CI run 87 passed exact-sized FIR output allocation. Wider sample-rate and scratch-reuse regression tests were added afterward and remain subject to their own CI result.
- This is allocation reduction, not yet a measured CPU or garbage-collection benchmark. Device profiling and Sony playback validation remain outstanding.

- Follow-up CI verification completed: run 88 passed the 10-rate exact-output-allocation regression test, and run 91 passed the reusable stereo scratch-buffer regression test along with the project unit suite. See [run 88](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46933830292) and [run 91](https://github.com/Bitdefender099/Sadr-Music-Player-Clean/actions/runs/46933872821).


## Batched audio-engine hardening (2026-12-02)

The current network-only resampler is a 32-tap, 1024-phase windowed-sinc FIR that emits fixed 48 kHz stereo PCM16 little-endian. Its coefficient table is now a single contiguous array rather than 1,024 separate phase arrays. The PCM tap converts large decoder callbacks in bounded 2,048-frame chunks using a reusable stereo scratch array. A regression test compares chunked output with a single-pass FIR reference and another verifies that the local playback copy is byte-for-byte identical for a 100,000-frame decoder buffer.

Seeking and same-format track changes clear queued remote packets and now also request an audio-thread FIR reset. This prevents old pre-seek filter history from affecting the first samples after the seek. The request is atomic; the resampler itself remains confined to the Media3 audio-processing thread.

The shared DSP processor also reuses its direct output buffer only after the previous output has been consumed. If the previous output is still pending, it allocates a separate buffer rather than overwriting memory owned by the downstream sink. Flush releases the reusable-buffer reference. A zero-processing path copies PCM bytes unchanged when all DSP stages are inactive. New tests cover buffer lifecycle, all 64 active EQ bands, stereo symmetry, and disabled-DSP PCM preservation.

These changes are committed, but the latest GitHub Actions run visible at the time of this update remains run 144 on an earlier commit. The new source and tests are therefore **not yet CI-verified**. No performance benchmark or Sony BDV-E880 hardware validation is claimed.
