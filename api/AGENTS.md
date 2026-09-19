# AGENTS.md — API

Go backend for Ceylon News: the HTTP API, the scraper scheduler and the
browser-api service. Module `ipmanlk/cnapi`, Go 1.25+ (pinned in `mise.toml`).

## Commands

```bash
make api-dev           # run the server against api/.env
make api-test          # tests, no network
make api-lint          # gofmt, go vet, staticcheck
make api-test-race     # tests with the race detector
make api-reset-db      # delete the local DB and rebuild it
make api-build         # production binary

make api-test-integration   # live source tests, needs browser-api
make source-test SRC=bbc    # one source by id, needs browser-api
```

## Layout

- `cmd/` — server and operational commands (reset-db, content-rerun,
  image-audit, smoke).
- `internal/api` — HTTP handlers and middleware.
- `internal/scraper` — source config loading, discovery, validation and
  transformation.
- `internal/fetcher` — HTTP and browser-api clients, trafilatura extraction.
- `internal/content` — shared cleanup, block conversion and the quality gate.
- `internal/database` — migrations and stores.
- `internal/scheduler` — periodic scraping and retention.
- `sources/` — one YAML per news source; see `sources/SPEC.md`.
- `browser-api/` — Python service that renders JS-heavy pages in headless
  Chrome.

## Data

SQLite through `modernc.org/sqlite` (pure Go, FTS5 included). The Goose
migrations are embedded and run on startup;
`internal/database/migrations/` holds a single initial migration that defines
the whole schema.

## Browser API

Sources marked `browser: true` are fetched through the browser-api service
(`http://browser-api:8000` under Compose, `http://localhost:8000` locally).
Start it before `make api-dev`:

```bash
cd api
docker compose -f docker-compose.dev.yml up browser-api -d
```

Headless Chrome is the only part of the pipeline that can exhaust a small host,
so it is bounded at three levels: the scheduler worker pool
(`SCHEDULER_HTTP_WORKERS`, `SCHEDULER_BROWSER_WORKERS`), a client-wide cap
(`FETCHER_BROWSER_MAX_CONCURRENCY`), and a semaphore inside the service
(`BROWSER_MAX_CONCURRENCY`, `BROWSER_MAX_QUEUE`). On a small VPS leave browser
concurrency at 1; scaling multiplies memory, not throughput.

## Conventions

- Structured logging with slog; JSON in production.
- Return errors up the stack and log where there is context.
- Pass `context.Context` for cancellation and timeouts.
- Configuration is environment-based; `.env.example` lists every option.
- Comments describe the present code in plain language. No plan numbers,
  ticket references, author names or dates.