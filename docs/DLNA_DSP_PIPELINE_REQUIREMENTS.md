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

The current local ExoPlayer path creates a `ParametricEqAudioProcessor` and installs it through `DefaultAudioSink.Builder.setAudioProcessors(arrayOf(dsp))`. Therefore local Android playback can use this processor.

The current DLNA path is different: `MainActivity.kt` creates `LocalMediaHttpServer(resolver, track.uri)`, obtains a URL, and passes that URL to `DlnaDiscovery.setAvTransportUri(...)`. `LocalMediaHttpServer` reads the original `ContentResolver` URI. This serves the source file unchanged. The local ExoPlayer AudioSink is not in this DLNA data path. Consequently, local DSP settings do not currently affect DLNA audio.

Do not describe DLNA DSP as implemented until this data path has actually been replaced and verified.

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

As of this audit, local playback has an ExoPlayer AudioProcessor path, but DLNA serves the original source URI. The DLNA processed-audio pipeline described above is a required implementation task and is **not yet implemented or verified**. Do not claim otherwise in release notes or the UI.
