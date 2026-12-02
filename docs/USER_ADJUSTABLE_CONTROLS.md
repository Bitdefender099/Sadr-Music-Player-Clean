# Nova AI User-Adjustable Controls Standard

This is a product-wide UI rule, not a DSP-only rule.

## Core rule
Every user-adjustable numeric parameter must provide both:
- A visual control suited to the parameter (slider, knob, stepper, or equivalent).
- A directly editable numeric field beside or immediately below that control.

Changing either control updates the same underlying value. Numeric entry must support precise decimal values where meaningful.

## Required behavior
- Show the unit (dB, Hz, kHz, ms, %, ratio, seconds, etc.) and the permitted minimum/maximum.
- Validate typed input against the parameter's real range. Do not silently accept NaN, infinity, or out-of-range values.
- Preserve partial decimal typing while the field has focus. Commit valid values on change/submit/focus loss; restore the last valid value for invalid or incomplete input.
- Use sensible decimal precision per parameter. Do not force integer-only input for fractional values.
- Keep slider/knob position and numeric text synchronized.
- Provide reset/default behavior for complex tuning groups where appropriate.
- Persist user preferences where expected, and restore them when the app is reopened.
- Use a consistent premium dark visual treatment and accessible labels.
- Boolean choices remain switches or checkboxes; they do not need numeric fields. Enumerated choices remain selectors unless they expose a numeric parameter.

## Scope
Apply this standard to every adjustable parameter across the app, including audio/DSP, playback behavior, library/display preferences, network/DLNA tuning, and future features. It is not limited to the equalizer.

## Playback position
The seek bar is a navigation control rather than a settings parameter. A future precise seek-time entry may be added separately, but it does not replace the seek bar.

## Audio mute behavior
When the Android media stream volume reaches zero during active playback, pause at the current position. Resume only if the app itself paused playback because of zero volume and the media volume later becomes nonzero. Explicit user pause/stop commands cancel automatic resume. Never restart the track from the beginning for this behavior.
