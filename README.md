# Ceylon News

Your daily aggregator for Sri Lankan news. The backend is Go and the Android app
is a native Kotlin app built with Jetpack Compose.

## Project Structure

```
CeylonNews/
├── api/       # Go backend: HTTP API, scraper scheduler, browser-api service
└── mobile/    # Native Android app (Kotlin + Jetpack Compose, Gradle)
```

## Prerequisites

- Go 1.25+ (pinned in `api/mise.toml`)
- JDK 21 (pinned in `mobile/mise.toml`) and the Android SDK with `ANDROID_HOME` set, for building the app
- Docker, for running the `browser-api` service and the API together

## Building

All builds use the Makefile at the repo root:

```bash
# Android app
make android-build     # Debug APK
make android-test      # JVM unit tests
make android-lint      # Formatting, lint and source-rule gates
make android-format    # Apply formatting
make android-release   # Release bundle (AAB)
make android-run       # Install the debug app on a device

# Backend API
make api-build         # Production binary
make api-dev           # Run the development server
make api-test          # Unit tests
make api-test-race     # Tests with the race detector
make browser-api-test  # Browser service tests (no Chrome required)
```

Building the app needs the Android SDK. On a machine without one, the API
targets still work on their own.

## Backend API

```bash
cd api
cp .env.example .env

# Start the headless-browser service (required by browser = true sources)
docker compose -f docker-compose.dev.yml up browser-api -d

# Run the API against your local .env
make api-dev
```

Or run the whole stack in Docker:

```bash
cd api
docker compose -f docker-compose.dev.yml up
# API on :8080, browser-api on :8000
```

See [`api/AGENTS.md`](api/AGENTS.md) for configuration and the scrape pipeline
controls, and [`api/sources/SPEC.md`](api/sources/SPEC.md) for source configs.

## Android App

```bash
cd mobile
./gradlew :app:assembleDebug   # Debug APK
./gradlew testDebugUnitTest    # JVM unit tests
```

See [`mobile/AGENTS.md`](mobile/AGENTS.md) for the build gates, module layout
and conventions.

### Release Build Setup

Signing material lives outside the repository at
`~/.config/openapps-sign/openapps.jks`, with an optional
`~/.config/openapps-sign/keystore.properties`:

```properties
storeFile=~/.config/openapps-sign/openapps.jks
storeType=jks
keyAlias=your-key-alias
storePassword=your-store-password
keyPassword=your-key-password
```

The `storeFile` line is optional and defaults to `openapps.jks`; `keyPassword`
defaults to `storePassword`. Environment variables (`OPENAPPS_KEYSTORE_FILE`,
`OPENAPPS_KEY_ALIAS`, `OPENAPPS_KEYSTORE_PASSWORD`, `OPENAPPS_KEY_PASSWORD`,
`OPENAPPS_STORE_TYPE`) take precedence. Without signing material the release
bundle builds unsigned, which is enough for local checks but not for publishing.

The app version comes from `mobile/version.properties`, so bumping those numbers
is the only release step.

## Technologies

- Go, SQLite (FTS5 via `modernc.org/sqlite`), Goose migrations
- Python + Flask + undetected-chromedriver for JS-rendered sources
- Kotlin, Jetpack Compose, Hilt, Room, Paging 3, Coil, Media3

## Links

- [Google Play](https://play.google.com/store/apps/details?id=xyz.navinda.ceylonnews&hl=en)
- [Issue tracker](https://github.com/ipmanlk/CeylonNews/issues)
- [Source code](https://github.com/ipmanlk/CeylonNews)