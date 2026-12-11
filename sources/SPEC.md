# Source Configuration Specification

Each source is defined in a plain JSON file under `sources/`. Files are validated
against the Draft 2020-12 schema at `schema/source-catalog-v1.schema.json` and by
the Kotlin semantic validator. Authoring files include a `$schema` URL for editor
completion; the source build removes that editor-only field before generating the
strict, signed runtime bundle. JSON comments, YAML, and JSONC are not accepted.

## Pipeline Overview

```
Discovery  →  Extraction  →  Validation  →  Transformation  →  Shared cleanup  →  Content Gate  →  Storage
```

| Stage | Description |
|-------|-------------|
| **Discovery** | Find article URLs via RSS feed parsing or HTML link extraction |
| **Extraction** | Fetch each article URL and extract structured content (title, body, image, date) |
| **Validation** | Configurable skip/require rules that filter articles on title or body |
| **Transformation** | Source-specific text replacement and normalization applied to title and body |
| **Shared cleanup** | Removes repeated lead titles, publisher widgets, template counters, feed attribution, and tracking link parameters |
| **Content Gate** | Hardcoded check — articles missing title or body are dropped after cleanup |

---

## Source Identification

Each source has a stable kebab-case `id` and a human-readable `name`.

```json
{
  "$schema": "https://ceylon-news.navinda.me/schemas/source-catalog-v1.schema.json",
  "id": "daily-mirror",
  "name": "Daily Mirror",
  "revision": 1,
  "languages": [
    {
      "language": "en",
      "discovery": {
        "type": "rss",
        "url": "https://example.com/feed.xml"
      },
      "archive": {
        "type": "none",
        "reason": "Publisher has no older-article archive"
      }
    }
  ]
}
```

### ID Format Rules

- **Required**: Must be present and non-empty
- **Start with letter**: Must begin with a lowercase letter (`a-z`)
- **Allowed characters**: Lowercase letters, numbers, hyphens
- **No consecutive hyphens**: `--` not allowed
- **No leading/trailing hyphens**
- **Regex**: `^[a-z][a-z0-9]*(-[a-z0-9]+)*$`

Valid: `bbc`, `daily-mirror`, `hiru-news`, `news-lk`, `lanka-deepa-123`

---

## Languages

Each source declares one or more language configurations. Supported language codes:
`en` (English), `si` (Sinhala), `ta` (Tamil).

```json
{
  "language": "si",
  "max_items": 5,
  "discovery": {
    "type": "rss",
    "url": "https://example.com/feed.xml"
  },
  "archive": {
    "type": "none",
    "reason": "Publisher has no older-article archive"
  }
}
```

`max_items` caps the number of articles produced per scrape pass.

Browser-enabled language pipelines must declare `site_host` as a bare lowercase
root domain, such as `themorning.lk`. The renderer uses it as the trusted first-party
origin for the source page and its subdomains. The discovery URL host must match it
or be one of its subdomains; do not include a scheme, path, port or wildcard.

---

## Discovery

Two discovery types: `rss` (parse a feed) or `html` (extract links from a page).

### RSS Discovery

```json
{
  "discovery": {
    "type": "rss",
    "url": "https://example.com/feed.xml",
    "browser": false
  }
}
```

### HTML Discovery

```json
{
  "discovery": {
    "type": "html",
    "url": "https://example.com/news/",
    "browser": false,
    "link_selectors": ["a.card", "a.article-link"],
    "url_rules": [
      { "type": "filter_prefix", "value": "/news/" }
    ],
    "item": {
      "title_selector": "h2",
      "image_selector": "img",
      "timestamp_selector": "time[datetime]",
      "timestamp_attribute": "datetime"
    }
  }
}
```

| Field | Description |
|-------|-------------|
| `link_selectors` | CSS selectors to find article links (required for `html` type) |
| `url_rules` | Filter and transform discovered URLs (optional) |
| `item` | Optional card metadata selectors, relative to the matched link's card |

`item` selectors are `title_selector`, `excerpt_selector`, `image_selector`,
`image_attribute`, `timestamp_selector` and `timestamp_attribute`. A timestamp
may be a visible label (`5 hours ago`, `පැය 2 කට පෙර`, `2 மணி நேரத்திற்கு முன்`)
or an attribute such as `datetime`. Absolute labels use the pipeline's
`date_formats`.

When a card has no timestamp, discovery also reads a dated `time[datetime]`,
`itemprop="datePublished"` or short date label from another card for the same
canonical URL on the page. If that fails, the pipeline may fetch a bounded
number of article pages for their publication metadata. The same page read also
supplies a thumbnail when `thumbnail_page` is enabled and the card has none, so
feed discovery uses it only for pictures, not for dates.

#### URL Rules

Rules apply in order: **filter** rules first, then **transform** rules.

| Type | Kind | Description |
|------|------|-------------|
| `filter_prefix` | filter | Keep URLs starting with `value` |
| `filter_not_prefix` | filter | Drop URLs starting with `value` |
| `filter_contains` | filter | Keep URLs containing `value` |
| `filter_not_contains` | filter | Drop URLs containing `value` |
| `filter_regex` | filter | Keep URLs matching regex `value` (required) |
| `prepend` | transform | Prepend `value` to each URL |
| `append` | transform | Append `value` to each URL |
| `regex_replace` | transform | Replace `pattern` with `replacement` (pattern required) |
| `normalize` | transform | Lowercase protocol, strip trailing slash |

`prepend` supports an optional `condition` field: `if_relative` (prepend only URLs
starting with `/`), `if_protocol_relative` (only `//`), or `always` (default).

### Thumbnail Listing

Feeds often omit images even when every card on the publisher's listing page
has one. A pipeline can name one listing page as a thumbnail fallback:

```json
{
  "discovery": {
    "type": "rss",
    "url": "https://example.com/feed/",
    "thumbnail_listing": {
      "url": "https://example.com/",
      "link_selector": "a[href*='/news/']",
      "image_selector": "img",
      "image_attribute": "src"
    }
  }
}
```

- The app fetches the listing at most once per refresh and only when a
  discovered article has no feed image. The listing itself never visits an
  article page; `thumbnail_page` below covers cards the listing cannot fill.
- Cards are matched to articles by host and path, ignoring `http`/`https`,
  `www` and tracking queries. A plain HTTP image is upgraded to HTTPS.
- A Next.js `/_next/image?url=...` wrapper is unwrapped to the publisher's own
  image URL. Thumbnails choose the smallest `srcset` candidate at or above
  640 px, falling back to the largest available, so a feed card does not
  download a hero-sized bitmap.
- If the listing is missing, disallowed by robots, larger than the byte cap or
  does not contain a matching card, discovery still succeeds without an image.
- The listing URL must be HTTPS and share the discovery registrable domain.

### Thumbnail Page

A card may still have no image after the feed and listing. Setting
`thumbnail_page: true` on that discovery lets the app read the article page for
its lead image:

```json
{
  "discovery": {
    "type": "html",
    "url": "https://example.com/news/",
    "link_selectors": ["a.article"],
    "thumbnail_page": true
  }
}
```

- The page read is bounded per refresh (at most six cards) and shares one
  request with a missing-date read, so a card without both costs one fetch.
- Only `og:image`, Twitter image, JSON-LD and media metadata are read; the body
  is not parsed. Robots rules and the byte cap apply.
- Enable it where listing cards are image-less or old cards fall off the
  listing; leave it off when the feed and listing already cover every card.

---

## Archive

Each language pipeline declares how the app may walk older articles after the
newest page. `archive.type` is required: use `none` with a reason when the
publisher exposes no pagination, so the app can say so instead of guessing.

```json
{
  "archive": {
    "type": "wordpress-rest",
    "transport": "http",
    "url": "https://example.lk/wp-json/wp/v2/posts",
    "page_size": 50,
    "fields": "date_gmt,link,title,excerpt",
    "first_page": 2,
    "max_pages_per_run": 2,
    "max_age_days": 365
  }
}
```

- **wordpress-rest** — `per_page` plus a `before` date cursor, newest first.
  Uses `date_gmt` for ordering and requests only the listed fields.
- **feed-page** — asks for the next feed page with `param`, e.g. `?paged=2`.
- **listing-page** — follows `path` with `{page}` or the `param` query value.
- **none** — requires a `reason` of at most 120 characters.

Rules: the archive URL must be https and share the discovery registrable domain;
`transport: browser` requires `site_host` and only runs in the foreground.
`max_pages_per_run` caps each publisher per pass, a pass walks only a small
number of publishers, and a publisher stops after two pages without new URLs.
The age and byte limits are enforced by the app, and a missing cursor is seeded
from the oldest stored article. The per-publisher daily attempt cap is shared by
every language and entry point. The feed asks for older pages as the reader
reaches the end, so the archive runs without a separate "load older" tap.

Do not enable an archive block without evidence: walk at least three pages and
confirm they are older, distinct and parse cleanly (the source audit does this).

---

## Crawler Politeness

Requests to one host are capped and spaced. The HTTP client presents a current
desktop browser identity, because sites routinely reject rare crawler tokens
before they return content. Pages that need JavaScript, or that answer with a
bot-protection challenge, are fetched through the headless-browser service
instead; mark a source with `browser: true` for either discovery or extraction.

robots.txt is fetched once per host per day and honoured for discovery and
article fetches. `Crawl-delay` is respected when present. A source whose feed is
disallowed is reported in `source_health.disabled_reason` and backs off; a source
whose feed is allowed but whose article pages are disallowed falls back to the
content inside the feed.

A source owner can override the rules:

```json
{
  "robots": {
    "disabled": true,
    "crawl_delay": "2s"
  }
}
```

---

## Extraction

Controls how article content is fetched from each discovered URL.

```json
{
  "extraction": {
    "browser": false,
    "allow_scripts": [],
    "allow_xhr": [],
    "content": {
      "scope_selector": "div.article-body",
      "title_selector": "h1.head-title",
      "prune_selector": ".social-links"
    }
  }
}
```

When `scope_selector` is set, extraction is scoped to that container with the
selector reader; a missing or empty scope falls back to the page's article
container before Readability. `prune_selector` removes unwanted elements within
the scope. If source selection is enabled, the selector takes precedence over
automatic article detection. The renderer allows first-party resources by
default. `allow_scripts` and `allow_xhr` list bare third-party host names for
their matching request type; one list does not authorize the other. Advertising,
tracking, image, media, font and iframe requests remain blocked or replaced by
placeholders.

---

## Validation

Configurable rules that decide whether to keep or skip an article.

### Skip Rules

If **any** skip rule matches, the article is dropped.

```json
{
  "validation": {
    "skip": [
      {
        "field": "title",
        "type": "contains",
        "value": "An Error Was",
        "case_sensitive": false
      }
    ]
  }
}
```

### Require Rules

**All** require rules must pass, otherwise the article is dropped.

```json
{
  "validation": {
    "require": [
      {
        "field": "body",
        "type": "min_length",
        "value": "200"
      }
    ]
  }
}
```

### Rule Types

| Type | Description |
|------|-------------|
| `contains` | Pass if field contains `value` |
| `not_contains` | Pass if field does NOT contain `value` |
| `regex` | Pass if field matches `pattern` |
| `equals` | Pass if field equals `value` |
| `not_equals` | Pass if field does NOT equal `value` |
| `min_length` | Pass if field length >= non-negative integer `value` |
| `max_length` | Pass if field length <= non-negative integer `value` |

Text rules require a non-empty `value`; `regex` requires a non-empty `pattern`.
`case_sensitive` applies to every text rule, including `regex`.

### Field Values

- `title` — check the article title
- `body` — check the article body text
- `any` — check both (pass if either matches)

---

## Transformation

Modifications applied to article content after validation.

### Replace Rules

```json
{
  "transformation": {
    "replace": [
      {
        "field": "title",
        "pattern": " - Breaking News",
        "replacement": "",
        "case_sensitive": false
      },
      {
        "field": "body",
        "pattern": "^Published ",
        "replacement": "",
        "regex": true
      }
    ]
  }
}
```

| Field | Description |
|-------|-------------|
| `field` | `title` or `body` |
| `pattern` | String to find |
| `replacement` | Replacement text (empty string to remove) |
| `regex` | If `true`, treat `pattern` as a regular expression |
| `case_sensitive` | If `false`, match case-insensitively |

### Normalize Operations

Applied in order after replacements.

```json
{
  "transformation": {
    "normalize": {
      "title": ["trim", "collapse_spaces"],
      "body": ["trim", "collapse_spaces", "collapse_newlines"]
    }
  }
}
```

| Op | Description |
|----|-------------|
| `trim` | `strings.TrimSpace` |
| `collapse_spaces` | Replace multiple spaces with one |
| `collapse_newlines` | Replace 3+ newlines with 2 |
| `remove_empty_paragraphs` | Remove `<p></p>` and `<p> </p>` |
| `decode_html_entities` | `html.UnescapeString` |

---

### Shared Stored-Content Cleanup

After source transformations, the ingest pipeline applies the same cleanup to
every source before deriving the stored projections. It:

- removes publisher labels appended to titles and a repeated first body heading;
- removes share, related, comment, advertising, newsletter, and view-counter
  widgets when they are present in the extracted fragment;
- removes feed attribution such as `The post ... appeared first on ...` and
  template expressions such as `{{hitsCtrl.values.hits}}`;
- strips known tracking parameters and fragments from body links; and
- derives `content_text`, `excerpt`, and structured blocks from the cleaned HTML
  so the API projections agree.

Source JSON remains the right place for provider-specific prefixes, labels, and
selectors. The shared cleanup is deliberately conservative and runs for
sources without custom rules as well.

---

## Reusing Configuration

Source files use strict JSON and do not support comments, YAML anchors, or
aliases. Keep repeated language settings explicit so the signed runtime payload
is deterministic and self-contained.

---

## Schema and Semantic Validation

Every `sources/*.json` authoring document declares the canonical `$schema` URL.
`make sources-validate` checks the documents against the local Draft 2020-12
schema and then runs the Kotlin semantic validator. The schema covers the source
and bundle structures, field types, enums, bounds, unknown-property rejection,
and structural conditional rules. Kotlin validation remains responsible for
cross-field comparisons and domain-specific checks such as CSS selector and RE2
syntax, time-zone validity, registrable-domain policy, duplicate IDs/languages,
and URL relationships. URL `format` assertions are enabled by the source build; host-bearing patterns also make the HTTPS shape visible to editors that treat `format` as annotation-only.

When a source JSON file is loaded, every semantic error is reported together
rather than stopping at the first one. Checks include:

- Source ID is valid kebab-case
- Name is non-empty
- At least one language is defined
- No duplicate language codes
- Language code is one of `en`, `si`, `ta`
- Discovery type is `rss` or `html`
- Discovery URL is valid HTTPS with a host
- `link_selectors` present when type is `html`
- `head_items` does not exceed `max_items`
- Archive type is known; `none` carries a reason
- Archive URL is https and shares the discovery registrable domain
- Archive page, age and run caps are in range when archive pagination is enabled
- WordPress REST field names are valid when that archive type is selected
- Thumbnail-listing and archive URLs share the discovery registrable domain
- Validation-rule length values are non-negative integers
- URL rule types are known
- `filter_regex` values and `regex_replace` patterns are present and compile
- Validation rule types and fields are known
- Text validation rules have a value and regex rules have a pattern that compiles
- Replace regex patterns compile
- Normalize operations are known
- Duplicate source IDs across files are reported

Invalid source configurations fail the catalog build; the app's runtime loader independently rejects unknown fields and reports invalid bundled sources.

---

## Signed Source Bundle

The app accepts only detached **ML-DSA-65** signatures for the bundled and
updated source catalog. Verification uses Bouncy Castle 1.85 so it works on the
app's supported Android versions without relying on platform ML-DSA support.
There is no ECDSA fallback.

### Version Policy

- `schema_version` identifies the runtime format. Keep it at 1 during
  development; change it only for a deliberate incompatible format migration.
- `bundle_version` is the monotonic catalog-update counter. `make sources-bundle`
  rebuilds the local signed fallback without changing its version or publication
  timestamp. `make sources-release` explicitly increments it once, validates and
  signs the bundle with the pinned production key, and verifies the updated
  fallback. It does not upload to remote storage.
- Each source's `revision` invalidates extracted content when that source's
  behavior changes. Increment revisions only for sources whose rules change;
  the release command does not bump every source automatically.
- Do not publish development bundles.

The ASCII `bundle.sig` envelope has three lines: algorithm (`ML-DSA-65`), key
ID, and the standard Base64-encoded signature. The verifier caps the envelope at
8 KiB.

The production key ID is `ceylonnews-sources-prod-ml-dsa-65-v1`: application,
purpose, environment, algorithm, and key generation. This is a project-local,
human-readable identifier, not a key fingerprint. RFC 7517 leaves the JWK
`kid` structure unspecified and recommends distinct IDs for distinct keys;
TUF instead defines key IDs as SHA-256 hashes of canonical key objects. This
bundle format is not TUF metadata, so it uses the descriptive ID and pins the
public key in `SourceBundleSignature`. Use a new ID when replacing the key.

The pinned public key's SHA-256 fingerprint over its DER SubjectPublicKeyInfo
is `ffd2a8132aba82ae1b9ec74b53f1338645898ee7bc3ecc9639089455562d37ef`.
The signing private key is kept outside the repository at
`~/.config/ceylonnews/source-signing-key-ml-dsa-65.pem` with owner-only file
permissions. Never commit or publish that private key. Both bundle commands
use that path by default; `SOURCE_BUNDLE_SIGNING_KEY` can override it for a
controlled test. `make sources-release` requires the pinned production key ID.

### Canonical Hosting Paths

The local schema at `sources/schema/source-catalog-v1.schema.json` is published at:

- Schema: `https://ceylon-news.navinda.me/schemas/source-catalog-v1.schema.json`
- Bundle: `https://ceylon-news.navinda.me/source-catalog/v1/bundle.json`
- Detached signature: `https://ceylon-news.navinda.me/source-catalog/v1/signatures/{sha256-of-exact-bundle-bytes}.sig`

This release keeps `SourceCatalogEndpoint.BASE_URL` blank: the signed bundle
packaged in the APK is authoritative, no remote-update work is scheduled, and
the paths above remain the publishing contract. Set the constant to
`https://ceylon-news.navinda.me/source-catalog/v1` once the objects are hosted;
the existing provider then downloads `bundle.json`, computes the SHA-256 digest
of the exact response bytes, and requests the corresponding content-addressed
signature. Publish
`sources/schema/source-catalog-v1.schema.json` to the `schemas/` object key,
`sources/bundle.json` to `source-catalog/v1/bundle.json`, and the matching file
from `sources/signatures/` to `source-catalog/v1/signatures/{digest}.sig`.
Publish the bundle and matching signature together, preserve signatures for
any bundle still in use in the remote bucket, and serve these paths over HTTPS
without cross-origin redirects. Local publishing intentionally keeps only the
current fallback signature; it does not prune old signatures already stored in
the remote bucket. The repository's `sources/bundle.sig` remains the detached
signature packaged as the app's local fallback; remote verification uses the
digest-named signature path.

References: [RFC 7517 §4.5](https://datatracker.ietf.org/doc/html/rfc7517#section-4.5)
and [The Update Framework specification](https://theupdateframework.github.io/specification/latest/).
