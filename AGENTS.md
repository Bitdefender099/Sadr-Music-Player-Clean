# AGENTS.md

## Project identity and architecture
- Product name: **Nova AI — Smart Music & DLNA Player**.
- The intended product foundation is the pinned upstream Rhythm project, not a replacement player.
- Preserve Rhythm's existing screens, navigation, themes, skins, visualizers, and playback behavior unless the task explicitly asks for a change.
- Keep Nova-specific integration isolated and avoid fragile text replacements in large upstream files, especially `MainActivity.kt`.
- Do not duplicate existing Rhythm DSP, EQ, Cast, or playback components. Extend the existing implementation.
- Do not claim device-level Sony DLNA or Chromecast validation unless it was actually performed on hardware.

## Build and test commands

### Repository root (current checkout)
- The repository root currently has **no Gradle Wrapper** (`gradlew` / `gradle/wrapper` are absent). Therefore `./gradlew assembleDebug` cannot currently run from the root.
- CI installs Gradle 8.11.1 and uses:
  - Build: `gradle :app:assembleDebug --stacktrace`
  - Unit tests: `gradle :app:testDebugUnitTest --stacktrace`
  - Kotlin compile: `gradle :app:compileDebugKotlin --stacktrace`
  - Lint: `gradle :app:lintDebug --stacktrace`
- If a Gradle Wrapper is added to the root in a future change, prefer the wrapper equivalents, including `./gradlew assembleDebug` and `./gradlew testDebugUnitTest`.

### Nova APK built from upstream Rhythm (GitHub Actions workflow)
- The workflow checks out Rhythm at pinned commit `e50a20ca4ee748ee941dc0e86701810eba5ca68e` into `upstream/`.
- Run commands from `upstream/` after applying `scripts/patch_rhythm.py`:
  - Unit tests: `./gradlew testGithubDebugUnitTest --stacktrace`
  - APK: `./gradlew assembleGithubDebug --stacktrace`
- The workflow uses Java 17 and the upstream project's own Gradle Wrapper and version catalog. Do not assume the root project's Gradle/Kotlin versions apply to upstream Rhythm.

## Toolchain versions
- Root Android Gradle Plugin: **8.10.1**.
- Root Kotlin Android and Compose plugins: **2.2.0**.
- Root CI Gradle: **8.11.1**.
- Java/JDK: **17**.
- Android compile SDK: **35**; min SDK: **26**; target SDK: **35**.
- Upstream Rhythm has its own pinned toolchain; inspect `upstream/gradle/wrapper/gradle-wrapper.properties` and `upstream/gradle/libs.versions.toml` before changing its versions.

## Kotlin and Android coding rules
- Match the Kotlin style, package structure, Compose conventions, and dependency versions of the module being edited.
- Keep Compose UI state lifecycle-aware; collect flows with the project's established lifecycle-aware APIs.
- Keep Android framework and network operations off the main thread. Use structured coroutines and cancel work when the owning lifecycle ends.
- Handle nullable platform values and network/device failures explicitly. Do not swallow failures that should be visible to the user or tests.
- Keep audio processing real-time safe: avoid blocking, allocations, locks, and network I/O in audio callbacks.
- Preserve DSP signal order and ensure local and DLNA output use the intended processed PCM path. Never silently substitute raw source-file streaming for processed audio.
- Keep PCM format, sample rate, channel count, bit depth, and byte order explicit. Add regression tests for conversions and stream lifecycle behavior.
- Do not change saved user settings or default audio behavior as a side effect of UI work.
- Add or update unit tests for new logic and bug fixes. Do not weaken, skip, or delete tests merely to obtain a green CI run.
- Run the narrowest relevant tests first, then the full module test/build/lint gates when possible.
- Report exactly which commands ran and whether they passed. Distinguish CI verification from real-device testing.
- Do not commit generated build outputs, local secrets, signing credentials, or private properties.

## Scope and compatibility
- Keep the existing Rhythm UI intact by default; add requested controls in the established locations and visual language.
- Preserve launcher icon assets unless the task explicitly requests an icon change.
- Keep translations natural and complete across menus, dialogs, notifications, errors, and setting descriptions. Verify RTL layout when changing Persian resources.
- Avoid adding paid services, account dependencies, or proprietary APIs without explicit approval.
