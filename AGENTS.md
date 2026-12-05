# AGENTS.md

Ceylon News aggregates Sri Lankan news in a native Android app. The app reads a
bundled source catalog, fetches and extracts publisher pages on device, and
stores feed, article and reading state locally.

- `mobile/` — Kotlin + Jetpack Compose app. See [`mobile/AGENTS.md`](mobile/AGENTS.md).
- `sources/` — validated source configurations and their schema specification.

## Commands

Everything runs through the Makefile at the repo root. `make help` lists the
targets.

```bash
make sources-validate   # validate the source catalog
make sources-bundle     # build the deterministic source bundle
make android-build      # debug APK
make android-test       # JVM unit tests
make android-lint       # formatting, lint and source-rule gates
make android-format     # apply formatting
make android-release    # release bundle (AAB)
```

## Rules

- `verifySourceRules` is a hard gate over Kotlin sources. It bans unfinished
  work markers, ticket/date/author references in comments, `!!`, `lateinit`
  outside tests and destructive Room migrations. WebView use is restricted to
  the source renderer and the existing provider embed player. Fix the code;
  never weaken the gate.
- Comments describe the present code in plain language, with no plan numbers,
  ticket references, author names or dates.
- Keep a change inside the module it belongs to.
