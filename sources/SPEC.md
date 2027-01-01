# Recipe format

Version 1. This is the full definition of the files that tell the app how to
read each publisher.

If this document, a schema and the code disagree, the schema decides which fields exist and this
document decides what they mean.

## Contents

1. [Words used here](#1-words-used-here)
2. [Files](#2-files)
3. [Publisher file](#3-publisher-file)
4. [Merging](#4-merging)
5. [Variables and placeholders](#5-variables-and-placeholders)
6. [Finished recipe](#6-finished-recipe)
7. [Requests: `fetch`](#7-requests-fetch)
8. [Reading a value](#8-reading-a-value)
9. [Lists: `parse`, `links`, `checks`, `fill`](#9-lists-parse-links-checks-fill)
10. [`latest`](#10-latest)
11. [`history`](#11-history)
12. [`card`](#12-card)
13. [`article`](#13-article)
14. [`site`, `dates`, `browser`](#14-site-dates-browser)
15. [Word tables](#15-word-tables)
16. [When something is missing or wrong](#16-when-something-is-missing-or-wrong)
17. [Build rules, engine levels and hashes](#17-build-rules-engine-levels-and-hashes)
18. [Examples](#18-examples)
19. [Common jobs](#19-common-jobs)

---

## 1. Words used here

| Word | Meaning |
| --- | --- |
| Publisher | One news organisation, such as Hiru News. One file |
| Pipeline | One publisher in one language, such as `hiru-news/si`. The unit that works or fails |
| Recipe | The complete instructions for one pipeline, after merging. Data only, never code |
| List | An address that returns several stories: a feed, a JSON API, a category page, a sitemap |
| Card | One entry in a list |
| Story address | The web address of one article |
| Build | The tool that merges, checks and signs. Runs on the owner's computer |
| Engine | The code in the app, and in the tools, that carries out a recipe |

**There is one way to write each thing.** A request is always a `fetch` object, a value is always
an extractor, and a list of changes always uses the same three words. A few fields accept a fixed
word instead, and each is named where it applies: `same_as: "history"`, `parse: "latest"`, `"card"` and `"body"`.

## 2. Files

```
sources/
  schema/publisher.schema.json   shape of a publisher file
  schema/recipe.schema.json      shape of a finished recipe
  schema/words.schema.json       shape of a word table
  schema/recommended.schema.json shape of the recommended publishers table
  shared/defaults.json           applied to every pipeline
  shared/templates/<name>.json   shared by publishers on the same system
  shared/words/<language>.json   month names, "hours ago", phrases
  shared/bot-checks.json         how to recognise a security check
  shared/ad-hosts.json           hosts to block in the browser, added to the app's own list
  shared/recommended.json       publisher ids offered by the recommended source choice
  publishers/<id>.json           one per publisher
  retired.json                   removed and renamed pipelines
  settings.json                  settings for the whole bundle
```

These are the source files used to build the recipe bundle.

- Strict JSON, UTF-8, no comments. `"$schema"` is allowed at the top so editors can help.
- `"note"` is allowed in any object of a file people write, except where names are free: `vars`,
  `headers`, `query`, `form`, `json`, `take`, `zones`, `host_aliases` and `phrases`. The build removes
  `note` and `$schema`, so a finished recipe has neither.
- An unknown field is an error everywhere. A typing mistake never passes silently.
- `defaults.json` and templates hold any of the parts in section 6, plus `vars` for templates.
- `bot-checks.json` is `{ "title": [], "text": [], "script": [] }`, each a list of patterns.
- `ad-hosts.json` is a list of host names. It can add to the app's list, never remove from it.
- `recommended.json` maps each language to a non-empty list of publisher ids, each with a pipeline in that language.
- `settings.json` holds optional settings. `update_urls` is a list of addresses for catalog updates.
  `policy` can only make the app gentler:

| `policy` field | Default | Meaning |
| --- | --- | --- |
| `min_refresh_minutes` | 30 | No source is refreshed more often |
| `prefetch` | `true` | `false` stops loading articles in advance |
| `history_per_day` | 60 | Most requests for older stories, per publisher and phone, in 24 hours |

- `retired.json` is a list of `{ "id": "old/si", "replaced_by": "new/si" }`. Leave out
  `replaced_by` when the pipeline is simply gone.

## 3. Publisher file

```json
{
  "id": "lankapuvath",
  "name": "Lankapuvath",
  "homepage": "https://english.lankapuvath.lk",
  "site": { "domains": ["lankapuvath.lk"] },
  "pipelines": {
    "en": { "use": ["wordpress"] },
    "si": {
      "use": ["wordpress"],
      "vars": { "site": "https://sinhala.lankapuvath.lk" }
    }
  },
  "article": {
    "clean": {
      "leading": {
        "$add": [
          {
            "cut": "^\\(LANKAPUVATH\\s*\\|\\s*COLOMBO\\)\\s*[–—-]\\s*"
          }
        ]
      }
    }
  }
}
```

| Field | Required | Meaning |
| --- | --- | --- |
| `id` | Yes | Lower-case words joined by `-`. Same as the file name. Never changes; use `retired.json` to rename |
| `name` | Yes | Shown to readers |
| `homepage` | Yes | `https://` and the host, nothing after it |
| `vars` | No | Variables for every pipeline of this publisher |
| `site` … `article` | No | Any part from section 6, for every pipeline of this publisher |
| `pipelines` | Yes | One entry for each language: `en`, `si`, `ta` |

A pipeline entry holds any part from section 6, plus:

| Field | Meaning |
| --- | --- |
| `use` | Templates, in order |
| `vars` | Variables for this pipeline |
| `state` | `active` (default) or `paused`. Paused stops fetching and keeps everything stored |
| `reason` | Required when paused. Shown to readers |
| `older` | Changes for apps with an older engine, see section 17 |

## 4. Merging

Only the build merges. The app receives finished recipes.

```
defaults → templates, in "use" order → publisher → pipeline
```

Later wins:

| What is written | Result |
| --- | --- |
| An object | Merged key by key |
| A single value | Replaces |
| A list | Replaces the whole list |
| `{ "$first": [...] }` | Put in front of the inherited list |
| `{ "$add": [...] }` | Put after the inherited list |
| `{ "$remove": [...] }` | Takes out entries that are exactly equal. An entry that is not there is an error |
| `{ "$unset": true }` | Removes the inherited field |
| `{ "$unset": true, … }` | Forgets the inherited object and uses only the other keys |

- `$first`, `$add` and `$remove` may be used together. `$remove` runs first. They work the same
  when nothing is inherited, except that `$remove` then fails.
- `$remove` failing is deliberate. It catches a change that silently stopped doing anything.
- A single extractor and a list of extractors both count as a list for `$first` and `$add`.
- `words` starts as the pipeline's language.

**Replacing a request or parser of another kind needs `$unset`.** Otherwise old keys stay behind:

```json
{ "latest": { "$unset": true, "fetch": { "url": "{{site}}/rss.xml" }, "parse": { "as": "rss" } } }
```

## 5. Variables and placeholders

Two kinds, with different brackets:

| | Written | Filled in by | Example |
| --- | --- | --- | --- |
| Variable | `{{name}}` | The build, once | `{{site}}`, `{{api}}` |
| Placeholder | `{name}` | The engine, for each request | `{page}`, `{before}` |

**Variables** come from `vars`. Later wins, in the merging order. They work in every string, and
a variable may contain other variables. Always present:

| Variable | Value |
| --- | --- |
| `{{site}}` | `homepage`. A pipeline on another host sets its own: `"vars": { "site": "https://sinhala.example.lk" }` |
| `{{id}}`, `{{language}}` | The publisher id and language |

An entry in `lists` has its own `vars`, used only for that list (section 11). A variable with no
value is a build error.

**Placeholders** work in `url`, `query`, `headers` and `body` of a `fetch`:

| Placeholder | Where |
| --- | --- |
| `{before}` | `history` with `pager.by: time` |
| `{page}`, `{offset}`, `{next}` | `history` with that pager |
| `{yyyy}` `{yy}` `{MM}` `{dd}` | `history` with `pager.by: date`. Always padded |
| The pager's own placeholder | Also a `listing` step in `history.fill`, to read the matching page of the other list |
| `{url}`, `{ref}` | `article`: the story address, and its id at the publisher |
| Names from `prepare.take` | The same `fetch` |

- `"{offset:number}"`, alone in a JSON string, writes a number instead of text.
- In `url`, `query` and `form`, values are percent-encoded. There is one exception: when `{url}` or
  `{next}` is the **entire** `url`, it is used as it is, after joining a relative one to the page address.
- In `headers`, `json` and `text`, values are written as they are. JSON is escaped as needed.
- An empty value, such as `{next}` on the first request, writes nothing: `?cursor={next}` is sent as `?cursor=`.
  In `query`, a parameter whose whole value is empty is left out.
- A placeholder that does not belong there is a build error. Text in single braces that is not a
  known name, such as `{abc}`, is also an error in these four places.

## 6. Finished recipe

Every pipeline ends up with exactly these parts:

| Part | Says |
| --- | --- |
| `site` | Which hosts, time zone, headers and robots rules |
| `dates` | Extra date formats |
| `words` | Name of the word table |
| `browser` | Default browser settings |
| `latest` | How to list the newest stories |
| `history` | How to list older stories, or why that is impossible |
| `card` | How to tidy titles and excerpts |
| `article` | How to get and clean one article |

The parts run in a fixed order, and each holds an ordered list of steps. It is deliberately not
a free list of commands. Fixed parts can be merged, checked and understood at a glance.

**Lists of extractors, checks and steps run in the written order.**

## 7. Requests: `fetch`

```json
{ "url": "{{site}}/news?page={page}", "headers": { "X-Requested-With": "XMLHttpRequest" } }
```

| Field | Default | Meaning |
| --- | --- | --- |
| `url` | Required | Full HTTPS address. Its host must be in `site.domains` or `site.hosts` |
| `query` | None | Named parameters, encoded and added to `url`. An object or list is written as compact JSON |
| `via` | `["http"]` | Ways to try, in order: `http`, `browser` |
| `method` | `GET` | `GET` or `POST` |
| `headers` | None | Added over `site.headers`. `null` removes one |
| `body` | None | For `POST`. Exactly one of `json` (any JSON), `form` (names and texts) or `text` |
| `prepare` | None | One earlier request, for sites that need a token |
| `browser` | None | Settings over the recipe's `browser`, for this request |

- `["http", "browser"]` uses the browser only after a security check, and only while the app is
  open. `["browser"]` always needs it. `POST` cannot use the browser. After a security check the
  app goes straight to the browser for that host for six hours, without repeating the plain request.
- `prepare` is `{ "fetch": {…}, "take": { "token": <value> } }`. The names in `take` become
  placeholders. The answer is kept for 10 minutes. `prepare` cannot contain another `prepare`.

```json
{
  "url": "{{site}}/api/list?page={page}&key={token}",
  "prepare": {
    "fetch": { "url": "{{site}}/" },
    "take": { "token": { "css": "meta[name=api-key]", "attr": "content" } }
  }
}
```

## 8. Reading a value

An **extractor** reads one text from a card, page or JSON object. A **value** is one extractor, or
a list of them where the first that gives something wins.

```json
[ { "css": "time", "attr": "datetime" }, { "css": ".date", "text": "own" } ]
```

**Exactly one source:**

| Source | Reads | Works on |
| --- | --- | --- |
| `css` | The first element that matches. `":self"` is the card itself | HTML |
| `json` | A path, see below | JSON |
| `xml` | The first element with this name. Prefix included, such as `dc:date` | Feeds, sitemaps |
| `meta` | `content` of the first `<meta>` whose `property`, `name` or `itemprop` is this | HTML pages |
| `ld` | A path inside the page's JSON-LD article. Types ending in `Article` or `BlogPosting` count | HTML pages |
| `url` | A pattern on the story address. Gives group 1, or the whole match without a group | Everywhere |
| `const` | This text | Everywhere |
| `readable: true` | The main text, found by Readability | HTML pages, only in `article` bodies |

**Then, in this order:**

| Field | Meaning |
| --- | --- |
| `attr` | With `css` or `xml`: read this attribute instead of the text |
| `text` | With `css`: `all` (default) is all text, pieces separated by one space. `own` leaves out child elements. `html` is the inner HTML |
| `all` | `true` joins every match with a line break. Otherwise the first non-empty match is used |
| `then` | Read the result again, as JSON if it is JSON, otherwise as HTML. Holds a value |
| `match` | Keep group 1 of this pattern, or the whole match without a group. No match means empty |
| `replace` | `[[pattern, new text], …]`, every match, in order. `$1` is group 1 |
| | Finally spaces are trimmed. An empty result counts as nothing |

**Only for dates:** `format` (tried before the usual ones) and `zone` (used when the text has none:
`UTC`, an area such as `Asia/Colombo`, or `+05:30`).

**JSON paths** use dots, `[0]`, `[*]` for every entry, and `['wp:media']` for keys with special
characters. `[*]` alone is every entry of the outer list. An empty path is the whole value. There
are no filters or calculations. Numbers become text, and `true`, `false` and `null` count as nothing.

**CSS selectors** must work in jsoup: the usual ones plus `:has()`, `:not()` and `:nth-child()`.

**Patterns** are RE2/J: no look-ahead, no back-references. Put flags inside, such as `(?i)`.
They match anywhere unless `^` or `$` is used. In JSON every backslash is doubled.

## 9. Lists: `parse`, `links`, `checks`, `fill`

A list is always handled in this order:

```
fetch → parse → read fields → full address → links → story key
      → card tidying → checks → remove duplicates → fill
```

### `parse`

| Field | Meaning |
| --- | --- |
| `as` | `rss` (RSS or Atom), `json`, `html`, `sitemap`. Required |
| `items` | `json`: path to the entries, default `[*]`. `html`: selector for one card, required. Not allowed for the others |
| `embedded` | `json` only: the JSON is inside a page |
| `base` | What relative links are joined to. Default: the page address for `html`, its origin with `/` for the others |
| `title_from_url` | `true` makes a missing title from the link. Only for links written in the pipeline's language |
| `ref` | The publisher's own id, if `article` needs it |
| `url`, `title`, `time`, `excerpt`, `image`, `body` | Values |

- `parse` must say how to read `url` for `json` and `html`. A card without one is ignored. It is not an error.
- `body` is the full article text, when the list carries it.
- `rss` and `sitemap` need only `as`. Any field can be replaced.

| Field | Built in for `rss` | Built in for `sitemap` |
| --- | --- | --- |
| `url` | `link`, an Atom `link` with `href`, then `guid` | `loc` |
| `title` | `title` | `news:title` |
| `time` | `pubDate`, `published`, `dc:date`, `updated` | `news:publication_date`, then `lastmod` |
| `excerpt` | `description`, `summary` | None |
| `body` | `content:encoded`, `content` | None |
| `image` | `media:content`, `media:thumbnail`, image `enclosure`, then the first image in the text | `image:loc` |

**`embedded`** finds JSON inside a page. Everything is then read from that JSON.

| Field | Meaning |
| --- | --- |
| `find` | A value that gives the JSON text |
| `join` | `true` reads every match of `find` and joins them without a separator |
| `decode` | `none` (default), or `js_string` when the JSON is itself inside a quoted script text |
| `match` | A pattern that picks the wanted part, after joining and decoding |

```json
{ "as": "json", "embedded": { "find": { "css": "script#__NEXT_DATA__", "text": "html" } },
  "items": "props.pageProps.items[*]", "url": { "json": "link" }, "title": { "json": "headline" } }
```

### `links`

Steps on the story address. Each holds exactly one of:

| Step | Effect |
| --- | --- |
| `keep` | Drop the card unless the address matches this pattern |
| `drop` | Drop the card if it matches |
| `replace` | `[[pattern, new text], …]` |
| `strip_params` | Remove these query parameters |

Common tracking parameters (`utm_*`, `fbclid`, `gclid`) are always removed.

`site.host_aliases` is applied before everything here: an old host in a story address is replaced by the new one.

**The story key** decides whether two cards are the same story. It is group 1 of the first
`site.identity` pattern that matches, or else the address without scheme, `www.`, fragment and final `/`.

### `checks`

Each check names what to look at and one rule. A card that fails is remembered as rejected, so
scrolling knows it was seen.

- Look at: `field` (`title`, `url`, `excerpt`, and `body` in an article) or `value` (any
  extractor on the card, or on the page in an article).
- Rule, one of: `contains`, `not_contains` (plain text, capitals ignored), `matches`,
  `not_matches` (pattern), `equals`, `not_equals` (exact text), `min_chars`, `max_chars`.

```json
[ { "field": "title", "not_contains": "Page not found" },
  { "value": { "json": "type" }, "not_equals": "advert" } ]
```

A missing value counts as empty text.

### `fill`

Gets fields the list does not have. Before the steps run, missing title, time and image are
reused from stories already stored for the same pipeline and story key. A stored time is reused
only when it was read from a page, a meta tag or a listing; an estimated or generated time is
not. The list's own title and address win when they are present.

At most three steps, run in order, each only for stories still missing one of its fields.

| `from` | Works like this |
| --- | --- |
| `page` | Opens the story and uses the values in `article` (`title`, `published`, `image`). At most `max` stories each time: default 6, never above 10. Only stories still missing one of its fields open a page and count towards `max`; a story already stored or one skipped as tried uses no budget. A page that answered but still left a requested field empty is remembered: it is not opened again for 7 days, and is left alone after 3 such tries. A failed download is not remembered and is tried again on the next refresh. Rejected, gone and read stories keep their state. The page is kept, so opening the article later needs no second download |
| `listing` | Reads one other list with its own `fetch` and `parse`, and matches by story key. It is requested only when a story still misses one of its fields |

`fields` is any of `title`, `time`, `image`, and with `listing` also `excerpt`.

```json
[ { "from": "listing", "fields": ["image"], "fetch": { "url": "{{site}}/" },
    "parse": { "as": "html", "items": "article", "url": { "css": "a", "attr": "href" },
               "image": { "css": "img", "attr": "data-src" } } } ]
```

An `excerpt` can only come from `listing`.

## 10. `latest`

Write one of two forms.

**The first page of the older-story lists is also the newest list.** Use this whenever it is true.
It saves requests and leaves no gap between new and old:

```json
{ "same_as": "history", "every_minutes": 60 }
```

The engine requests the first page of every list in `history`. ("Page 1" always means the pager's `first`.) That proves what those lists contain.

**Or a list of its own:**

| Field | Default | Meaning |
| --- | --- | --- |
| `fetch`, `parse` | Required | Sections 7 and 9 |
| `links`, `checks`, `fill` | None | Section 9 |
| `lists` | One list | Same as in section 11, and each entry may have its own `covers` |
| `covers` | `[]` | See below |
| `limit` | 50 | Safety cap on stories used from one answer |
| `every_minutes` | 60 | Wanted time between refreshes, 15 to 1440 |

**`covers`** names the `history` lists that this list **fully** contains, newest first and with
nothing skipped, **as far back as this list goes**. A list of only 20 stories may claim it, if those
are the newest 20. Only claim it when it is certain. A homepage or a mixed feed covers nothing. A
false claim hides stories without any sign, so `sources-walk` tests it.

`every_minutes` cannot make the app faster than its own minimum.

## 11. `history`

Without a usable list of older stories:

```json
{ "none": "The list of older stories has no dates" }
```

The reason is shown to the owner in diagnostics. Otherwise:

| Field | Default | Meaning |
| --- | --- | --- |
| `fetch` | Required | Uses the pager's placeholder |
| `parse` | Required | Section 9, or the word `"latest"` to use the same parser |
| `links`, `checks` | Those of `latest` with `parse: "latest"`, else none | Section 9 |
| `fill` | None | Section 9 |
| `lists` | Required | 1 to 6 lists |
| `pager` | Required | How to move to older pages |
| `time` | `exact` | The **least** exact time in the list: `exact`, `hour` ("5 hours ago"), `day`, or `modified` (may be the time of an edit) |
| `order_slack_minutes` | 0 | How far out of order stories may be, up to 2880 |
| `joins_home` | `true` | Whether Home waits for this source while scrolling |
| `max_age_days` | 365 | Stop here |
| `recheck_days` | 3 | How much recent history to check again after `latest` or `history` changes, 0 to 30 |

At least 90% of stories must have a date, and with `joins_home: true` also a title, straight from
the list.

### `lists`

Many sites only page through one category at a time. Every list shares `fetch` and `parse`
and differs by its variables. The app tracks each separately.

```json
{ "fetch": { "url": "{{site}}/categories/{{cat}}/page/{page}" },
  "lists": [ { "id": "latest", "vars": { "cat": "latest" } },
             { "id": "sports", "vars": { "cat": "sports" } } ] }
```

`id` is lower-case words joined by `-`. A source with one list calls it `main`. Changing an id
makes the app start that list again.

### `pager`

| `by` | Fields | Moves by |
| --- | --- | --- |
| `none` | | Nothing. One request holds everything |
| `time` | `format`, `overlap_ms`, `ties` | `{before}`: the oldest time reached, plus `overlap_ms` |
| `page` | `first` (1) | `{page}`: 1, 2, 3 |
| `offset` | `first` (0), `step` (required) | `{offset}`: 0, 30, 60 |
| `next` | `take` (required), `first` (empty) | `{next}`: a token or address that `take` reads from each answer. None means the end |
| `date` | `step`: `day`, or `week` with `weekday` | `{yyyy}`, `{MM}`, `{dd}`, starting today or on the latest such weekday. Absent issues are skipped |
| `segments` | `match` | Sitemaps. `fetch.url` is an index or a single sitemap. `match` keeps only matching addresses in the index |

- `format` is `iso_utc` (default), `iso_local`, `epoch_s` or `epoch_ms`.
- `overlap_ms` is 1000 by default, because several stories can share a second. For a source with
  finer times use 1.
- `ties` names a query parameter that moves through more pages of the same `{before}`, such as
  WordPress's `page`. It is needed when more stories share one second than fit in an answer.
- `take` reads the whole answer, not one card.

### Dated issues that are not published

A publisher sometimes has no issue for a date. Its address answers 404 or 410, or the
page is empty. A page with no cards cannot be told apart from a selector that stopped
matching, so it counts as absent too. None of these is a broken recipe on its own.

- **Newest.** When the current issue is absent, the app reads the previous issue and
  uses it as the newest list. Other lists of the same source carry on; only when every
  newest list is absent does the refresh fail as `NoItems`.
- **Coverage.** An absent issue adds no stories, but the previous issue read in its
  place covers up to the start of the absent one. If the late issue appears later the
  same day, its stories join the same range instead of leaving a hole.
- **Walking.** A walk steps one period back each time an issue is absent. Four absent
  periods in a row are allowed; on the fifth the app stops walking that list and
  reports `NoItems` with detail `date_missing`, because nothing yet shows that the
  listing reaches further back. An absent issue never ends a list by itself.
- **Not absence.** A dated page that listed cards which the link rules all rejected is
  a broken recipe (`NoItems`). An address that answers 403 or a server error is a
  failure and is never skipped.

### `order_slack_minutes`

Some sites do not list strictly newest first. On 25 December 2026 a Virakesari page held a story
from 09:11 this morning **below** one from 18:49 last night: 14 hours out of place.

The app may only say "everything newer than X is here" if that is true. So with a slack of 1200
minutes it claims 20 hours less than the oldest story it saw. The value is the largest
distance by which a story appears below an older one. `sources-walk` measures it and suggests a value.
Leave out a few odd stories, such as pinned ones. The app already ignores those.

| Measured | Slack |
| --- | --- |
| Virakesari | 1200 |
| BBC Sinhala | 1440 |
| Tamilwin, BBC Tamil | 480 |
| Hiru English, Gagana | 240 |
| News First Sinhala | 15 |
| Every other list tested | 0 |

A larger value costs a little more loading and is always safe. One that is too small makes
stories turn up late.

## 12. `card`

```json
{ "title": { "$add": [ { "cut_end": "\\s*\\|\\s*Daily FT" } ] },
  "excerpt": { "$add": [ { "cut_start": "Colombo\\s*[-–]\\s*" } ] } }
```

Steps for `title` and `excerpt`. HTML is turned into plain text first. The same `title` steps are used
on the article's title.

| Step | Removes or changes |
| --- | --- |
| `cut` | Every match |
| `cut_start`, `cut_end` | A match at the very start or very end |
| `cut_from` | The match and everything after it |
| `replace` | `[[pattern, new text], …]` |

A step that would empty a title is skipped.

## 13. `article`

| Field | Default | Meaning |
| --- | --- | --- |
| `from` | The page, then the excerpt | Where to look for the text, in order |
| `body` | Readability | Where the text is on the web page |
| `title` | `og:title`, JSON-LD `headline`, `h1` | Value, read from the page |
| `published` | JSON-LD `datePublished`, `article:published_time`, `<time itemprop>` | The same |
| `updated` | JSON-LD `dateModified`, `article:modified_time` | The same |
| `image` | See below | Lead image |
| `clean` | See below | Removing junk |
| `checks` | None | Section 9 |
| `quality` | See below | Is this a real article? |

**Most publishers write only this:**

```json
{ "body": { "$first": [ { "css": ".entry-content", "text": "html" } ] } }
```

### `from`

Each entry is tried until one passes `checks` and `quality`.

| `as` | Needs | Meaning |
| --- | --- | --- |
| `page` | `fetch` | A web page. `body` may be given here, or else `article.body` is used |
| `json` | `fetch`, `body` | A JSON answer. `body` usually is `{ "json": "content.rendered" }` |
| `inline` | | The text the list carried |
| `excerpt` | | The list's excerpt. Last resort, shown with a link to the publisher |

- An entry with a `fetch` may also have `embedded` (section 9), `title`, `published` and
  `updated`. Any entry may have `clean` and `quality`, merged over the article's by the engine: single
  values replace, lists replace.
- `json` with `{ref}` is skipped when the story has no `ref`.
- **`body` is a list to be tried.** An entry whose text is too short counts as empty and the next
  one is used. So a selector that stops matching falls back to Readability by itself.
- When the winning entry gives no title, date or image, the list's values stay. For `json`, `title`, `published`
  and `updated` are read only if the entry has them, because the defaults are for web pages.

### `image`

| Field | Default | Meaning |
| --- | --- | --- |
| `from` | `og:image`, `twitter:image`, `"card"`, `"body"` | Extractors, or the words `"card"` (the list's image) and `"body"` (first good image in the text) |
| `reject` | Logos and placeholders | Patterns on the image address |
| `min_width` | 64 | Ignore smaller images when the width is known |
| `referer` | `article` | Sent when loading images: `article`, `site` or `none` |
| `lazy_attributes` | `data-src`, `data-original`, `data-lazy-src` | Where the real address of a late-loading image is |

### `clean`

Runs in this order:

| Field | Works on | Meaning |
| --- | --- | --- |
| `remove` | Elements | CSS selectors |
| `remove_words` | Elements | Whole words in a class or id, split at `-`, `_` and capitals. `print` removes `print-button`, never `blueprint` |
| `leading` | Text blocks from the top | Steps, repeated until a block is unchanged |
| `trailing` | Text blocks from the bottom | The same, upwards. The defaults drop `promo` and `tags` phrases here |
| `anywhere` | Every text block | Steps. The defaults drop `read_more` phrases here |
| `tidy` | The whole text | Built-in tidying, each `true` or `false` |

A text block is a paragraph, heading, list item or similar. Each step holds exactly one of:

| Step | Effect |
| --- | --- |
| `drop_if` | Remove the block if this pattern matches |
| `drop_words` | Remove the block if a pattern in this phrase list matches (section 15) |
| `cut` | Remove the matching text, keep the formatting around it |
| `replace` | `[[pattern, new text], …]` |

| `tidy` | Removes |
| --- | --- |
| `repeated_title` | The title repeated at the top |
| `section_label` | A short category name above the text |
| `trailing_links` | A block of only links at the end |
| `date_lines` | Lines holding only a date, such as "Published 3 hours ago" |
| `legal_footer` | Copyright lines at the end |

Scripts, styles, forms and unsafe HTML are always removed by the app.

### `quality`

| Field | Default | An article fails when |
| --- | --- | --- |
| `min_chars` | 200 | Its text, found by Readability, is shorter |
| `min_chars_selected` | 60 | Its text, found in any other way, is shorter |
| `max_link_share` | 0.5 | More than this share of its text is links |
| `needs_sentence` | `true` | No sentence ends anywhere |
| `max_phrases` | `related`, 1 | It holds more than `max` different phrases from this phrase list |
| `image_credit`, `embed_credit` | 50, 200 | (Not a rule.) Characters that one large image or video counts for |

## 14. `site`, `dates`, `browser`

### `site`

| Field | Default | Meaning |
| --- | --- | --- |
| `domains` | Required | The publisher's domains, such as `hirunews.lk`. Includes everything under them |
| `hosts` | None | Exact hosts on shared services, such as `firestore.googleapis.com`. Never give a shared service as a domain |
| `timezone` | `Asia/Colombo` | For dates without a zone |
| `charset` | What the page says | Set only when the page is wrong |
| `headers` | The app's | Extra headers. `null` removes one. `Host`, `Authorization` and connection headers are refused |
| `host_aliases` | None | `{ "old.lk": "new.lk" }`. Old host to new host, both exact, with a line for `www.` if it was used. Changes story addresses before requests and keys, so stories stay the same after a move. List both domains |
| `identity` | None | Patterns whose group 1 is the story id. Set it when a story has several addresses |
| `robots` | Obeyed | `{ "ignore": true, "reason": "…" }` needs a written reason. `delay_ms` adds waiting time |

Images may come from any public HTTPS host. `domains` limits lists, pages and browser navigation.

### `dates`

| Field | Default | Meaning |
| --- | --- | --- |
| `formats` | None | Tried in order, after an extractor's own `format` |
| `zones` | None | Meaning of short names: `{ "IST": "+05:30" }` |
| `order` | `dmy` | How to read `03/12/2026`: `dmy` or `mdy` |

A date is read like this. The first that works wins:

1. Tidy spaces and digits, and look for "just now", "today", "yesterday" and "5 hours ago" using the
   word tables.
2. Replace month names and AM/PM words with English ones. Remove a weekday at the start.
3. The extractor's `format`, then `dates.formats`.
4. ISO 8601, e-mail style (`Fri, 25 Dec 2026 12:00:00 +0530`), and English dates such as
   `25 December 2026` or `December 25, 2026`, with or without a time.
5. Numbers such as `03/12/2026`, by `order`.

Format letters: `yyyy` `yy`, `MMMM` (December) `MMM` (Dec or December) `MM` `M`, `dd` `d`, `HH` `H`
(0–23), `hh` `h` (1–12), `mm`, `ss`, `a` (AM or PM). Anything else is matched as written; put letters
in `'quotes'`. One letter also accepts two digits. Do not write the weekday. Two special formats:
`epoch_s` and `epoch_ms`.

### `browser`

For pages that only work in a real browser. Avoid it: it is slow and needs the app open.

| Field | Default | Meaning |
| --- | --- | --- |
| `wait_for` | None | Ready as soon as the page text has arrived and this selector exists. The rest of the page is then dropped |
| `quiet_ms` | 1500 | Otherwise ready after this long without network traffic |
| `max_ms` | 20000 | Give up. 20000 is also the most allowed |
| `scroll` | `false` | Scroll down once |
| `images` | `false` | Load images |
| `styles` | `false` | Load the publisher's style sheets. Only `capture: text` can need them |
| `scripts` | `true` | Load the publisher's script files. Set `false` when the page already has the stories in it. Scripts written in the page always run |
| `allow_scripts`, `allow_xhr` | None | Extra hosts for scripts and data. The publisher's own data is always allowed |
| `dismiss` | None | Selectors to remove, such as a cookie notice |
| `capture` | `dom` | `dom` is the page. `text` is the plain content, for a feed or JSON |

## 15. Word tables

One file for each language. This is where every language-specific word lives; none is in the app's code.

| Field | Meaning |
| --- | --- |
| `language` | `en`, `si`, `ta` |
| `months` | 12 lists of names, January first. The first name is the main one |
| `weekdays` | 7 lists, Monday first |
| `am`, `pm` | Markers, before or after the time |
| `now`, `today`, `yesterday` | Whole phrases |
| `one` | Words meaning 1 before a unit: `a`, `an`, `ஒரு` |
| `units` | Every form of `second`, `minute`, `hour`, `day`, `week`, `month`, `year`, singular and plural |
| `relative` | Word orders using `{n}` and `{unit}`: `"{n} {unit} ago"`, `"{unit} {n} කට පෙර"` |
| `date_labels` | "Published", "Last updated" |
| `sentence_ends` | Characters that end a sentence |
| `phrases` | Named lists of patterns |

- Words are plain text, not patterns. Capitals do not matter, and a space matches any number of
  spaces, including none: `{n} {unit} ago` also reads `16h ago`.
- `phrases` are RE2 patterns, tested on one text block.
- **English is always added** to the pipeline's own table, because Sinhala and Tamil sites mix in
  English. Every list may be empty except month, weekday and unit names, `relative`, and the patterns under a phrase name.
  Leave a phrase name out when the language adds nothing to it.
- Phrase lists used by the defaults: `promo`, `tags`, `read_more`, `related`, `legal`. A recipe
  may use new names. Naming a list that exists in neither table is a build error.

The precision of a relative time is its unit: "5 hours ago" is exact to the hour, "2 days ago"
to the day, and minutes and seconds count as exact.

## 16. When something is missing or wrong

| Situation | Result |
| --- | --- |
| An extractor finds nothing | The next in the list, otherwise the field is empty |
| JSON or feed expected, web page received | `WrongType`. Tried again once, then counts as a broken recipe |
| The page is a security check | `BotCheck`. Next in `via`, otherwise the source waits |
| `latest` has no cards | `NoItems`: broken recipe. A dated newest page is the exception: it counts as an absent issue and falls back one period |
| `history` page has no cards | Possibly the end. The app checks page 1 before believing it |
| A dated issue answers 404 or 410, or has no cards | An absent issue, not a failure. The newest read falls back one issue and a walk skips it. Five absent periods in a row stop the walk as `NoItems` with detail `date_missing` |
| Every newest list of a dated source is absent | `NoItems` for that refresh. The next check tries again |
| A card has no address | Ignored |
| A card has no title, even after `fill` | Rejected, remembered |
| A card has no date | Stored and placed near its neighbours. Proves nothing about older stories |
| A date is before 2000 | Treated as missing |
| A date is over 24 hours ahead | The story is skipped for now, not rejected, and returns once its date makes sense |
| `prepare` finds no token | The request fails as `WrongType` |
| No `from` entry passes | `NoBody` or `ChecksFailed`. The reader sees the excerpt and a link |
| A `remove_words` match, or all matches together, hold over 40% of the text | Skipped and recorded |
| Cleaning removes over 80% of the text | This entry fails, next `from` |
| The address leaves `domains` and `hosts` | `OtherDomain`. Not followed |

Failures stay inside one pipeline. The app can fall back to an earlier compatible recipe.

## 17. Build rules, engine levels and hashes

### What the build refuses

1. Anything that does not fit the schemas, and any unknown field, variable, template, word table or phrase list.
2. A pattern that RE2/J cannot compile, a selector jsoup cannot read, a wrong JSON path or date format.
3. A placeholder that does not belong to the pager or place, or a pager whose placeholder is not used.
4. An address that is not HTTPS or is outside `domains` and `hosts`.
5. `match`, `identity` or `url` extractor patterns with more than one group. Use `(?:…)` for the others.
6. `items` or `url` missing for `html`, `url` missing for `json`, or `items` present for `rss` and `sitemap`. `embedded` with anything but `json`.
7. `covers` naming a list that does not exist, or used with `same_as`.
8. `same_as: "history"` or `parse: "latest"` pointing at each other or at `history.none`.
9. `joins_home: true` when titles or dates come from `fill`.
10. A `from` list whose `json` entry uses `{ref}` when no list gives `ref`, or an `inline` entry
    when no list gives `body`.
11. Over 6 lists in `latest` or over 6 in `history`, 500 patterns in a pipeline, 500 characters in a pattern, 200 pipelines or 2 MB.
12. `order_slack_minutes` with a `time`, `date` or `segments` pager. Those have an order of their own.
13. A year of four digits in a selector or a `links` pattern, such as `/news/2026/`. It stops working in January.
14. `readable` outside an article body, `attr` without `css` or `xml`, `text` without `css`, `format` or `zone`
    outside a date, `match` and `replace` with a wrong number of parts, and `prepare` inside `prepare`.
15. `robots.ignore` without a reason. `POST` with `browser`.

**What the build fills in,** so the app has no defaults of its own to disagree with: `via`,
`method`, `limit`, `every_minutes`, `covers`, `fill.max`, every pager default, `time`,
`order_slack_minutes`, `joins_home`, `max_age_days`, `recheck_days`, every `browser` field, the
`links` and `checks` that `history` takes from `latest`, and everything in `defaults.json`.

### Engine levels

Every field and step has the engine level in which it appeared. All of this document is level 1.
The build works out the lowest level a recipe needs and writes it as `min_engine`. It stands beside
the recipe in the bundle, not inside it. Authors never write it.

When a fix needs a newer engine, `older` keeps installed apps working. Each entry is one more
layer, merged over the pipeline, that avoids the new feature:

```json
{ "older": [ { "note": "For apps before level 2",
               "latest": { "$unset": true, "same_as": "history" } } ] }
```

The build fails if an `older` entry does not need a lower level than the one before it.

### Hashes

The build calculates four hashes. The app compares them to see what a new bundle changes:

| Hash | Made from | When it changes |
| --- | --- | --- |
| `card` | `card` | Stored titles and excerpts are tidied again |
| `latest` | `latest`, `site`, `dates`, and the date words | Refresh soon, recheck recent stories |
| `history` | `history`, the same shared parts, and `latest.parse`, `links` and `checks` if it uses them | Forget page positions, recheck recent stories |
| `article` | `article`, `site`, `dates`, and the whole word table | Stored articles are processed again |

With `same_as: "history"` the `latest` hash is the same as `history`.

**Left out,** because they do not change the result: `every_minutes`, `limit`, `joins_home`,
`max_age_days`, `recheck_days`, `fill.max`, `via`, `browser`, `headers`, `site.robots`, and `image.referer`.
Changing these never causes repeated work.

### Ready but not used yet

No recipe needs these today, so none has met a real site yet. They are safe to use once their
tests pass. They are in level 1 on purpose, because installed apps can only
use what they shipped with. Each needs its own test: `prepare`, `embedded.join`,
`embedded.decode`, `then`, `all`, `const`, `title_from_url`, `drop`, `checks`, `host_aliases`, `robots`, `form` and
`text` bodies, the `next` and `none` pagers, `date` with `step: day`, and most `browser` settings.

### Not possible in a recipe

Scripts, conditions, loops, calculations, signing in, solving a CAPTCHA, or following links from one list to another. A
new step is added only when two sources need it. Otherwise use what exists, or leave the source out.

## 18. Examples

These examples were tested against the live sites.

**WordPress.** Nothing more is needed.

```json
{
  "id": "newswire",
  "name": "Newswire",
  "homepage": "https://www.newswire.lk",
  "site": { "domains": ["newswire.lk"] },
  "pipelines": { "en": { "use": ["wordpress"] } }
}
```

**WordPress with a difference.** This site answers with a web page when more than four fields
are asked for.

```json
{
  "id": "colombo-telegraph",
  "name": "Colombo Telegraph",
  "homepage": "https://www.colombotelegraph.com",
  "site": { "domains": ["colombotelegraph.com"] },
  "pipelines": {
    "en": {
      "use": ["wordpress"],
      "vars": {
        "api": "{{site}}/index.php/wp-json/wp/v2",
        "list": "&_fields=id,date_gmt,link,title"
      },
      "note": "More than four fields returns a web page.",
      "article": { "image": { "from": ["body"] } }
    }
  }
}
```

**HTML pages, read from the first list, and out of order.**

```json
{
  "id": "virakesari",
  "name": "Virakesari",
  "homepage": "https://www.virakesari.lk",
  "site": { "domains": ["virakesari.lk"] },
  "pipelines": {
    "ta": {
      "site": { "identity": ["/article/(\\d+)"] },
      "latest": { "same_as": "history" },
      "history": {
        "fetch": { "url": "{{site}}/category/local?page={page}" },
        "parse": {
          "as": "html",
          "items": ".group-loc .three-grid a.news-item",
          "url": { "css": ":self", "attr": "href" },
          "title": [
            { "css": "h3", "attr": "title" },
            { "css": "h3" }
          ],
          "time": { "css": ".news-date" },
          "image": { "css": "img", "attr": "src" }
        },
        "lists": [{"id": "local"}],
        "pager": { "by": "page" },
        "time": "exact",
        "order_slack_minutes": 1200
      },
      "dates": { "formats": ["d MMM, yyyy | hh:mm a"] },
      "article": {
        "body": {
          "$first": [
            {
              "css": ".article-content",
              "text": "html"
            }
          ]
        }
      }
    }
  }
}
```

**Its own JSON with text in the list and paragraphs on the page, three languages.** The list repeats
the language segment (`english/` or `tamil/`) that the page base already carries, so `replace` drops
it. The template, then the publisher.

```json
{
  "latest": { "same_as": "history" },
  "history": {
    "fetch": { "url": "{{site}}/api/{{file}}?page={page}&category={{cat}}" },
    "parse": {
      "as": "json",
      "items": "[*]",
      "ref": { "json": "{{f}}_art_id" },
      "url": { "json": "seourltitle", "replace": [["^(english|tamil)/", ""]] },
      "base": "{{home}}/",
      "title": { "json": "{{f}}_title" },
      "time": { "json": "{{f}}_added_date" },
      "image": {
        "json": "{{img}}",
        "replace": [
          [
            "^",
            "https://cdn.hirunews.lk/Data/News_Images/"
          ]
        ]
      },
      "body": { "json": "{{f}}_story" }
    },
    "lists": [{"id": "general", "vars": {"cat": "General"}}],
    "pager": { "by": "page" },
    "time": "exact"
  },
  "article": {
    "from": [
      { "as": "page", "fetch": { "url": "{url}" } },
      { "as": "inline" },
      { "as": "excerpt" }
    ],
    "body": { "$first": [{"css": "div#this-article", "text": "html"}] }
  }
}
```

```json
{
  "id": "hiru-news",
  "name": "Hiru News",
  "homepage": "https://www.hirunews.lk",
  "site": { "domains": ["hirunews.lk"], "identity": ["/(\\d{5,})/"] },
  "pipelines": {
    "si": {
      "use": ["hiru"],
      "vars": {
        "file": "fetch_news.php",
        "f": "sinhala",
        "img": "sin_image",
        "home": "{{site}}"
      }
    },
    "en": {
      "use": ["hiru"],
      "vars": {
        "file": "fetch_en_news.php",
        "f": "eng",
        "img": "eng_image",
        "home": "{{site}}/en"
      },
      "history": { "order_slack_minutes": 240 }
    },
    "ta": {
      "use": ["hiru"],
      "vars": {
        "file": "fetch_tm_news.php",
        "f": "tamil",
        "img": "tam_image",
        "home": "{{site}}/tm"
      }
    }
  }
}
```

**A weekly paper with a date in the address.**

```json
{
  "id": "sunday-times",
  "name": "The Sunday Times",
  "homepage": "https://www.sundaytimes.lk",
  "site": { "domains": ["sundaytimes.lk"] },
  "pipelines": {
    "en": {
      "site": { "identity": ["-(\\d{5,})\\.html$"] },
      "latest": { "same_as": "history" },
      "history": {
        "fetch": { "url": "{{site}}/{yy}{MM}{dd}/{{sec}}" },
        "parse": {
          "as": "html",
          "items": "div.post",
          "url": {
            "css": "h2.entry_title a",
            "attr": "href"
          },
          "title": { "css": "h2.entry_title" },
          "excerpt": { "css": "p:not(.postmeta)" },
          "time": {
            "url": "/(\\d{6})/",
            "format": "yyMMdd"
          }
        },
        "lists": [
          { "id": "news", "vars": { "sec": "news" } },
          {
            "id": "columns",
            "vars": { "sec": "columns" }
          },
          { "id": "plus", "vars": { "sec": "plus" } },
          { "id": "sports", "vars": { "sec": "sports" } },
          {
            "id": "business-times",
            "vars": { "sec": "business-times" }
          }
        ],
        "pager": {
          "by": "date",
          "step": "week",
          "weekday": "sunday"
        },
        "time": "day"
      }
    }
  }
}
```

Other recipes show a `POST` request with a time cursor (`firestore-news` template), JSON inside a page (`bbc`), a sitemap
with titles from the pages (`the-examiner`), JSON query parameters (`aljazeera`), and the browser (`news-lk`).

**A finished recipe.** This is `newswire/en` after the build, as the app sees it, without `clean`.

```json
{
  "site": { "timezone": "Asia/Colombo", "domains": ["newswire.lk"] },
  "dates": { "formats": [], "zones": {}, "order": "dmy" },
  "card": {
    "title": [{"cut_end": "\\s*[-|(]\\s*\\d[\\d,]*\\s*(?:views|hits|comments)\\)?"}],
    "excerpt": [{"cut_from": "(?i)the post .{1,300}? appeared first on"}]
  },
  "article": {
    "from": [
      {
        "as": "json",
        "fetch": {
          "via": ["http"],
          "method": "GET",
          "url": "https://www.newswire.lk/wp-json/wp/v2/posts/{ref}?_fields=id,link,title,content"
        },
        "body": { "json": "content.rendered" }
      },
      {
        "as": "page",
        "fetch": { "via": ["http"], "method": "GET", "url": "{url}" }
      },
      {
        "as": "excerpt",
        "quality": {
          "min_chars": 1,
          "min_chars_selected": 1,
          "needs_sentence": false
        }
      }
    ],
    "title": [{"meta": "og:title"}, {"ld": "headline"}, {"css": "h1"}],
    "published": [
      { "ld": "datePublished" },
      { "meta": "article:published_time" },
      { "css": "time[itemprop=datePublished]", "attr": "datetime" }
    ],
    "updated": [{"ld": "dateModified"}, {"meta": "article:modified_time"}],
    "image": {
      "from": [
        { "meta": "og:image" },
        { "meta": "twitter:image" },
        "card",
        "body"
      ],
      "reject": [
        "(?i)/(?:logo|placeholder|blank|spacer|pixel|1x1)[^/]*\\.\\w+$"
      ],
      "min_width": 64,
      "referer": "article",
      "lazy_attributes": ["data-src", "data-original", "data-lazy-src"]
    },
    "quality": {
      "min_chars": 200,
      "min_chars_selected": 60,
      "max_link_share": 0.5,
      "needs_sentence": true,
      "image_credit": 50,
      "embed_credit": 200,
      "max_phrases": { "list": "related", "max": 1 }
    },
    "body": [{"readable": true}]
  },
  "words": "en",
  "latest": {
    "fetch": {
      "via": ["http"],
      "method": "GET",
      "url": "https://www.newswire.lk/wp-json/wp/v2/posts?per_page=20&_embed=wp:featuredmedia&_fields=id,date_gmt,link,title,excerpt,_links,_embedded"
    },
    "parse": {
      "as": "json",
      "items": "[*]",
      "ref": { "json": "id" },
      "url": { "json": "link" },
      "title": { "json": "title.rendered" },
      "excerpt": { "json": "excerpt.rendered" },
      "time": { "json": "date_gmt", "zone": "UTC" },
      "image": { "json": "_embedded['wp:featuredmedia'][0].source_url" }
    },
    "covers": ["main"],
    "every_minutes": 60,
    "limit": 50
  },
  "history": {
    "fetch": {
      "via": ["http"],
      "method": "GET",
      "url": "https://www.newswire.lk/wp-json/wp/v2/posts?per_page=50&before={before}&_embed=wp:featuredmedia&_fields=id,date_gmt,link,title,excerpt,_links,_embedded"
    },
    "parse": "latest",
    "lists": [{"id": "main"}],
    "pager": {
      "format": "iso_utc",
      "overlap_ms": 1000,
      "by": "time",
      "ties": "page"
    },
    "time": "exact",
    "order_slack_minutes": 0,
    "joins_home": true,
    "max_age_days": 365,
    "recheck_days": 3
  },
  "browser": {
    "quiet_ms": 1500,
    "max_ms": 20000,
    "scroll": false,
    "images": false,
    "styles": false,
    "scripts": true,
    "allow_scripts": [],
    "allow_xhr": [],
    "dismiss": [],
    "capture": "dom"
  }
}
```

## 19. Common jobs

### Change the recommended sources

Edit `sources/shared/recommended.json`. Only apps with support for this table read it;
older apps ignore it. Readers who chose their own sources are not affected. Update the
list when a publisher is renamed or removed.

| Job | Change |
| --- | --- |
| The article box got a new class | `article.body`: `{ "$first": [ { "css": ".new", "text": "html" } ] }` |
| Remove a box inside articles | `article.clean.remove`: `{ "$add": [".promo-box"] }` |
| Remove a line of text | `article.clean.anywhere`: `{ "$add": [ { "drop_if": "^Join us on" } ] }` |
| The site name is in every title | `card.title`: `{ "$add": [ { "cut_end": "\\s*\\| Site Name" } ] }` |
| Adverts appear as stories | `latest.links`: `{ "$add": [ { "drop": "/sponsored/" } ] }`, and the same in `history` |
| WordPress closed its JSON | `use`: `["wordpress-feed"]` |
| The site changed domain | `homepage`, `site.domains` with both, `site.host_aliases` |
| The date is written in a new way | `dates.formats`: `{ "$first": ["yyyy.MM.dd HH:mm"] }` |
| Stories load out of order | Run `sources-walk`, set `history.order_slack_minutes` |
| Too much traffic for the publisher | `latest.every_minutes`, `site.robots.delay_ms` |
| Stop for a while | `"state": "paused"` with a `reason` |

After any change, run the recipe live with `make sources-try ID=<publisher>/<language>`, compare its
saved pages with `make sources-test ID=<publisher>/<language>`, list every pipeline whose output changed
with `make sources-diff`, then sign the next version with `make sources-release REASON="..."`.
