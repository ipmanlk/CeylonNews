# AGENTS.md - Ceylon News

## Project Structure

- `api/` - Go backend API (module: `ipmanlk/cnapi`)
- `mobile/` - Native Android app (Kotlin + Jetpack Compose, Gradle)

## Build Commands

All builds use the Makefile at repo root:

```bash
# Backend API
make api-build      # Production binary
make api-dev        # Run development server
make api-test       # Run tests
make browser-api-test  # Browser service tests (no Chrome needed)

# Android App
make android-build      # Debug APK
make android-test       # JVM unit tests
make android-lint       # Formatting, lint and source-rule gates
make android-format     # Apply formatting
make android-release    # Release bundle (AAB)
make android-run        # Install the debug app on a device
```

## API (Go)

### Database Driver

This project uses **modernc.org/sqlite** — a pure Go SQLite driver with built-in FTS5 support. No CGo or build tags required.

### Development

**Local dev (requires browser-api service):**
```bash
cd api
# Copy and configure env
cp .env.example .env
# Start browser-api first (Docker)
docker compose -f docker-compose.dev.yml up browser-api -d
# Run dev server
make api-dev
```

**Docker dev (full stack):**
```bash
cd api
docker compose -f docker-compose.dev.yml up
# API on :8080, browser-api on :8000
```

**Hot reload with Air:**
```bash
cd api
air  # uses .air.toml config
```

### Entry Point

- `api/cmd/server/main.go` - Server entry point
- `api/internal/app/app.go` - Application initialization

### Dependencies

- SQLite with FTS5 (via modernc.org/sqlite — pure Go, no CGo)
- Goose for migrations
- Browser API service for JS-rendered pages

## Mobile (Android)

### Prerequisites

- Android Studio / Android SDK (`ANDROID_HOME` set)
- JDK 21 (pinned in `mobile/mise.toml`)

### Setup

```bash
cd mobile
./gradlew :app:assembleDebug
```

### Modules

- `app/` - Compose UI, navigation, widgets and the Hilt application graph
- `core/designsystem/` - Tokens and Compose components
- `core/data/` - Room database, Retrofit client, repositories and paging
- `tools/` - Icon generation and the source-rule allowlist

### Dependencies

- **Kotlin** and **Jetpack Compose** with Hilt, Room, Paging 3, DataStore
- **Coil** for images and **Media3** for inline video
- **Retrofit** and **kotlinx.serialization** for the API client
- Phosphor Icons and bundled Inter, Malithi Web and Noto Sans Tamil fonts

### Release Builds

Signing material lives outside the repository at
`~/.config/openapps-sign/openapps.jks`, with an optional
`~/.config/openapps-sign/keystore.properties` supplying the alias and passwords.
Environment variables (`OPENAPPS_KEYSTORE_FILE`, `OPENAPPS_KEY_ALIAS`,
`OPENAPPS_KEYSTORE_PASSWORD`, `OPENAPPS_KEY_PASSWORD`, `OPENAPPS_STORE_TYPE`)
take precedence. Never commit keystore credentials. The app version comes from
`mobile/version.properties`, so bumping those numbers is the only release step.

## Key Conventions

- API uses structured logging (slog) with JSON format in production
- Database migrations run automatically on startup
- Scheduler handles periodic news scraping (configurable via env)
- Browser API service required for scraping JS-heavy sites
- Comments describe the current code in plain, present-tense language. Never put
  plan or decision numbers, document names, ticket or issue numbers, PR or commit
  references, author names or dates in a comment. `TODO`, `FIXME` and
  commented-out code are banned. The `verifySourceRules` Gradle task enforces this
  in `mobile/` and `api/`.