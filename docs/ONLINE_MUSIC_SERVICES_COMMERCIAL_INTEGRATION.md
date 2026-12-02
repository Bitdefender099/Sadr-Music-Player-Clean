# Nova AI: Online Music Services and Commercial Integration Plan

## Product goal

Nova AI is an offline-first player with a separate online-services area. Users may browse supported providers, authorize their own accounts, and use service-approved playback without Nova AI collecting provider passwords. Provider playback is independent of the local-file DSP path unless the provider explicitly permits audio processing.

## Current implementation in the app

- An Online Music Services dialog lists TIDAL, Apple Music, SoundCloud, Spotify, Amazon Music and YouTube Music.
- Each provider entry explains its current integration constraints.
- The action opens the provider's official website. This is a safe fallback, not an in-app OAuth connection and not an integrated streaming player.
- No provider passwords, cookies or access tokens are collected by this directory UI.
- Provider readiness is deliberately not represented as "connected".

## Provider assessment

| Provider | Current public developer route | Commercial product assessment | Nova AI decision |
|---|---|---|---|
| TIDAL | Official API and Android Kotlin SDK; OAuth 2.1 including authorization-code/PKCE | Most promising candidate, subject to app registration, credential issuance, applicable plan/tier, playback permissions and written commercial approval | Prioritize first |
| Apple Music | Apple Music API and MusicKit Android SDK; developer token plus user authorization | Possible, but requires Apple Developer Program membership, Media Services key, user-token handling and compliance with MusicKit terms | Prioritize after TIDAL |
| SoundCloud | API, OAuth 2.1 + PKCE, public track playback/Widget | SoundCloud's public help page says APIs generally cannot be used commercially; public API credentials require review | Do not ship commercial API playback without written permission |
| Spotify | Web API and Web Playback SDK; Premium needed for full playback | Spotify's current developer documentation says streaming applications may not be commercial and Spotify content must not be altered | Do not build commercial in-app streaming/DSP integration without written approval |
| Amazon Music | Web API currently closed beta; Login with Amazon | Requires Amazon business contact, service enablement and product review/certification | Wait for invitation and approval |
| YouTube Music | No public third-party full-catalog playback API for a standalone player | Do not scrape private endpoints, extract streams or bypass official clients | Official-service handoff only |

## Security architecture for real account linking

1. Register Nova AI as a developer application with each provider.
2. Use Authorization Code + PKCE for mobile user authorization where supported.
3. Use verified HTTPS app links or a provider-approved redirect URI. Verify the OAuth `state` value and PKCE verifier.
4. Never ask users to type provider passwords into Nova AI. Authentication occurs on the provider's authorization page or SDK.
5. Do not ship client secrets or private signing keys in the APK. Keep confidential credentials on a controlled backend.
6. Store only the minimum user tokens required, encrypted at rest. Prefer Android Keystore-backed encryption for device-held secrets.
7. Refresh tokens safely, handle single-use refresh tokens where required, and support provider disconnect/revocation.
8. Request only the scopes needed for the feature. Explain each scope before consent.
9. Respect subscription tier, territory, age, content restrictions, rate limits, attribution and provider branding requirements.
10. Add remote feature flags so a provider can be disabled if its approval is suspended or API terms change.

## Audio and DSP separation

- Local files and licensed provider streams are different sources with different rights.
- Provider audio must remain in its original form where the provider's policy requires it. For example, Spotify's current policy prohibits altering Spotify content.
- Do not route provider audio through Nova AI EQ, recording, downloading, caching or DLNA relay unless the provider's written terms explicitly allow that operation.
- The app should show the active source and whether Nova AI DSP is available for that source.
- DLNA forwarding of subscription streams is not assumed to be permitted. It requires provider terms and explicit receiver/output approval.

## Release gate

A provider is not considered integrated until all of the following are true:
- Developer credentials are issued for Nova AI's real package/application identity.
- Commercial distribution and the intended territories are approved in writing where required.
- OAuth and token lifecycle are implemented and security-reviewed.
- Catalog/search/library/playback functions are implemented using official SDK/API routes.
- Subscription, region and entitlement errors are handled.
- Attribution and branding requirements are satisfied.
- The implementation passes provider review and physical-device tests.

## Official references checked

- TIDAL authorization: https://developer.tidal.com/documentation/api-sdk/api-sdk-authorization
- TIDAL developer platform: https://developer.tidal.com/documentation
- SoundCloud API guide: https://developers.soundcloud.com/docs
- SoundCloud public API commercial restrictions: https://help.soundcloud.com/hc/en-us/articles/115003446727-SoundCloud-Public-APIs
- Spotify Web Playback SDK and commercial restrictions: https://developer.spotify.com/documentation/web-playback-sdk/tutorials/getting-started
- Spotify Developer Policy: https://developer.spotify.com/policy
- Apple Music API: https://developer.apple.com/documentation/applemusicapi/
- Apple Music Android user-token handling: https://developer.apple.com/documentation/applemusicapi/user-authentication-for-musickit
- Amazon Music developer program: https://developer.amazon.com/docs/music/landing_home

## Current limitation

The app currently provides official-service handoff links only. No TIDAL, Apple Music, SoundCloud, Spotify or Amazon account is connected inside Nova AI yet. Real integration cannot be completed responsibly until the developer credentials, approved redirect URIs and commercial permissions exist.
