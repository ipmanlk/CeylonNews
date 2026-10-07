# AGENTS.md — API

Go backend for Ceylon News: the HTTP API, the scraper scheduler and the
browser-api service. Module `ipmanlk/cnapi`, Go 1.25+ (pinned in `mise.toml`).

## Commands

```bash
make api-dev           # run the server against api/.env
make api-test          # tests, no network
make api-lint          # gofmt, go vet, staticcheck
make api-test-race     # tests with the race detector
make api-build         # production binary

make api-test-integration   # live source tests, needs browser-api
make source-test SRC=bbc    # one source by id, needs browser-api
```

The integration tests scrape up to ten live articles per source and language
and fail when any title, excerpt, body text or body HTML keeps a template
expression, hit-counter object or counter remnant after the content pipeline.
Sources whose feeds or pages only serve real HTML to a browser skip when the
browser-api service is absent; a source that is reachable but yields fewer
than five articles fails.

After deploying a cleanup change, rows stored by the old binary keep their
artifacts until the scraper revisits them. If artifacts survive a deploy, first
check that the running container is actually the new build: compare the GitSHA
reported by `/api/v2/health` against the commit you meant to deploy. A stale
container without a rebuild reproduces every artifact the fix removed. Repair
stored rows immediately with:

```bash
go run ./cmd/content-rerun -clean -dry-run   # list the affected rows
go run ./cmd/content-rerun -clean            # rewrite them
```

## Layout

- `cmd/` — the server and operational commands.
- `internal/api` — HTTP handlers and middleware.
- `internal/scraper` — source config loading, discovery, validation and
  transformation.
- `internal/fetcher` — HTTP and browser-api clients, trafilatura extraction.
- `internal/content` — shared cleanup, block conversion and the quality gate.
- `internal/database` — migrations and stores.
- `internal/scheduler` — periodic scraping and retention.
- `sources/` — one YAML per news source; see `sources/SPEC.md`.
- `browser-api/` — Go service that renders JS-heavy pages with the obscura
  headless engine.

## Data

SQLite through `modernc.org/sqlite` (pure Go, FTS5 included). The Goose
migrations are embedded and run on startup;
`internal/database/migrations/` holds the schema migrations: an initial
migration that defines the whole schema and later ones that repair stored data.

## Browser API

Sources marked `browser: true` are fetched through the browser-api service
(`http://browser-api:8000` under Compose, `http://localhost:8000` locally).
Start it before `make api-dev`:

```bash
cd api
docker compose -f docker-compose.dev.yml up browser-api -d
```

The service runs one obscura process per scrape, always in stealth mode so
bot-protected sites see a real Chrome TLS handshake. Feeds are answered from
the raw response body; other pages are read from the rendered DOM after the
page goes network-quiet plus a bounded settle window (`BROWSER_SETTLE_MAX`).
Outside the tracker domains the stealth transport blocks, page assets still
load, so ad-heavy pages can take tens of seconds to go quiet. A semaphore
(`BROWSER_MAX_CONCURRENCY`) and a bounded queue (`BROWSER_MAX_QUEUE`,
`BROWSER_QUEUE_TIMEOUT`) keep a burst from multiplying processes; on a small
VPS leave concurrency at 1.

## Conventions

- Structured logging with slog; JSON in production.
- Return errors up the stack and log where there is context.
- Pass `context.Context` for cancellation and timeouts.
- Configuration is environment-based; `.env.example` lists every option.
- Comments describe the present code in plain language. No plan numbers,
  ticket references, author names or dates.