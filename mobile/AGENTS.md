# AGENTS.md - Ceylon News Android App

## Overview

Native Android app for Sri Lankan news aggregation, built with Kotlin and
Jetpack Compose. The app reads the Go API in `../api/`.

- **Package**: `xyz.navinda.ceylonnews`
- **Platform**: Android only
- **Min SDK**: 28
- **Target SDK**: 36 (compile SDK 37)
- **Build**: AGP 9.x, Kotlin 2.x, Gradle 9.x, JDK 21 (pinned in `mise.toml`)

## Project Structure

```
mobile/
├── app/                    Compose UI, navigation, widget and app graph
│   ├── src/main/java/...    Screens, view models, platforms and DI
│   ├── src/main/res/        Strings, themes, launcher icon and widget layouts
│   └── proguard-rules.pro   Release keep rules
├── core/designsystem/       Tokens and reusable Compose components
├── core/data/               Room, Retrofit, repositories and paging
├── tools/                   Icon generator and the source-rule allowlist
├── build.gradle.kts         Shared build configuration and source rules
└── version.properties       major/minor/patch feeding versionName/versionCode
```

The version code is `major * 10000 + minor * 100 + patch`, so bumping
`version.properties` is all a release needs.

## Commands

```bash
cd mobile

./gradlew :app:assembleDebug     # Debug APK
./gradlew :app:installDebug      # Install on a device
./gradlew testDebugUnitTest      # JVM unit tests
./gradlew spotlessCheck          # Formatting
./gradlew spotlessApply          # Apply formatting
./gradlew lintDebug              # Android lint
./gradlew verifySourceRules      # Comment and source rules over Kotlin and Go
./gradlew :app:bundleRelease     # Release bundle (AAB)
```

From the repo root, the same commands are wrapped by the `android-*` Makefile
targets.

## Architecture

- `app` depends on `core:designsystem` and `core:data`.
- `core:designsystem` is UI only and must not import `core:data` or app code.
- `core:data` owns persistence and networking and must not import UI.
- View models expose state to Compose; repositories own data sources.
- The architecture boundaries are enforced by `ArchitectureTest`.

## Source Rules

`verifySourceRules` walks the repository root and checks both the Kotlin sources
and the Go backend. It bans in comments: unfinished-work markers, ticket-shaped
references, ownership/date markers and planning references. It also bans legacy
web-platform references, coroutine hygiene violations, `!!`, `lateinit` (outside
tests) and destructive Room migrations. Allowlisted exceptions need a
human-readable reason in `tools/source-rules.allow`.

## Release Builds

Signing material lives outside the repository at
`~/.config/openapps-sign/openapps.jks`, with an optional
`~/.config/openapps-sign/keystore.properties` supplying the alias and passwords.
Environment variables (`OPENAPPS_KEYSTORE_FILE`, `OPENAPPS_KEY_ALIAS`,
`OPENAPPS_KEYSTORE_PASSWORD`, `OPENAPPS_KEY_PASSWORD`, `OPENAPPS_STORE_TYPE`)
take precedence. Without signing material the release bundle builds unsigned,
which is enough for local checks but not for publishing.

Release builds enable R8 with resource shrinking and the optimized default keep
rules plus `app/proguard-rules.pro`. The AndroidX, Kotlin, Retrofit, OkHttp,
Room, Hilt, Coil and Media3 artifacts ship their own consumer rules, so this file
stays empty until a narrow rule is needed. The merged library Baseline Profiles
are packaged into the bundle; a generated app profile can be added later with a
macrobenchmark module.

## Icons

Launcher artwork is generated from Phosphor icons under `tools/` (needs node,
also pinned in `mise.toml`). Adaptive icon
resources live in `app/src/main/res/mipmap-anydpi/` and reference the per-density
`ic_launcher_foreground.png` files and the `@color/ic_launcher_background`
background. The emblem must stay inside the central 66dp of the 108dp
foreground or a round mask clips it.

## Git Ignore

Do not commit: `.gradle/`, `.kotlin/`, `build/`, `local.properties`,
`keystore.properties`, `*.jks` and `*.keystore`.