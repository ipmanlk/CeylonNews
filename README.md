# Ceylon News

Ceylon News is a native Android app for Sri Lankan news. The app discovers
publisher feeds, extracts article content on device, and keeps summaries,
reading state and cached bodies in a local Room database. Publishers with a
supported archive are read further back automatically as the feed is scrolled.

## Layout

- `app/`, `core/` — Android app, ingest engine and local database.
- `tools/sources/` — source catalog validation and packaging.
- `sources/` — validated JSON source pipelines and the source schema.

## Prerequisites

- JDK 21 and the Android SDK with `ANDROID_HOME` set
- Android SDK 37 and Gradle 9

## Build

Run targets from the repository root:

```bash
make sources-validate   # validate all sources and language pipelines
make sources-bundle     # sign the local bundle; version stays unchanged
make sources-release    # increment once, sign and verify the local release bundle
make android-build      # debug APK
make android-compile    # compile the app Kotlin without packaging
make android-check      # formatting and source-rule checks
make android-test       # JVM unit tests
make android-lint       # formatting, lint and source-rule gates
make android-release    # release AAB
make android-device-test # instrumentation tests on a connected device
```

The app ships with the validated source bundle, so it can open its local catalog
without a source-update service. Foreground article extraction uses an
Activity-hosted Android System WebView for the sources that require JavaScript;
background work stays on network feeds and cached content.

## Android modules

- `app/` — Compose UI, WorkManager refresh, widget and Hilt wiring.
- `core/data/` — Room storage, local paging/search and refresh coordination.
- `core/ingest/` — source configuration, HTTP/RSS/HTML discovery, extraction,
  cleanup, images and timestamp resolution.
- `tools/sources/` — validates and packages the catalog in `sources/`.

See [`AGENTS.md`](AGENTS.md) and [`sources/SPEC.md`](sources/SPEC.md) for
project rules and source configuration.

## Release

Signing material stays outside the repository. See [`AGENTS.md`](AGENTS.md) and
`version.properties`. Remote catalog updates are disabled in this release until
the signed endpoint documented in [`sources/SPEC.md`](sources/SPEC.md) is hosted;
the packaged catalog remains the source of truth.

## Privacy

The app has no account, advertising or analytics. It requests publisher feeds
and pages directly, so publishers receive the same request information a browser
would send, including the device's IP address. Saved articles, reading history,
searches and settings stay in local app storage; Android backup follows the
device's backup setting. Text-to-speech runs through the device's speech engine.

## Links

- [Google Play](https://play.google.com/store/apps/details?id=xyz.navinda.ceylonnews&hl=en)
- [Issue tracker](https://github.com/ipmanlk/CeylonNews/issues)
- [Source code](https://github.com/ipmanlk/CeylonNews)

## License

MIT. See [`LICENSE`](LICENSE).
