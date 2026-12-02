# NavaYar AI: Smart Library and Consent Design

## Product identity
- Launcher name: **نوایار AI • DLNA**
- Brand: **نوایار AI**
- English descriptor: **AI Music Player • DLNA**
- Visual direction: smoked-glass adaptive icon, deep navy/purple background, luminous violet/cyan waveform and musical note.
- Startup: short branded Compose splash animation before the player UI.

## Library identity model
The current file name is only a fallback label, never the artist identity.
Each track should retain:
- source URI and filename
- embedded title, artist, album and album-artist tags
- recognized recording ID (ISRC/MusicBrainz ID when available)
- canonical artist ID and display name
- album/release ID and cached cover path
- recognition confidence, source and user-confirmed override

Group artists by canonical artist ID, not by raw tag text. Normalize whitespace, punctuation and Persian/Arabic character variants for search, but do not merge artists solely because their names look similar. Keep an alias table and allow a user correction to override bad tags. A correction should apply to the selected track or explicitly selected group, not silently rewrite every track with a similar name.

## Recognition pipeline
1. Read local tags first. This is free, offline and does not upload audio.
2. If the user has separately enabled online recognition, create a short audio fingerprint/sample from the selected track and submit only the minimum required sample to a configured recognition provider.
3. Resolve the provider result to a canonical recording and artist identity.
4. Ask the user to confirm uncertain matches. High-confidence confirmed matches can be cached locally and reused offline.
5. Never replace the original file tags automatically. Store corrected identity in the app's own library database; provide an optional explicit "write tags to files" action later.

A real catalogue-backed fingerprint service is required for broad recognition of commercial songs. Do not claim offline AI recognition unless an on-device model/catalogue is actually bundled. Keep provider credentials on a backend; never embed private API secrets in the APK.

## Cover-art pipeline
1. If an embedded cover exists, use it first.
2. If absent and the user has enabled cover downloads, search by canonical release/album identity, not filename alone.
3. Prefer MusicBrainz release/release-group metadata and Cover Art Archive artwork.
4. Download a bounded thumbnail, validate MIME type and size, then cache it in app-private storage with a stable release ID.
5. Reuse the cached cover offline. Do not redownload unless the user requests refresh.
6. If no reliable album match exists, show a tasteful generated placeholder instead of attaching an unrelated image.

## Consent and data controls
Every online feature is independent and defaults OFF:
- Online song recognition
- Automatic album-cover lookup/download
- Use mobile data for downloads (separate switch; default OFF)
- Optional background batch lookup (default OFF)

Before first use, explain what is sent, why it is sent, and approximate data usage. Offer "only when I tap Identify" and "automatic for unknown tracks" modes. Include pause/cancel, clear cached metadata/covers, and forget individual incorrect matches. Local tag reading and local artist grouping remain available when all online options are OFF.

## Current implementation status
- Added a custom adaptive launcher icon and app label.
- Added a short branded splash animation.
- Added embedded title/artist/album tag reading.
- Added artist filtering based on embedded tags and moved folder scanning to an IO dispatcher.
- Online fingerprint provider, canonical identity database, album-art download/cache and their consent settings are not yet implemented. These must be added as real working features, not decorative switches.

## Provider notes
- MusicBrainz offers a public metadata API; non-commercial use is free, requests must be limited to one per second, and a meaningful User-Agent is required.
- Cover Art Archive exposes release and release-group front-cover endpoints and thumbnail sizes.
- ACRCloud documents fingerprint-based identification and a 14-day trial; production pricing is quoted after contacting sales. Its HMAC secret must not be placed in the Android client.
- AudD offers a 300-request trial where available; its published entry plan is USD 5/month for 1,000 requests. This may be difficult to pay for from some regions, so provider integration must remain replaceable.

## References
- https://musicbrainz.org/doc/MusicBrainz_API
- https://musicbrainz.org/doc/Cover_Art_Archive/API
- https://docs.acrcloud.com/reference/identification-api/identification-api
- https://audd.io/pricing/
