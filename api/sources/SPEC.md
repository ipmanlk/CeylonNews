# Source Configuration Specification

Each source is defined in a `.yaml` file that describes a pipeline for discovering,
extracting, validating, and transforming news articles.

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

```yaml
id: daily-mirror    # Stable identifier (never changes)
name: Daily Mirror  # Display name (can change anytime)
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

```yaml
languages:
  - language: si
    max_items: 5
    discovery: ...
    extraction: ...
    validation: ...
    transformation: ...
```

`max_items` caps the number of articles produced per scrape pass.

---

## Discovery

Two discovery types: `rss` (parse a feed) or `html` (extract links from a page).

### RSS Discovery

```yaml
discovery:
  type: rss
  url: https://example.com/feed.xml
  browser: false   # optional, use headless browser to fetch feed
```

### HTML Discovery

```yaml
discovery:
  type: html
  url: https://example.com/news/
  browser: false
  html:
    link_selectors: [a.card, a.article-link]
    url_rules:
      - type: filter_prefix
        value: /news/
```

| Field | Description |
|-------|-------------|
| `link_selectors` | CSS selectors to find article links (required for `html` type) |
| `url_rules` | Filter and transform discovered URLs (optional) |

#### URL Rules

Rules apply in order: **filter** rules first, then **transform** rules.

| Type | Kind | Description |
|------|------|-------------|
| `filter_prefix` | filter | Keep URLs starting with `value` |
| `filter_not_prefix` | filter | Drop URLs starting with `value` |
| `filter_contains` | filter | Keep URLs containing `value` |
| `filter_not_contains` | filter | Drop URLs containing `value` |
| `filter_regex` | filter | Keep URLs matching regex `value` |
| `prepend` | transform | Prepend `value` to each URL |
| `append` | transform | Append `value` to each URL |
| `regex_replace` | transform | Replace `pattern` with `replacement` |
| `normalize` | transform | Lowercase protocol, strip trailing slash |

`prepend` supports an optional `condition` field: `if_relative` (prepend only URLs
starting with `/`), `if_protocol_relative` (only `//`), or `always` (default).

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

```yaml
robots:
  disabled: true        # crawl even when robots.txt disallows (only with permission)
  crawl_delay: 2s       # override the robots.txt Crawl-delay
```

---

## Extraction

Controls how article content is fetched from each discovered URL.

```yaml
extraction:
  browser: false           # use headless browser for JS-rendered content
  content:
    scope_selector: div.article-body   # restrict extraction to this container
    title_selector: h1.head-title      # extract title separately
    prune_selector: .social-links      # remove elements before extraction
```

When `scope_selector` is set, extraction is scoped to that container using
trafilatura. `prune_selector` removes unwanted elements within the scope.

---

## Validation

Configurable rules that decide whether to keep or skip an article.

### Skip Rules

If **any** skip rule matches, the article is dropped.

```yaml
validation:
  skip:
    - field: title
      type: contains
      value: "An Error Was"
      case_sensitive: false
```

### Require Rules

**All** require rules must pass, otherwise the article is dropped.

```yaml
validation:
  require:
    - field: body
      type: min_length
      value: 200
```

### Rule Types

| Type | Description |
|------|-------------|
| `contains` | Pass if field contains `value` |
| `not_contains` | Pass if field does NOT contain `value` |
| `regex` | Pass if field matches `pattern` |
| `equals` | Pass if field equals `value` |
| `not_equals` | Pass if field does NOT equal `value` |
| `min_length` | Pass if field length >= `value` (parsed as int) |
| `max_length` | Pass if field length <= `value` (parsed as int) |

### Field Values

- `title` — check the article title
- `body` — check the article body text
- `any` — check both (pass if either matches)

---

## Transformation

Modifications applied to article content after validation.

### Replace Rules

```yaml
transformation:
  replace:
    - field: title
      pattern: " - Breaking News"
      replacement: ""
      case_sensitive: false
    - field: body
      pattern: "^Published "
      replacement: ""
      regex: true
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

```yaml
transformation:
  normalize:
    title: [trim, collapse_spaces]
    body: [trim, collapse_spaces, collapse_newlines]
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

Source YAML remains the right place for provider-specific prefixes, labels, and
selectors. The shared cleanup is deliberately conservative and runs for
sources without custom rules as well.

---

## YAML Anchors for Shared Config

When multiple languages share the same discovery or extraction settings, use YAML
anchors (`&`) and aliases (`<<: *`) to avoid repetition.

```yaml
x-discovery-defaults: &discovery-defaults
  type: html
  browser: false
  html:
    link_selectors: [a.card-featured, a.card-v1]
    url_rules:
      - type: filter_prefix
        value: https://example.com/

x-extraction-defaults: &extraction-defaults
  browser: false
  content:
    scope_selector: div.article-content
    title_selector: h1.head-title
    prune_selector: .social-links

languages:
  - language: si
    max_items: 5
    discovery:
      <<: *discovery-defaults
      url: https://example.com/si/
    extraction:
      <<: *extraction-defaults
  - language: en
    max_items: 5
    discovery:
      <<: *discovery-defaults
      url: https://example.com/en/
    extraction:
      <<: *extraction-defaults
```

---

## Load-Time Validation

When a source YAML is loaded, every field is validated and **all** errors are
returned at once (not just the first one). Checks include:

- Source ID is valid kebab-case
- Name is non-empty
- At least one language defined
- No duplicate language codes
- Language code is one of `en`, `si`, `ta`
- Discovery type is `rss` or `html`
- Discovery URL is non-empty
- `link_selectors` present when type is `html`
- `max_items > 0`
- URL rule types are known
- Regex patterns in `filter_regex` and `regex_replace` compile
- Validation rule types and fields are known
- Regex patterns in validation compile
- Replace regex patterns compile
- Normalize operations are known
- Duplicate source IDs across files are reported

Invalid configs are skipped with a warning; the loader continues with valid sources.

---

## Complete Examples

### Simple RSS (lankadeepa)

```yaml
id: lankadeepa
name: Lankadeepa

languages:
  - language: si
    max_items: 5
    discovery:
      type: rss
      url: https://www.lankadeepa.lk/rss/latest_news/1
    transformation:
      replace:
        - field: body
          pattern: '^\([^)]+\) '
          replacement: ""
          regex: true
```

### RSS with Validation + Transformation (dailymirror)

```yaml
id: daily-mirror
name: Daily Mirror

languages:
  - language: en
    max_items: 5
    discovery:
      type: rss
      url: https://www.dailymirror.lk/rss/todays_headlines/419
    extraction:
      browser: true
    validation:
      skip:
        - field: title
          type: contains
          value: "An Error Was"
          case_sensitive: false
    transformation:
      replace:
        - field: title
          pattern: " - Breaking News | Daily Mirror"
          replacement: ""
          case_sensitive: false
      normalize:
        title: [trim, collapse_spaces]
```

### RSS with Extraction Selectors (mawrata)

```yaml
id: mawrata
name: Mawrata

languages:
  - language: en
    max_items: 5
    discovery:
      type: rss
      url: https://mawratanews.lk/feed/
    extraction:
      content:
        scope_selector: .jeg_inner_content
        prune_selector: .jeg_sharelist
  - language: si
    max_items: 5
    discovery:
      type: rss
      url: https://sinhala.mawratanews.lk/feed/
    extraction:
      content:
        scope_selector: .jeg_inner_content
        prune_selector: .jeg_sharelist
```

### HTML Discovery with URL Rules (bbc)

```yaml
id: bbc
name: BBC

languages:
  - language: en
    max_items: 5
    discovery:
      type: html
      url: https://www.bbc.com/news/topics/cywd23g0gxgt
      html:
        link_selectors: [a]
        url_rules:
          - type: filter_prefix
            value: /news/articles/
          - type: prepend
            value: https://www.bbc.com
            condition: if_relative
  - language: si
    max_items: 5
    discovery:
      type: html
      url: https://www.bbc.com/sinhala/topics/cg7267dz901t
      html:
        link_selectors: [a]
        url_rules:
          - type: filter_prefix
            value: https://www.bbc.com/sinhala/articles/
  - language: ta
    max_items: 5
    discovery:
      type: html
      url: https://www.bbc.com/tamil/topics/cz74k7p3qw7t
      html:
        link_selectors: [a]
        url_rules:
          - type: filter_prefix
            value: https://www.bbc.com/tamil/articles/
```

### HTML with Browser Extraction (newslk)

```yaml
id: news-lk
name: News.lk

languages:
  - language: en
    max_items: 2
    discovery:
      type: html
      url: https://news.lk/news/
      browser: true
      html:
        link_selectors: [article.item h2 a]
        url_rules:
          - type: filter_prefix
            value: /news/
          - type: prepend
            value: https://news.lk
            condition: if_relative
    extraction:
      browser: true
    validation:
      require:
        - field: body
          type: min_length
          value: 200
  - language: si
    max_items: 2
    discovery:
      type: html
      url: https://sinhala.news.lk/news/
      browser: true
      html:
        link_selectors: [article.item h2 a]
        url_rules:
          - type: filter_prefix
            value: /news/
          - type: prepend
            value: https://sinhala.news.lk
            condition: if_relative
    extraction:
      browser: true
    validation:
      require:
        - field: body
          type: min_length
          value: 200
  - language: ta
    max_items: 2
    discovery:
      type: html
      url: https://tamil.news.lk/news/
      browser: true
      html:
        link_selectors: [article.item h2 a]
        url_rules:
          - type: filter_prefix
            value: /news/
          - type: prepend
            value: https://tamil.news.lk
            condition: if_relative
    extraction:
      browser: true
    validation:
      require:
        - field: body
          type: min_length
          value: 200
```

### Multi-Language with YAML Anchors (hiru)

```yaml
id: hiru-news
name: Hiru News

x-discovery-defaults: &discovery-defaults
  type: html
  browser: false
  html:
    link_selectors: [a.card-featured, a.card-v1]
    url_rules:
      - type: filter_prefix
        value: https://hirunews.lk/

x-extraction-defaults: &extraction-defaults
  browser: false
  content:
    scope_selector: div.article-content.col-lg-8
    title_selector: h1.head-title
    prune_selector: .social-links

languages:
  - language: si
    max_items: 5
    discovery:
      <<: *discovery-defaults
      url: https://www.hirunews.lk
    extraction:
      <<: *extraction-defaults
  - language: en
    max_items: 5
    discovery:
      <<: *discovery-defaults
      url: https://www.hirunews.lk/en/
    extraction:
      <<: *extraction-defaults
  - language: ta
    max_items: 5
    discovery:
      <<: *discovery-defaults
      url: https://www.hirunews.lk/tm/
    extraction:
      <<: *extraction-defaults
```
