# Ceylon News

Your daily aggregator for Sri Lankan news. A Go backend scrapes and serves the
articles; a native Kotlin app built with Jetpack Compose reads them.

## Layout

- `api/` — Go API, scraper scheduler and the browser-api service.
- `mobile/` — Android app (Kotlin and Jetpack Compose, Gradle).

## Prerequisites

- Go 1.25+ (`api/mise.toml`)
- JDK 21 and the Android SDK with `ANDROID_HOME` set, for the app
- Docker, for the browser-api service and the full stack

## Build

All targets run from the repo root.

```bash
# Backend
make api-build         # production binary
make api-dev           # development server
make api-test          # tests, no network
make browser-api-test  # browser service tests, no Chrome

# Android
make android-build     # debug APK
make android-test      # JVM unit tests
make android-lint      # formatting, lint and source-rule gates
make android-release   # release bundle (AAB)
```

## Backend

```bash
cd api
cp .env.example .env

# Sources marked browser = true need the headless-browser service
docker compose -f docker-compose.dev.yml up browser-api -d

make api-dev
```

Or run the whole stack in Docker:

```bash
cd api
docker compose -f docker-compose.dev.yml up   # API :8080, browser-api :8000
```

## Android

```bash
cd mobile
./gradlew :app:assembleDebug
```

## Release

Signing material is kept outside the repository; see
[`mobile/AGENTS.md`](mobile/AGENTS.md). The app version comes from
`mobile/version.properties`.

## Docs

- [`api/AGENTS.md`](api/AGENTS.md) — backend commands, layout and pipeline.
- [`api/sources/SPEC.md`](api/sources/SPEC.md) — source configuration.
- [`mobile/AGENTS.md`](mobile/AGENTS.md) — app modules, gates and release.

## Technologies

- Go, SQLite (FTS5 via `modernc.org/sqlite`), Goose migrations
- Python, Flask and undetected-chromedriver for JS-rendered sources
- Kotlin, Jetpack Compose, Hilt, Room, Paging 3, Coil, Media3

## Links

- [Google Play](https://play.google.com/store/apps/details?id=xyz.navinda.ceylonnews&hl=en)
- [Issue tracker](https://github.com/ipmanlk/CeylonNews/issues)
- [Source code](https://github.com/ipmanlk/CeylonNews)