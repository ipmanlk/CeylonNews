# AGENTS.md - Ceylon News API

## Module

Module path: `ipmanlk/cnapi`
Go version: 1.25+ (pinned in `mise.toml`)

## Database

This project uses **modernc.org/sqlite** — a pure Go SQLite driver (no CGo required).
FTS5 full-text search is built in by default, so no build tag is needed.

## Project Structure

```
api/
├── cmd/server/main.go      # Application entry point
├── internal/
│   ├── app/app.go          # App initialization & lifecycle
│   ├── api/                # HTTP handlers, middleware, routes
│   ├── config/             # Environment config loading
│   ├── database/           # Database migrations & stores
│   ├── fetcher/            # HTTP + browser API clients
│   ├── model/              # Data models
│   ├── scheduler/          # Periodic scraping scheduler
│   ├── scraper/            # Source config & article scraping
│   └── service/            # Business logic layer
├── pkg/                    # Public packages (httpx)
├── sources/                # News source configs (YAML)
└── browser-api/            # Python service for JS-rendered pages
```

## Development

### Local Dev (requires browser-api service)

```bash
cd api

# 1. Copy and configure environment
cp .env.example .env

# 2. Start browser-api first (Docker)
docker compose -f docker-compose.dev.yml up browser-api -d

# 3. Run dev server
make api-dev
```

### Docker Dev (full stack)

```bash
cd api
docker compose -f docker-compose.dev.yml up
# API on :8080, browser-api on :8000
```

### Hot Reload with Air

```bash
cd api
air  # uses .air.toml config
```

### Testing

```bash
cd api
go test -v ./...

# Run specific package
go test -v ./internal/scraper
```

## Database

- SQLite with FTS5 extension (via modernc.org/sqlite — pure Go, no CGo)
- Migrations run automatically on startup using Goose
- Migration files in `internal/database/migrations/`
- While the v2 API is unreleased, change the schema by editing the existing
  migrations and resetting the database instead of adding new migration files
- Data directory: `api/data/` (gitignored)

## Source Configuration

News sources are defined in `sources/*.yaml`. See `sources/SPEC.md` for full specification.

Key points:
- Each source has a unique `id` (kebab-case, never change)
- Sources support multiple languages (`en`, `si`, `ta`)
- Pipeline: Discovery → Extraction → Validation → Transformation → shared cleanup → content gate
- Discovery types: `rss` or `html`
- Browser flag for JS-rendered pages
- YAML anchors (`&defaults`, `<<: *defaults`) for shared config across languages

Example source structure:
```yaml
id: daily-mirror
name: Daily Mirror

languages:
  - language: en
    max_items: 5
    discovery:
      type: rss
      url: https://www.dailymirror.lk/rss/...
    extraction:
      browser: true
```

## Browser API Service

The `browser-api/` directory contains a Python service for scraping JavaScript-heavy sites.
It needs Python 3.11 (pinned in `browser-api/mise.toml`).

- Required for sources with `browser = true`
- Runs as a separate Docker service
- Endpoint: `http://browser-api:8000` (internal) or `http://localhost:8000` (local dev)

## Scrape Pipeline Control

Headless Chrome is the only part of the pipeline that can exhaust a small host, so it is
bounded at three levels. A misconfiguration in one layer cannot let Chrome run wild:

1. **Worker pool (queue).** `SCHEDULER_HTTP_WORKERS` and `SCHEDULER_BROWSER_WORKERS` bound how
   many sources are scraped at once. Each worker processes one source's articles in order.
2. **Client cap.** `FETCHER_BROWSER_MAX_CONCURRENCY` is a hard ceiling on browser fetches in
   flight, regardless of the pool size; the scheduler's browser workers are capped to match.
   Transient failures are retried `FETCHER_BROWSER_MAX_ATTEMPTS` times with backoff, honouring
   `Retry-After`.
3. **Service limit.** `browser-api` runs one Chrome behind a semaphore
   (`BROWSER_MAX_CONCURRENCY`), queues at most `BROWSER_MAX_QUEUE` requests before answering
   `503` + `Retry-After`, and closes Chrome after `BROWSER_IDLE_SHUTDOWN_SECONDS` of quiet.
   Compose applies `mem_limit`/`cpus`/`shm_size`/`pids_limit` to the container.

Practical guidance: leave `BROWSER_MAX_CONCURRENCY` and `SCHEDULER_BROWSER_WORKERS` at 1 on a
small VPS. Scaling up multiplies memory, not just throughput.

## Key Conventions

- **Logging**: Structured logging (slog) with JSON format in production
- **Config**: Environment-based via `.env` file
- **Scheduler**: Periodic news scraping (configurable via `SCHEDULER_ENABLED` and `SCHEDULER_SCRAPE_INTERVAL`)
- **Error handling**: Return errors up the stack, log at appropriate level
- **Context**: Pass `context.Context` for cancellation/timeouts
- **Comments**: Describe the current code in plain, present-tense language. Never
  put plan or decision numbers, document names, ticket or issue numbers, PR or
  commit references, author names or dates in a comment. `TODO`, `FIXME` and
  commented-out code are banned. The `verifySourceRules` Gradle task (run from
  `mobile/`) enforces this for Go and Kotlin.

## Environment Variables

See `.env.example` for all options. Key ones:

```bash
# Database
DB_DRIVER=sqlite
DB_DSN=./data/db.sqlite

# Fetcher
FETCHER_BROWSER_API_URL=http://localhost:8000
FETCHER_HTTP_TIMEOUT=15s
FETCHER_HOST_MAX_CONCURRENCY=2
FETCHER_HOST_MIN_SPACING=250ms
FETCHER_RETRY_MAX_ATTEMPTS=3
FETCHER_RETRY_BASE_BACKOFF=500ms

# Scheduler
SCHEDULER_ENABLED=true
SCHEDULER_SCRAPE_INTERVAL=1h
SCHEDULER_HTTP_WORKERS=4
SCHEDULER_BROWSER_WORKERS=1
SCHEDULER_RETENTION_DAYS=90
SCHEDULER_JITTER=5m
SCHEDULER_BACKOFF_BASE=15m
SCHEDULER_BACKOFF_MAX=6h
SCHEDULER_COVERAGE_MINIMUM=6

# HTTP Server
HTTP_HOST=0.0.0.0
HTTP_PORT=8080
HTTP_RATE_LIMIT_PER_MINUTE=240
HTTP_TRUST_PROXY=false

# Logging
LOG_LEVEL=info
LOG_FORMAT=json
```
