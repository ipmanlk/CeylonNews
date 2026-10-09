# AGENTS.md — Android app

Native Android client for Ceylon News, Kotlin and Jetpack Compose. Package
`xyz.navinda.ceylonnews`; minSdk 28, targetSdk 36, compileSdk 37; AGP 9, Kotlin
2, Gradle 9 and JDK 21 (pinned in `mise.toml`).

## Commands

```bash
make android-build     # debug APK
make android-test      # JVM unit tests
make android-lint      # spotlessCheck, lintDebug and verifySourceRules
make android-format    # apply formatting
make android-release   # release bundle (AAB)
make android-run       # install the debug app on a device
```

## Modules

- `app/` — screens, view models, navigation, widget and the Hilt graph.
- `core/designsystem/` — tokens and reusable Compose components. UI only; never
  imports `core:data` or app code.
- `core/data/` — Room, Retrofit, repositories and paging. Never imports UI.

`ArchitectureTest` enforces these boundaries. View models expose state;
repositories own data sources.

## Video embeds

Article videos render inside the article. Direct media files play through
Media3; YouTube links play through `android-youtube-player`, a wrapper around
YouTube's official IFrame player. Facebook and Vimeo ship no native Android
player, so their official IFrame page renders in `ProviderEmbedPlayer`, the one
WebView the source rules allow.

## Source rules

`verifySourceRules` walks the Go and Kotlin sources and bans legacy web
platforms (WebView and friends), unfinished work markers, ticket/date/author
references in comments, `!!`, `lateinit` outside tests and destructive Room
migrations. A deliberate exception needs a reason in `source-rules.allow`.

## Release

Signing material lives outside the repository at
`~/.config/openapps-sign/openapps.jks`, with an optional `keystore.properties`.
Environment variables (`OPENAPPS_KEYSTORE_FILE`, `OPENAPPS_KEY_ALIAS`,
`OPENAPPS_KEYSTORE_PASSWORD`, `OPENAPPS_KEY_PASSWORD`, `OPENAPPS_STORE_TYPE`)
take precedence. Never commit credentials. Without material the bundle builds
unsigned. The version comes from `version.properties`; the version code is
`major * 10000 + minor * 100 + patch`.

Release builds run R8 with resource shrinking. AGP's default rules and the
dependencies' consumer rules cover the keep requirements, so
`proguard-rules.pro` stays empty until a narrow rule is needed.

## Git ignore

Never commit `.gradle/`, `.kotlin/`, `build/`, `local.properties`,
`keystore.properties`, `*.jks` or `*.keystore`.