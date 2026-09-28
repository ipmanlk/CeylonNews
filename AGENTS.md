# AGENTS.md

Ceylon News aggregates Sri Lankan news: a Go backend that scrapes sources and
serves a v2 API, and a native Android app that reads it. The two ship
independently.

- `api/` — Go API, scraper scheduler and the browser-api service. See
  [`api/AGENTS.md`](api/AGENTS.md).
- `mobile/` — Kotlin + Jetpack Compose app. See
  [`mobile/AGENTS.md`](mobile/AGENTS.md).

## Commands

Everything runs through the Makefile at the repo root. `make help` lists every
target.

```bash
make api-build         # production binary
make api-dev           # development server
make api-test          # Go tests, no network
make api-lint          # gofmt, go vet, staticcheck
make browser-api-test  # browser service tests, no engine

make android-build     # debug APK
make android-test      # JVM unit tests
make android-lint      # formatting, lint and source-rule gates
make android-format    # apply formatting
make android-release   # release bundle (AAB)
```

`make api-test-integration` and `make source-test SRC=<id>` hit live sites and
need the browser-api service; run them when scraping behaviour changes.

## Rules

- `verifySourceRules` (part of `make android-lint`) is a hard gate over the Go
  and Kotlin sources. It bans WebView and other legacy web platforms, unfinished
  work markers, ticket/date/author references in comments, `!!`, `lateinit`
  outside tests and destructive Room migrations. Fix the code; never weaken the
  gate.
- Comments describe the present code in plain language, with no plan numbers,
  ticket references, author names or dates.
- Keep a change inside the module it belongs to.