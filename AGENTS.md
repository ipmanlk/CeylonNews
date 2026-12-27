# AGENTS.md

Ceylon News aggregates Sri Lankan news in a native Android app. The app reads a
bundled source catalog, fetches and extracts publisher pages on device, and
stores feed, article and reading state locally.

- `app/` — Kotlin and Jetpack Compose app: screens, view models, navigation,
  widget, background work and Hilt.
- `core/designsystem/` — tokens and reusable Compose components.
- `core/data/` — Room store, catalog updates, feed sessions, article service and
  cleanup.
- `core/ingest/` — pure Kotlin recipe loading and checks, the list and article
  engine, timelines and network policy.
- `tools/sources/` — recipe authoring and release tools: show, try, walk, check,
  bundle, sign and verify.
- `build-logic/` — typed convention plugins shared by the Gradle modules.
- `sources/` — publisher recipes, shared tables, the recipe schemas and the
  publish log.

Package `xyz.navinda.ceylonnews`; minSdk 28, targetSdk 36, compileSdk 37; AGP 9,
Kotlin 2, Gradle 9 and JDK 21 (pinned in `mise.toml`).

`ArchitectureTest` enforces the module boundaries. View models expose state;
repositories own data sources. `core/designsystem` never imports `core:data` or
app code, and `core:data` never imports Compose.

## Commands

Everything runs through the Makefile at the repo root. `make help` lists the
targets.

```bash
make sources-build      # build a recipe bundle preview under build/sources-preview/
make sources-release    # increment once and verify a signed catalog release locally
make android-build      # debug APK
make android-compile    # compile the app Kotlin without packaging
make android-check      # formatting and source-rule checks
make android-test       # JVM unit tests
make android-lint       # formatting, lint and source-rule gates
make android-format     # apply formatting
make android-release    # release bundle (AAB)
make android-run        # install the debug app on a device
make android-device-test # instrumentation tests on a connected device
```

## Browser rendering

The Activity-hosted source renderer is the only extraction path that imports
`android.webkit`. It keeps the browser offscreen, applies `ResourcePolicy`, and
stops work when the Activity backgrounds. The existing provider embed player
uses official IFrame pages for video sources. Both exceptions need reasons in
`source-rules.allow`.

## Source rules

`verifySourceRules` is a hard gate over Kotlin sources. It bans unfinished work
markers, ticket/date/author references in comments, `!!`, `lateinit` outside
tests and destructive Room migrations. WebView use is restricted to the source
renderer and the existing provider embed player. Fix the code; never weaken the
gate.

Comments describe the present code in plain language, with no plan numbers,
ticket references, author names or dates. Keep a change inside the module it
belongs to.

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
