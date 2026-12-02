# Nova AI Localization and Market Plan

## Evidence and limits

This plan uses public storefront and chart observations for Symfonium and Neutron as market signals, not as country-level sales reports.

- Symfonium has public chart visibility across many countries. Recent public chart trackers show grossing/category-chart presence in France, Germany, the United Kingdom, the United States and Canada, and free-chart presence in Australia, Japan, Brazil and India. Other chart observations include Italy, Saudi Arabia and Czechia.
- Public chart position is not a download count and does not prove how many users paid in that country.
- Neutron's public Google Play listing reports 100K+ downloads and 21K+ reviews, but does not publish a country-by-country breakdown of paid purchases.
- Neutron's public storefront language list is a useful localization benchmark: Traditional Chinese, Simplified Chinese, Korean, Japanese, Vietnamese, Thai, German, Italian, Indonesian, Malay, Dutch, French, English, Spanish, Greek, Russian, Portuguese, Hungarian, Serbian, Polish, Arabic and Turkish.
- Symfonium translations are community-maintained through Weblate; translation coverage changes over time.

## Proposed Nova AI language coverage

Keep the product identity unchanged in every locale:
- Product name: Nova AI
- Tagline: Smart Music & DLNA Player

### Release 1: essential launch languages

| Locale | Language | Reason |
|---|---|---|
| en | English | Global fallback and international storefront |
| fa | Persian | Existing primary UI |
| de | German | Strong public Symfonium grossing-chart signal |
| fr | French | Strong public Symfonium grossing-chart signal |
| es | Spanish | Broad international coverage |
| pt-BR | Brazilian Portuguese | Brazil appears in public chart observations |
| ja | Japanese | Japan appears in public chart observations |
| zh-CN | Simplified Chinese | Large language market and Neutron benchmark |
| zh-TW | Traditional Chinese | Neutron benchmark |
| ko | Korean | Neutron benchmark |
| ru | Russian | Neutron benchmark and broad regional reach |
| ar | Arabic | Neutron benchmark and RTL support requirement |
| tr | Turkish | Neutron benchmark |

### Release 2: expanded audiophile-player coverage

- it: Italian
- nl: Dutch
- pl: Polish
- vi: Vietnamese
- th: Thai
- id: Indonesian
- ms: Malay
- el: Greek
- hu: Hungarian
- sr: Serbian

This gives Nova AI coverage comparable to the language set publicly listed by Neutron, while adding Brazilian Portuguese as an explicit regional locale and retaining Persian.

## Implementation requirements

1. Do not add locale folders containing translations while leaving the Compose UI hard-coded in Persian. That would create a false claim of localization.
2. Move every user-facing Compose string, validation/error message, playback status, accessibility label and notification string into Android string resources.
3. Add translated `values-<locale>` resource directories for the release language set. Use `values-b+zh+Hans` / `values-b+zh+Hant` or Android-compatible locale directory naming consistently.
4. Use Android's per-app language support (Android 13+) and a visible in-app language selector. Persist the selected locale and apply it without changing the device language.
5. Provide proper right-to-left layout for Persian and Arabic. Test mirrored navigation, alignment, number formatting, mixed Latin text, album metadata and DSP numeric fields.
6. Keep technical audio terms consistent. Where translation harms clarity, retain the common term and add a concise localized explanation.
7. Never translate the Nova AI brand or the exact tagline.
8. Add screenshot-based QA for each locale, especially long German/French labels, CJK font rendering, Arabic/Persian RTL and Serbian/Greek text.
9. Ship only translations reviewed by a fluent speaker. Machine-generated first drafts must be marked for review.

## Important current-code observation

The current Compose screen uses Kotlin translation dictionaries for English, Persian, Russian and Arabic rather than Android string resources. This provides in-app language switching today, but it is not yet the scalable Android localization architecture described above. A UI-wide migration to resource bundles and Android per-app locale APIs remains a release-quality improvement.

## Public references

- Symfonium public Google Play chart/download tracker: https://appdashboard.app/app/app.symfonik.music.player
- Symfonium chart observations across countries: https://www.appbrain.com/app/symfonium%3A-music-player-cast/app.symfonik.music.player
- Neutron Google Play listing and public download/review count: https://play.google.com/store/apps/details?id=com.neutroncode.mp
- Neutron public language list: https://apps.apple.com/us/app/neutron-music-player/id766858884
- Symfonium translation contribution guide: https://docs.symfonium.app/wiki/other/help-translating-symfonium/


## Implementation update (2026-12-02)

The current Compose build now defaults to English and offers English, Persian, Russian and Arabic in an in-app language selector. The selection is persisted independently of the Android system language. Persian and Arabic use RTL layout direction. The current translation dictionaries cover the static `tx(...)` interface strings, including the player, library, DLNA status, DSP guidance and EQ preset descriptions. Dynamic playback/search errors and item counts have language-specific formatting.

This is an initial implementation, not the final localization architecture:
- Strings currently live in Kotlin maps rather than Android `strings.xml` resource bundles.
- Russian and Arabic are machine-drafted and require fluent human review.
- The four-language selector is the only currently implemented locale set. Other languages in the market plan are not yet available.
- Screenshot QA is still required for RTL alignment, mixed Latin technical terms, long translated labels and font coverage.

The next localization engineering step is to migrate the dictionaries to Android resource bundles and use Android's per-app locale APIs where appropriate, while retaining the English-first default and in-app language choice.


## Optional album artwork lookup

Nova AI now displays embedded artwork from the selected audio file. If the user explicitly enables **Online album artwork**, and only when no embedded cover is available, the app may query MusicBrainz and Cover Art Archive. Results are cached locally. The setting is off by default; disabling it prevents future online lookup. Track audio is never uploaded for this artwork lookup.


## Optional artist identity matching

The first offline pass now normalizes the common Moein, Hayedeh and Ebi aliases from either the embedded artist tag or the filename. For the selected track only, the user may separately enable online matching. When enabled, Nova AI sends the track title (or filename if no title tag exists) to MusicBrainz and caches a returned artist name per track URI only when MusicBrainz reports a match score of at least 90. The toggle is off by default. Audio files and audio samples are never uploaded.

This is metadata-based matching, not acoustic fingerprint recognition. Full offline fingerprinting and confidence-scored identity resolution remain future work.
