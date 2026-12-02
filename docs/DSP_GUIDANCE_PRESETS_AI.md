# Nova AI DSP Guidance, Equalizer Presets, and Smart Tuning

## Product goal

Make Nova AI understandable to a first-time listener without hiding advanced controls from experienced listeners. Every non-obvious audio option must explain, in plain language, what it changes, what the listener may hear, when to use it, and any trade-off or compatibility limitation.

This document is an implementation specification. It does not claim that the UI, presets, or AI tuner are already implemented.

## 1. Help system for every setting

Each setting should have a small info/help affordance next to its label. Tapping it opens a concise explanation with these fields:

1. **What it does:** one plain-language sentence.
2. **What you may hear:** the audible effect, without promising a guaranteed improvement.
3. **When to use it:** practical situations.
4. **Possible downside:** distortion, clipping, latency, battery use, incompatibility, or no audible benefit where relevant.
5. **Recommended starting point:** conservative default, clearly marked as a suggestion rather than a universal best value.

Provide a short beginner description by default and an optional “Technical details” expansion. Use Persian and English first, then all supported locales. Help text must be localized, accessible to TalkBack, and not rely on color alone.

### Required DSP help topics

- **DSP master switch:** enables/disables Nova AI's processing chain. Explain that turning it off bypasses effects, not the player or output connection.
- **Preamp:** adjusts overall level before EQ. Explain that positive EQ boosts can cause clipping; lowering preamp creates headroom. Give a safe starting example, not a fixed universal value.
- **Parametric EQ band:** center frequency controls *where* the change happens; gain controls *how much* boost/cut; Q controls *how wide or narrow* the affected frequency range is. Explain bass, mids, presence, and treble in everyday language.
- **Band enable/bypass:** temporarily removes one band from the sound without deleting its values.
- **Reset band / reset all:** explain the difference and require confirmation for reset-all.
- **Output gain / volume normalization:** distinguish source loudness matching from system volume; do not silently raise dangerous listening levels.
- **Limiter / true-peak limiter:** reduces peaks that exceed the ceiling; explain that it can prevent digital clipping but heavy limiting can reduce dynamics and is not a substitute for sensible gain staging.
- **Resampling quality:** explain conversion between sample rates; higher quality can use more CPU/battery and may not be audible on every source/output chain.
- **Dither / noise shaping:** explain only matters when reducing bit depth; it is not an “enhance sound” switch and should not be presented as a general quality booster.
- **Crossfade / gapless:** clearly distinguish overlap between tracks from gapless playback. Default crossfade off to honor the no-overlap preference; gapless may remain enabled where supported.
- **ReplayGain / loudness normalization:** explain track/album gain and preamp interaction, clipping prevention, and that tags may be missing or inaccurate.
- **Stereo width / balance / mono:** explain compatibility and phase risks for width effects; balance is left/right level, mono combines channels.
- **Bluetooth codec / sample rate:** explain codec selection is negotiated by Android, phone, and headphones; Nova AI cannot force a codec the hardware does not support.
- **DLNA output:** explain that the renderer receives a network stream and that DSP effects only apply if the DLNA processing pipeline actually processes the audio. Never imply local DSP affects Sony playback until decoded DSP output is implemented and verified.
- **USB bit-perfect / direct USB:** explain bit-perfect bypasses some processing; EQ, resampling, volume processing, and bit-perfect goals may conflict. Availability depends on Android version, USB DAC, and driver path.
- **Hi-Res / DSD:** explain source format support does not guarantee the entire output path preserves that format. DSD native/DoP and PCM fallback must be reported accurately for the actual device/output.
- **Buffer / latency:** explain stability vs responsiveness and that too-small buffers may cause clicks/dropouts.
- **AI/Smart tuning:** explain what signals are used, what is changed, what remains untouched, and how to undo.

## 2. Equalizer presets

Add a visible preset selector above the 64-band parametric editor. Include at minimum:

- Flat / Neutral
- Rock
- Pop
- Jazz
- Classical
- Hip-Hop
- Electronic / EDM
- Acoustic
- Vocal / Podcast
- Bass Boost
- Treble Clarity
- Lounge / Soft
- Custom

Preset behavior:
- Presets are starting curves, not claims that one curve is objectively best.
- Selecting a preset updates the EQ gains and relevant preamp/headroom safely.
- Selecting a preset after manual edits must ask whether to replace the current curve, or provide an undo action.
- “Custom” appears when the user changes any preset parameter manually.
- Store preset curves as versioned data, not scattered UI constants.
- Avoid excessive bass/treble boosts. Apply conservative gain limits and calculate headroom to reduce clipping.
- Do not change output route, Bluetooth codec, bit-perfect mode, or unrelated playback settings when a tone preset is selected.
- Provide “Save as my preset”, rename, delete user preset, and restore built-in presets.
- Explain each preset with a short description and intended listening use. Example: Rock gives drums and guitars more impact; Vocal emphasizes intelligibility; Classical aims to preserve natural balance and dynamics. These are starting points, not genre detection.

## 3. Smart AI tuning

Expose an obvious “Smart Tune (AI)” action with two modes:

### A. Quick Smart Tune (offline, deterministic)
A first implementation can run locally without network access. It should use a transparent recommendation engine based on:
- selected output route (phone speaker, wired/USB, Bluetooth, DLNA),
- selected listening goal (balanced, clearer vocals, stronger bass, softer treble, more detail),
- selected headphone/speaker profile if the user chooses one,
- current preset and EQ state,
- measured/known technical constraints (supported sample rate/format only when actually available).

It must not claim to measure room acoustics, headphone frequency response, hearing, or the user's ears unless a real supported measurement is performed. If no device profile or measurement exists, say it is a general starting suggestion.

### B. Advanced AI (future, optional)
A future model-backed tuner may analyze user-approved listening feedback or measured calibration data. It must be opt-in, disclose whether audio or metadata leaves the device, minimize data, and work without uploading music files. No cloud AI dependency should be added until privacy, connectivity, cost, and provider availability are decided.

### User flow
1. User selects a goal (e.g. “clearer vocals”, “more bass”, “balanced”, “reduce harsh treble”).
2. Nova AI shows the proposed changes before applying them: preset/curve, preamp, limiter, and any output-specific changes.
3. Explain each meaningful change in plain language, e.g. “A small cut in low bass to reduce muddiness; a gentle presence lift to make vocals easier to hear.”
4. Show expected trade-offs and a warning if clipping risk remains.
5. Apply only after user confirmation.
6. Provide one-tap Undo and Restore previous settings.
7. Never alter volume to unsafe levels, disable clipping protection, change output route, or enable network access without consent.

### Feedback loop
After listening, offer optional simple feedback: “better / worse / no difference” and a few targeted choices. Use feedback to refine local suggestions only with user consent. Do not label this as machine learning if it is only a rules-based recommender.

## 4. Accessibility and clarity

- Every technical term has a simple explanation and an optional deeper explanation.
- Use consistent terms across Persian and English; preserve common technical labels in parentheses where helpful (Preamp, Gain, Q, DSP).
- Include “Recommended” only when based on a stated reason; never imply universal settings.
- Add a beginner mode that simplifies the screen without removing access to advanced controls.
- Use meaningful units (Hz/kHz, dB, Q, ms, kHz, bit) and show valid ranges.
- Numeric entry and slider must stay synchronized; invalid input must be rejected with a clear message.
- Include reset/undo for all consequential changes.

## 5. Validation and testing

- Unit-test every preset curve, gain limit, headroom calculation, and serialization migration.
- Verify that switching presets does not modify playback route or unrelated settings.
- Test help text and RTL layout in Persian, plus English and each shipped locale.
- Verify no preset causes clipping on representative signals; test limiter behavior and audible pumping.
- Compare Smart Tune recommendations against the user's explicit goal and explainability requirements.
- Test local playback and Bluetooth separately from DLNA. Do not advertise DSP-on-DLNA until the renderer receives the processed stream and real hardware testing confirms it.
- Test with Sony BDV-E880 for DLNA transport separately; its supported formats and sample rates must be discovered/reported, not assumed.
- Add regression tests for crossfade remaining off by default and gapless behavior remaining independent.

## 6. Suggested delivery sequence

1. Localized help model and reusable help UI.
2. Built-in preset data, preset selector, safe headroom handling, undo, and save-custom-preset.
3. Offline Smart Tune with transparent rule-based recommendations and explicit preview/confirmation.
4. Broader per-setting help across output, library, network, and advanced audio settings.
5. Optional measured/device-specific calibration only after supported measurement paths exist.
6. Optional cloud/model-backed AI only after privacy and service decisions are approved.

## 7. Honest capability labels

Use “Smart Tune (offline)” for the deterministic local recommender. Reserve “AI calibration” for a real model or measurement-backed feature. Never claim the app has listened to, analyzed, or calibrated a headphone/speaker when it has not.
