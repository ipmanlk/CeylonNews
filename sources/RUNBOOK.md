# Publishing sources by hand

The nightly check names the pipeline and the failing part, then alerts after two bad
runs in a row. You fix a publisher by editing files under `sources/`, build a signed
bundle, copy two files to a web address, and check what phones will see. No upload is
built in: hosting is done by hand. Run every command from the repository root.

## A source is broken: what do I do

The nightly check names the pipeline and the failing part. A pipeline is one publisher in one language, such
as `some-publisher/en`. Work through these six steps in order. Do not skip the upload
check at the end.

### 1. Confirm the break

```bash
make sources-check ID=<publisher>/<language>
```

Expected output: a line such as

```
[1/1] some-publisher/en       PASS  latest 20, history 50, articles 2
Checked 1 live pipeline(s) in 13s: 1 passed, 0 failed.
```

A failure names the phase, for example `latest` or `history`. The report is written to
`corpus/check/report.jsonl`, one pipeline per line.

If the source cannot be reached at all, the output says so; wait and run it again. If the
nightly report already names the failing phase, you may go straight to step 2.

A pipeline that needs a browser is not checked live. The output says `1 pipeline(s) need a
phone and are not checked live` and `Checked 0 live pipeline(s)`. Check it on a phone
instead, as described in [Browser sources once a week](#browser-sources-once-a-week).

### 2. See which phase fails

```bash
make sources-try ID=<publisher>/<language>
```

Expected output: the pipeline name, then every phase from `latest` through the articles,
with the failing phase marked and the reason. For a working source the last line is
`All phases passed`.

If `latest` passes but older stories are broken, run one command instead:

```bash
make sources-walk ID=<publisher>/<language> PAGES=3
```

It checks order, dates, repeats, the end of the list and every `covers` claim.

### 3. Edit the publisher file and capture fresh pages

Edit `sources/publishers/<publisher>.json`. Most fixes are a selector, a feed address,
a date format or a cleaning rule. If the same rule belongs to several publishers, edit
the shared template under `sources/shared/templates/` instead.

Then save what the pipeline currently reads:

```bash
make sources-capture ID=<publisher>/<language>
```

Expected output: the saved answer count, `latest`, history and article counts, `0 failed`,
and `kept N list digests and M article digests` (on a first capture, `no expected results
yet; run make sources-test ... ACCEPT=1`). Capture writes the committed index under
`corpus/index/`; the saved pages themselves stay out of git.

Capture keeps the expected results from the previous capture, so the next plain test
compares the new pages with the old results and fails even when the fix is right. If capture
fails, the publisher is refusing or changing its answer; fix the address or headers first,
then capture again.

### 4. Read the new results, record them, then check nothing else moved

After a fresh capture, `sources-test` compares the new pages with the old expected
results, so a good fix shows up as a difference:

```
FAIL <pipeline>
  latest main item 1: expected "Old title" https://..., got "New title" https://...
```

Read the saved articles and check them against the publisher page:

```bash
make sources-read ID=<publisher>/<language>
```

Expected output: each article with `title:`, `published:`, `image:` when present, the text
and `end of text`. Check the title, date, image and text against the publisher page.

When that is right, record the new expected results:

```bash
make sources-test ID=<publisher>/<language> ACCEPT=1
```

Expected output: `PASS <pipeline>`, `accepted N lists, N history lists, N articles` and
the saved section digests. This replaces the old expected results with the pages just
captured. Never accept before reading: `ACCEPT=1` would record a mistake too.

Then confirm the recorded results pass and nothing else moved:

```bash
make sources-test ID=<publisher>/<language>
make sources-diff
```

Expected output from the first: `PASS <pipeline>` and `matches 1 lists, 4 history pages,
2 articles`. From the second: `56 pipelines; 0 changed, 56 unchanged`. The number of
pipelines will grow as sources are added. If the diff names another pipeline, your edit
reached a shared template: read that pipeline's change before going on. Say in the release
reason why the expected results changed.

### 5. Release, upload, verify

Build and sign the next version:

```bash
make sources-release REASON="Fix the story list for <publisher>"
```

Expected output: the diff, `PASS robots`, `PASS` for every saved pipeline, a signing
line, `The app reader accepts every pipeline in version N.`, and finally

```
Published version N, sha256 <checksum>.
Upload /path/to/sources/dist with signatures/ first.
```

The release does not upload. It writes `sources/dist/`. Copy it to your address in this
order:

1. Upload the new `signatures/<checksum>.sig` first.
2. Upload `bundle.json` second.
3. Leave every older signature on the host where it is.
4. Do not rename either file.

Then check what a phone would receive:

```bash
make sources-verify URL=https://ceylon-news.navinda.me
```

Expected output ends with

```
Signature: valid, key <key id>
Version N is the newest in the publish log, checksum matches, and N pipeline(s) are in it.
PASS verify: phones will accept version N.
```

If the release refuses, fix what it names and run it again. It refuses a failed robots
check, a saved-page test, a missing saved page for a changed pipeline, an empty reason,
or a bundle that did not change (use `FORCE=1` only when republishing the same content is
deliberate).

Browser pipelines cannot have saved pages, so the release does not test them and does not
refuse them for a missing saved page. If you changed a browser pipeline, check it on a
phone before you release.

If verify fails, see [When verify fails](#when-verify-fails).

When verify passes, commit the release and the files it came from:

```bash
git add sources/publishers sources/shared sources/settings.json sources/retired.json \
  sources/dist sources/published.json corpus/index
git commit -m "Publish <publisher> fix as version N"
```

`sources/dist/` is committed, not discarded: the app release packages its `bundle.json`
and signature unchanged. So are `sources/published.json`, every publisher, template,
settings or retired file you changed, and the per-pipeline index under `corpus/index/`.
Saved pages stay out of git.

### 6. Check on a phone

Open the app, go to Settings, open the **Source bundle** section, and tap **Check now**.
Expected: **Version downloaded** shows the new version, **Source health** no longer shows
the source as **Failing** or **Out of date**, and the stories from the broken period open
and read normally.

Phones also check on their own: when the app opens after 3 hours, every 12 hours in the
background, and after three recipe failures at most every 6 hours. Most phones have the
fix within about half a day. A phone that stays offline gets it when it next comes online.

If the phone still shows the old version, the host is serving a cached copy. Fix the
cache header, do not publish another bundle.

### If you are not sure

Pausing the source is always a safe first step. Phones stop fetching it, keep every stored
story, and readers see the reason while you work out the fix. Set `"state": "paused"` and a
one-line `"reason"` in the pipeline entry, then:

```bash
make sources-test ID=<publisher>/<language>
make sources-release REASON="Pause <publisher> while the fix is prepared"
```

Upload and verify as in step 5. If the release refuses, it names the gate that failed and
the pause has not reached phones. Fix the source, then remove `state` and `reason` and
release again.

## Rehearsal only: a deliberately broken bundle

**Rehearsal only. Never do this for a real source.** Use it to test the nightly alert and
how a phone recovers. Use a test host that you control, and a rehearsal app build whose
update address is that host. Never publish a broken bundle to an address that real phones
use. Put `REHEARSAL` at the start of every release reason. The publish log keeps every
version, so a broken version is undone only by a newer one (see
[Undo a bad bundle](#undo-a-bad-bundle)).

The release checks saved pages against their expected results, so the only way to publish
a deliberately broken answer is to record it as expected. Read it before you record it:

1. Edit `sources/publishers/<publisher>.json`. In the `latest` part of the pipeline, change
   the `items` selector to a class that does not exist.
2. `make sources-capture ID=<publisher>/<language>`
3. `make sources-test ID=<publisher>/<language>`. Expect `FAIL`, because the saved pages no
   longer match the good expected results.
4. `make sources-read ID=<publisher>/<language>`. Expect no items or no articles.
5. `make sources-test ID=<publisher>/<language> ACCEPT=1`. This records the broken answer
   as expected. Do this only after step 4.
6. `make sources-release REASON="REHEARSAL: break <publisher>/<language> story list"`
7. Upload and verify as in step 5 of the routine.

To restore the source, follow steps 3 to 5 of the routine: put the selector back, capture,
read, record with `ACCEPT=1`, check `make sources-diff`, then release with a reason that
says the rehearsal is over.

## Nightly check

`make sources-nightly` runs the same engine as `make sources-check` for every pipeline
that needs no browser and is not paused. It compares the result with that pipeline's
recent clean runs and writes a short report for the day. It exits with an error when a
pipeline has a problem.

A pipeline is reported when it has a hard failure, returns no items, has fewer dated
stories than usual, fewer images, shorter articles, more rejections, a newest story
older than its own usual rhythm, or an older-story list out of order. The first clean
runs set that pipeline's usual rhythm, so a weekly or quiet source is judged against
its own gaps rather than another source's pace. A failed article stays in the report;
the nightly check calls it a problem only when every article tried failed, or the share
of failed articles is noticeably higher than in recent samples. `sources-check` itself
stays strict about every article.

A single bad night records the problem but sends no alert. Each problem is remembered;
an alert is sent once when a problem has been present for two bad nights in a row
(four nights in a row for `some articles failed`), naming the pipeline, the failing
part, and the command to run:

```
make sources-try ID=<publisher>/<language>
```

Running the check twice on the same calendar day changes nothing. The second run prints
`This day was already processed` and sends no alert, so testing an alert needs runs on two
different days.

If a new problem appears while an earlier alert is active, the new problem alerts after
its own consecutive bad nights, naming the new failing part; the same problem is not
alerted again during that episode. When the next clean run passes, one recovery
message is sent. A run that is interrupted before every pipeline has a result does not
count as a bad night for any source. A source that cannot be reached while other
sources still pass counts as a bad night for that source and alerts after two in a row
with `no connection`. If every source fails, the nightly check sends one global
connection alert instead of one alert per source, leaves each source's own streak
unchanged, and sends one recovery message when sources are reachable again.

A lasting harmless quality change becomes the new usual values after it has persisted:
when only quality comparisons fail, the same problems for seven nights in a row after
their alert are accepted, the old baseline is replaced by samples from those nights,
and one line of output says so. This never happens for hard failures, no items, all
dates missing, or a newest story too old. The check does not fix anything itself; use
the routine above when an alert arrives.

### Alert command

Set `SOURCES_ALERT_CMD` in the environment to choose how alerts are delivered. The
value is split into fixed command words without a shell, quoted words allowed, and the
one-line message is passed as the last argument. Page content never enters the message
or the command line, and shell operators are not interpreted. For example:

```bash
SOURCES_ALERT_CMD="notify-send -a CeylonNews"
make sources-nightly
```

The command receives one short line such as
`Ceylon News nightly check: newswire/en - latest (main): no items. Run: make sources-try ID=newswire/en`.
If the command exits non-zero, times out after 60 seconds, or cannot start, the alert
is not marked sent and is tried again on the next nightly run.

When `SOURCES_ALERT_CMD` is unset, no alert is sent. The message is printed with
`No alert was sent`, nothing is recorded as sent, and the run exits with an error while an
alert is unsent. A later run with the variable set can still send it. Check that your timer
sets the variable (see [Home computer timer](#home-computer-timer)).

### Reports and state

Daily reports are written to `corpus/check/nightly/YYYY-MM-DD.jsonl`, one short line
per pipeline, with its measurements and `nightly_problems`. The remembered streaks,
alert state and clean baseline samples live in `corpus/check/nightly-state.json`.
Neither file stores article text. Only the last 60 daily reports are kept; older ones
are deleted as the check runs. Set `SOURCES_NIGHTLY_DIR` or
`SOURCES_NIGHTLY_STATE` to use other paths. Both are local state, not part of the
repository.

### Home computer timer

Prefer a home computer or a Sri Lankan connection. Cloud addresses are blocked more
often, which causes false connection alarms. The files under `tools/sources/systemd/`
provide a user service and timer; they are not installed by the repository.

1. Build the source tools once in the checkout by running the check or the nightly
   check by hand; the timer only needs to run the built tool.
2. Copy the two unit files to your user systemd directory:

```bash
mkdir -p ~/.config/systemd/user
cp tools/sources/systemd/ceylonnews-sources-nightly.service ~/.config/systemd/user/
cp tools/sources/systemd/ceylonnews-sources-nightly.timer ~/.config/systemd/user/
```

3. Edit `~/.config/systemd/user/ceylonnews-sources-nightly.service` so
   `WorkingDirectory=` names your checkout instead of `%h/CeylonNews`.
   Create `~/.config/ceylonnews-nightly.env` containing `SOURCES_ALERT_CMD=...`; the unit
   reads it when present. Without that variable the timer sends no alerts, so do this
   before you rely on the timer. Keep the low priority settings so the nightly run stays
   polite to the machine and publishers.
4. Reload and enable the timer:

```bash
systemctl --user daemon-reload
systemctl --user enable --now ceylonnews-sources-nightly.timer
systemctl --user list-timers ceylonnews-sources-nightly.timer
```

To run it by hand as the service would, use
`systemctl --user start ceylonnews-sources-nightly.service`. The timer runs once a
night between 01:00 and 05:00 local time, with a random delay, and catches up after the
computer was off. If the machine is not logged in overnight, enable lingering for your
user with `loginctl enable-linger "$USER"`.

### Browser sources once a week

Pipelines that need a browser are left out of the nightly check and named in its
output. Once a week, check them by hand on a phone (or emulator): open each one in the
app, use **Check now** or refresh its newest stories, and confirm the list and an
article read normally. If one fails, run the broken-source routine from step 2. Do not
add browser recipes to the nightly run: the server has no phone browser.

## The upload, exactly

The address is a folder. For `https://ceylon-news.navinda.me`, the app asks for:

```
https://ceylon-news.navinda.me/bundle.json
https://ceylon-news.navinda.me/signatures/<sha256 of bundle.json>.sig
```

The checksum in the signature name is the checksum of the exact `bundle.json` bytes.
This is why the bytes must not be edited, minified or wrapped after signing.

The order matters. Upload the signature first so a phone that arrives between the two
uploads finds the signature for the bundle it is about to download. Upload
`bundle.json` last.

`sources/dist/` also contains `bundle.sig`. The app does not fetch it; the copy under
`signatures/` is the one that matters. Copying `bundle.sig` too is harmless.

Keep a copy of every published `bundle.json` outside the repository, in a folder named
by its version. The host keeps old signatures, but it may not keep old bundles, and an
undo needs the exact earlier file.

## What the host must do

| Requirement | Why |
| --- | --- |
| HTTPS | The app downloads updates over HTTPS only |
| No redirects | The app never follows a redirect; a moved file is not found |
| Serve the exact bytes | The signature covers the bytes; minifying or rewriting breaks it |
| Keep old signatures | A phone may still ask for the signature of an older bundle |
| Cache `bundle.json` for 5 minutes or less | Otherwise phones keep seeing the old bundle |
| No login, cookie, query string or special header | The app sends a plain GET |
| A plain static file host is enough | Trust comes from the signature, not the host |

Set the cache header to `Cache-Control: public, max-age=300` or shorter. `sources-verify`
warns when the bundle may be cached for longer. Serving `bundle.json` as
`application/json` and the signature as `application/octet-stream` is tidy but not
required.

**One address is a single point of failure.** If you set only one update address and you
lose that domain or host, installed apps can never receive another bundle. No later fix
can reach them, because they have no other address to ask. Only a new app release can
restore updates, and readers must install it themselves. Set two addresses on different
domains before launch. With two, a stuck or lost address is survivable.

## When verify fails

The message names what to fix on the host.

| Message | What to do |
| --- | --- |
| `signature is missing` | Upload the whole `signatures` folder first, then `bundle.json` |
| `answered 301/302 with a redirect` | Turn the redirect off; serve the file at the address itself |
| `may be cached for N minute(s)` | Set `Cache-Control: max-age=300` or less and clear the old copy |
| `does not match the publish log` | Upload `sources/dist/bundle.json` unchanged |
| `newest published version is N` | The host is old or cached; upload the current release and clear its cache |
| `not in sources/published.json` | Upload only a bundle made by `make sources-release` |
| `the file changed after it was signed` | Something edited the file on the host; upload it again unchanged |
| `must use HTTPS` | Use the real `https://` update address, not a test address |
| `cannot read ...` | The address is wrong or the host is down; open it in a browser |

A warning about a long cache still passes, but fix it before the next release.

## Everyday changes

### Change the recommended sources

Edit `sources/shared/recommended.json`. Only apps with support for this table read it;
older apps ignore it. Readers who chose their own sources are not affected. Update the
list when a publisher is renamed or removed. The source build checks that every listed
publisher has a pipeline in that language and that every pipeline language has a list.

### Add a source

1. Copy the closest publisher file under `sources/publishers/` to a new file; use
   lower-case words joined by hyphens for the id and the file name.
2. Set `id`, `name`, `homepage` and `site.domains`, and add the languages under
   `pipelines`, using a template: `wordpress`, `wordpress-feed`, `offset-listing`,
   `firestore-news`, `newsfirst`, `hiru`, `derana` or `ibc`.
3. Run the live check and save pages:

```bash
make sources-try ID=<publisher>/<language>
make sources-capture ID=<publisher>/<language>
make sources-test ID=<publisher>/<language>
```

4. Continue from step 4 of the broken-source routine (the diff), then release as usual.

If no existing template fits the publisher, that is new engine work, not a recipe
change. Use the closest template or leave the source out.

### Pause a source

In the pipeline entry, set

```json
"state": "paused",
"reason": "Not publishing while the site is rebuilt"
```

Release. The app stops fetching, keeps every stored story, and shows the reason. Remove
`state` and `reason` to resume. Pause is better than removing when the publisher asks for
less traffic or the site is temporarily unusable.

### Rename a source

To change the name readers see, edit only `name` and release. The id stays the same, so
nothing stored moves.

To change the id, add a new publisher file with the new id, and add a line to
`sources/retired.json`:

```json
{ "id": "old-id/si", "replaced_by": "new-id/si" }
```

Release. Installed apps follow the rename, move stored stories, saved items and reading
state, and keep the source selected. A rename chain works: `replaced_by` may point at
another renamed id.

Ids never change in place. Never edit `id` inside an existing publisher file without the
`retired.json` line, or the app sees a new source and an old one that vanished.

### Remove a source

Remove the pipeline entry from the publisher file, or delete the whole publisher file
when no language remains. Add a line to `sources/retired.json` without `replaced_by`:

```json
{ "id": "gone-id/en" }
```

Release. Stored and saved stories remain readable; the source stops fetching and
disappears from the source list.

If the publisher only wants a pause, use the pause above instead.

### Switch a WordPress site to its feed

The site's WordPress JSON is blocked, slow or gone, but its feed still works. Change the
template in the pipeline:

```json
"use": ["wordpress-feed"]
```

The template reads `{{site}}/feed/`. If the feed is elsewhere, set it:

```json
"vars": { "feed": "https://your-subsite.example/feed/" }
```

Then run the routine from step 2. The feed carries fewer stories than the JSON API, and
older pages use `?paged=`, which the template already knows. Article text falls back to
the web page.

### Undo a bad bundle

Publish earlier content as a new, higher version. The earlier file must be the exact
`bundle.json` from an older entry in `sources/published.json`:

```bash
make sources-release FROM=/path/to/older/bundle.json REASON="Undo the bad story rules"
```

Expected output includes `Republishing the content of version X as version Y.` The
release checks the file's checksum against the log, refuses an edited file, checks that
it is older than the current version, runs the content checks, then changes only the
version and published date and signs it again. Robots and saved-page tests still run.

Upload and verify as usual. Phones treat it as a newer bundle and activate it.

The app also undoes one bad recipe by itself: if a pipeline's new recipe never works and
fails three times with a recipe-type failure, the app tries the last recipe that worked
for that pipeline. A whole-bundle undo is for something worse, or when that fallback is
not enough.

### Make a spare key

The app pins two public keys: the current key and an offline spare. Make the spare
outside the repository, on a machine you trust:

```bash
make sources-keygen KEY_FILE=/path/to/ceylonnews-spare.pem KEY_ID=ceylonnews-sources-spare-ed25519-v1
```

Expected output: the private path, the public path, the key id, and the storage advice.
The private key is written to the path you named in `KEY_FILE` and never printed. Its
permissions are set so only you can read it.

- Keep two copies of the private file on separate media in separate places, offline.
- Send only the `-public.pem` file to whoever builds the app.
- Never copy the private key into the repository, a ticket, a chat or a backup that syncs
  to a shared drive.
- Never reuse a key id for a different key, and never overwrite an existing key file.
  `sources-keygen` refuses both.

The spare only works for updates if its public half was pinned in the app before the
problem. Pinning keys happens in an app release. Make the spare and pin it with the first
release, then keep it offline.

### Use the spare key

When the current private key is lost or stolen, sign one release with the spare. Its
public half must already be pinned in the installed app and in the repository's trusted
keys, or phones and `sources-verify` refuse it. Set both settings for that one command:

```bash
SOURCE_BUNDLE_SIGNING_KEY=/path/to/ceylonnews-spare.pem \
SOURCE_BUNDLE_KEY_ID=ceylonnews-sources-spare-ed25519-v1 \
make sources-release REASON="Sign this release with the spare key"
```

Expected verify output names the spare key id instead of the production id and still ends
with `PASS verify`. If the production key is gone for good, the spare becomes the current
key: make a new spare at once, pin it in the next app release, and keep the old spare
offline. If a key was stolen, stop using it at once; the compiled safety limits contain
the damage, but they do not make the key trustworthy again.

### Losing a key

| What is lost | What happens | What to do |
| --- | --- | --- |
| Current private key, spare pinned | Updates continue | Sign with the spare, then make and pin a new spare |
| Current private key, no spare pinned | No remote signing is possible | New app release; installed apps cannot be fixed remotely |
| Both private keys, public halves pinned | No remote signing is possible | New app release with new keys |
| A key may be stolen | An attacker could sign a bundle | Use the spare for one release, then rotate the spare in an app release |

### Losing an address

With **two** addresses, losing one is survivable. Publish through the other one. The app
asks every address and uses the highest valid version, so a stuck address does not hide a
good one. To move to a new address, add it to `settings.json` and publish while the old
address still works. A phone learns `update_urls` only from a bundle it already holds, so
the new address must reach phones before the old one goes away:

```json
"update_urls": ["https://new-host.example/recipes"]
```

Release through an address phones can still reach. Installed apps try `update_urls` from
the last good bundle first, then the built-in addresses.

With **one** address, losing it ends updates for installed apps. They have nothing left
to ask, so no later bundle can reach them. That cannot be repaired by publishing. Only a
new app release can restore updates, and readers must install it themselves.

Changing the built-in address list needs an app release. Adding an address through
`update_urls` does not.

## When an app release is needed

Most publisher problems are fixed by a recipe bundle: selectors, feed addresses, a
blocked WordPress API (switch to the feed), domain moves, embedded JSON, POST or GraphQL
requests, request headers, date wording, wrong titles, dates or images, junk in articles,
adverts listed as stories, image referers, browser-capable bot checks, history paging,
traffic limits, pausing or removing a source, adding a source, a bad bundle, or using a
spare key that is already pinned.

An app release is needed when:

- a new kind of paging or parsing is not in the recipe format;
- a new video provider must be drawn by the article screen;
- the engine, database or a screen has a bug;
- a fourth language is added;
- the only update address is lost;
- the current key is lost and no spare was pinned;
- the app's built-in address list or pinned keys must change.

Some things cannot be fixed at all: a site behind a CAPTCHA, login or paywall, or a site
with an invalid security certificate. Pause or remove the source and wait for the
publisher.

### Engine levels and older entries

Each recipe feature has an **engine level**: the first app version that understands it.
Every feature in the recipe format today is level 1, so every bundle is level 1. The build
writes the level it needs as `min_engine` beside each recipe. Authors never write it. An
app refuses a recipe that needs a higher level than its own.

An **`older`** entry is a fallback for apps with a lower level. The app uses the newest
entry it understands. If a fix needs a level 2 feature, write the level 2 recipe as usual
and add an `older` list whose entry avoids that feature, for apps before level 2. The
build refuses an `older` entry that does not need a lower level than the entry before it.
The format is in [SPEC section 17](SPEC.md#17-build-rules-engine-levels-and-hashes).

No level 2 feature exists yet, so the level rehearsal is proven only by tests:

- `core/ingest/src/test/kotlin/xyz/navinda/ceylonnews/ingest/recipe/BundleReaderTest.kt`,
  test `an older revision is used when the newest needs a newer engine`: the app picks the
  older entry. Run it with `make android-test`.
- `tools/sources/src/test/kotlin/xyz/navinda/ceylonnews/sources/recipe/BundleBuildTest.kt`,
  test `an older entry that needs the same level fails`: the build refuses a bad `older`
  entry. Run it with `make sources-recipes`.

These tests use test recipes marked as level 2, because no real feature is. The file
`sources/engine-levels.json` records the level of each app version. Record one with
`make sources-engine-level VERSION=<major.minor.patch>`, and add `LEVEL=2` only when the
level changes.

### App release checklist

1. **Package a published bundle unchanged.** Use the `bundle.json` and its signature
   from a release recorded in `sources/published.json`. Do not rebuild the bundle during
   the app release: a fresh build has different bytes and a different checksum, and
   phones would treat its version as already seen. Compare the packaged file's sha256
   with the log entry before shipping.
2. **Record the app version.** When the version in `version.properties` is final, run:

```bash
make sources-engine-level VERSION=<major.minor.patch>
```

   Pass `LEVEL=<n>` only when the engine level changed; the default is 1. Commit
   `sources/engine-levels.json` with the release. It tells later bundle authors which app
   versions can use a recipe.

3. **Build the release.** Run `make android-release-apk` for an installable APK (see
   [Installable release APK](#installable-release-apk)). `make android-release` builds the
   AAB bundle at `app/build/outputs/bundle/release/app-release.aab`, which phones cannot
   install. Both builds use the catalog settings below. A release build must refuse when
   there is no update address, fewer than two public keys are pinned, or the packaged
   bundle is not in the publish log, byte for byte. If it does not refuse, fix the build
   before shipping; do not work around it.
4. **Check that updates reach the release build.** Put the built release on a test phone.
   Confirm it accepts the packaged bundle, shows the expected version and sources, and
   receives a newer test bundle from the same address through Settings → **Check now**.
5. **Check the keys.** The build pins the current public key and the offline spare.
   Neither private key is in the repository. If a key changed, pin the new public half
   and record the change.

### Installable release APK

`make android-release-apk` builds the release APK at
`app/build/outputs/apk/release/app-release.apk`. It runs the same checks as
`make android-release` and refuses in the same cases. The build reads each setting from a
Gradle property first, then from an environment variable, in `app/build.gradle.kts`. The
update address is already set to `https://ceylon-news.navinda.me` in `gradle.properties`:

| Setting | Gradle property | Environment variable | Read into | Value |
| --- | --- | --- | --- | --- |
| Update addresses | `catalogUpdateUrls` | `CATALOG_UPDATE_URLS` | `BuildConfig.CATALOG_UPDATE_URLS` | HTTPS addresses separated by commas or spaces. No local or private host, query, fragment or login |
| Spare key id | `catalogSpareKeyId` | `SOURCE_BUNDLE_SPARE_KEY_ID` | `BuildConfig.CATALOG_SPARE_KEY_ID` | The id you gave `make sources-keygen`. It must differ from the production id |
| Spare public key | `catalogSparePublicKey` | `SOURCE_BUNDLE_SPARE_PUBLIC_KEY` | `BuildConfig.CATALOG_SPARE_PUBLIC_KEY` | The full `-public.pem` file from `make sources-keygen`, or its base64 body without the BEGIN and END lines |

The release build needs the spare key settings:

```bash
SOURCE_BUNDLE_SPARE_KEY_ID=ceylonnews-sources-spare-ed25519-v1 \
SOURCE_BUNDLE_SPARE_PUBLIC_KEY="$(cat /path/to/ceylonnews-spare-public.pem)" \
make android-release-apk
```

Notes:

- The build accepts either the PEM file as written by `make sources-keygen` or the base64
  body without its BEGIN and END lines. It validates the decoded Ed25519 key in both forms.
- The build also needs `sources/dist/bundle.json` and `sources/dist/bundle.sig` from the last
  `make sources-release`, and that version must be in `sources/published.json`. If you
  release again, build the APK again, because the APK packs the bundle as it is now.
- The build refuses and lists each problem when an update address is missing or not HTTPS,
  a spare key is missing or is not an Ed25519 public key, the spare id is the production
  id, the bundle or its signature is missing, or the bundle is not in the publish log.
- The APK is signed with the app's signing material configured outside the repository.
  Without it the file is `app-release-unsigned.apk` and will not install. Never copy keys
  or passwords into the repository.
- To install, copy the APK to the phone and open it. Allow installs from that source.

## Fetching break drills

`make sources-drill` runs every break drill on the same engine the tools and the app use: the fourteen
fetching drills here and the fourteen content drills below. Each drill
has an invented publisher with a pair of recipe files: the old one breaks, and the edited one passes
with no change to the engine. Read a pair when a real site breaks in the same way. The tests live in
`tools/sources/src/test/`, and the pairs, routes and pages in `tools/sources/src/test/resources/drills/`.
Each drill folder holds `before.json` and `after.json` (the edited publisher file, or only a retired
list), `routes.json` for the invented answers, and the pages it serves.

| Drill | What broke | The edit (compare the pair) |
| --- | --- | --- |
| `feed-removed` | The feed answers 404 | Read the news page as HTML: `latest.parse.as` `html` with the card selectors |
| `wordpress-blocked` | The JSON API answers 403 | `use` `wordpress-feed` in place of `wordpress` |
| `new-domain` | The old domain redirects to the new one | `homepage` on the new domain, `site.domains` with both, and `site.host_aliases` |
| `complete-rebuild` | The old API address now serves a web page | A new `latest` for the new API and `article.body` for the new page |
| `embedded-json` | Cards are gone; the stories sit in a script tag | `latest.parse` reads the JSON in the page with `embedded` |
| `post-api` | The API answers 405 to GET | `latest.fetch` with `method` `POST` and a `body` |
| `token-request` | The API needs a key from the home page | `latest.fetch.prepare` takes the key and puts `{token}` in the address |
| `rejected-headers` | The API answers 406 to our `Accept` header | `site.headers` with the media type the API asks for |
| `bot-check` | A security check answers the list | `latest.fetch.via` `["http", "browser"]`; the browser is asked only after the check |
| `repeated-history-page` | Page 2 repeats page 1 | Another pager, `offset` with `step`; `sources-walk` reports the repeat before the fix |
| `less-traffic` | The publisher answers 429 to quick requests | `site.robots.delay_ms` and a longer `every_minutes` |
| `source-paused` | Maintenance answers 503 | `state` `paused` with a `reason`; the bundle then tells phones to stop |
| `source-removed` | The site answers 410 | Delete the publisher file and list the id in `retired.json` |
| `new-source-added` | No publisher file yet | A new publisher file with a template |

Each drill runs through the same tools as a live source: `try` for the list and article phases,
`walk` for older pages, and the bundle build for pause and removal. A failing drill is reported as the
first phase that fails, with the answer the publisher gave. For a new drill, add a folder with the same
files and a test in `SourceDrillsTest`; the test checks that the folder is listed.

The phone's HTTP path reads the bot-check markers from the installed bundle, so a security check
answered over HTTP is reported as `bot_check`, and a recipe with `via` `["http", "browser"]` asks the
browser. `core/data`'s `BotCheckBundleTest` proves this with a fake browser.

## Content break drills

These drills cover wrong or missing content from a publisher that still answers. Each pair is the
same kind of file as above: the old recipe breaks in the way named, and the edited one passes.

| Drill | What broke | The edit (compare the pair) |
| --- | --- | --- |
| `categories-split` | The newest list became one page per section | `latest.lists`, one entry per section, each with `vars` for the address |
| `changed-classes` | Cards have new class names | `latest.parse.items` and the field selectors |
| `new-date-format` | Dates now read month first, `12/03/2026` | `dates.order` `mdy`; use `dates.formats` for any other layout |
| `wrong-date` | The first `<time>` on a card is now the update time | Select the published one, such as `time.published` |
| `wrong-title` | Titles end with the site name | `card.title` with `$add` and a `cut_end` step |
| `wrong-image` | The site's shared image is found first | `article.image.reject` with `$add` |
| `image-referer` | The picture host refuses an article address as referer | `article.image.referer` `site` |
| `missing-article-text` | The article text moved to another container | `article.body` selects the new container; until then the excerpt is shown |
| `junk-in-articles` | A sign-up sentence sits inside the text | `article.clean.anywhere` with a `cut` for that exact sentence |
| `adverts-in-list` | Sponsored cards are listed as stories | `latest.links` with a `drop` on the advert address |
| `half-missing` | Some stories moved to another path, and the filter drops them | `links.keep` lists both paths |
| `older-stories-gone` | The archive's second page answers 410 | `history` `none` with the reason; `walk` then has nothing to walk |
| `image-address-moved` | The picture host moved and the old address answers 404 | `article.image.from` with `$first`, the host replaced by an extractor `replace` |
| `new-source-sinhala` | A new Sinhala source with no publisher file yet | A Sinhala publisher file under `pipelines.si`; no code and no template needed |

`try` reports these directly. It now also fetches each article's lead image the way the app will,
with the recipe's referer, and fails on an error status. It prints the image address and referer, the
article text, and a line when only the excerpt is shown. `wrong-date`, `wrong-title`, `wrong-image`,
`junk-in-articles` and `half-missing` are visible in those lines and in the list counts (`N shown;
M rejected`).

## Reference

### Files

| Path | What it is |
| --- | --- |
| `sources/publishers/<id>.json` | One publisher and its pipelines; usually the only file you edit |
| `sources/shared/templates/` | Shared recipes for WordPress, feeds, Firestore, offset lists and publishers |
| `sources/shared/defaults.json` | Rules applied to every pipeline |
| `sources/shared/words/` | Month names, relative phrases and labels per language |
| `sources/shared/bot-checks.json` | Markers that identify a security check |
| `sources/shared/ad-hosts.json` | Extra hosts blocked in the browser |
| `sources/settings.json` | `update_urls` and limits for the whole bundle |
| `sources/retired.json` | Renamed and removed pipeline ids |
| `sources/engine-levels.json` | Engine level of every released app version |
| `sources/published.json` | The publish log; the only source of version numbers |
| `sources/dist/` | The released bundle and signature; commit it after a release and upload it to the host |
| `sources/SPEC.md` | The full recipe format |
| `tools/sources/systemd/` | Example user service and timer files for the nightly check |
| `corpus/index/` | Committed index and expected digests for each saved pipeline |
| `corpus/` (other files) | Saved pages and expected results; never committed, back them up privately |

### Commands

| Command | Does |
| --- | --- |
| `make sources-check ID=` | Live check of one pipeline, or of every pipeline that needs no browser when no id is given |
| `make sources-check FRESH=1` | Start the check report again |
| `make sources-nightly` | Run the nightly check, keep today's short report, alert after two bad runs and prune reports older than 60 days |
| `make sources-try ID=` | Run one recipe live and print every phase |
| `make sources-walk ID= PAGES=` | Walk older pages and check order, dates and covers |
| `make sources-capture ID=` | Save the pages a pipeline reads |
| `make sources-read ID=` | Print saved articles' titles, dates, images and text |
| `make sources-test ID=` | Compare saved pages with expected results |
| `make sources-test ACCEPT=1` | Replace expected results with today's output |
| `make sources-diff` | Show which pipelines' output changed |
| `make sources-robots` | Check addresses against robots.txt, for every recipe or only `ID=`; part of release |
| `make sources-release REASON=` | Test, sign the next version and write `sources/dist/` |
| `make sources-release FROM=` | Publish older content as the next version |
| `make sources-release FORCE=1` | Publish unchanged content again |
| `make sources-release DRY_RUN=1` | Sign and verify without touching `sources/dist/` |
| `make sources-verify URL=` | Download from a host exactly as the app would |
| `make sources-verify URL= LOCAL=1` | Test a loopback HTTP server; real addresses still use HTTPS |
| `make sources-keygen KEY_FILE= KEY_ID=` | Make a key pair; prints only the public half |
| `make sources-engine-level VERSION=` | Record an app version's engine level |
| `make sources-show ID=` | Print one merged recipe and the file each value came from |
| `make sources-drill` | Run every break drill with Gradle on this machine; report in `tools/sources/build/drills/report.md` |
| `make sources-build` | Build and sign a preview under `build/sources-preview/` |

### Versions and the publish log

The next version is one higher than every version in `sources/published.json`,
`sources/dist/` and any address passed with `URL=`. Every release adds an entry with the
version, sha256, published date and reason. The reason is one line and must say why the
bundle changed.

The app ignores a version it has already seen, even if that bundle was undone. That is
why an undo is a new higher version, never a re-upload of the old one. An app release
must package a bundle from the log byte for byte; otherwise a later real release with
that version is ignored as already seen.

`your earlier bundle` for an undo comes from your own archive or from the host before it
is replaced. It must match a log checksum exactly; editing it, or using a bundle that
was never published, is refused.

### What the app does with an update

1. Ask `update_urls` from the last good bundle, then the built-in addresses, in order.
2. For each address, download `bundle.json`, hash it, and download
   `signatures/<hash>.sig`. No redirects, HTTPS only.
3. Verify the signature against the two pinned public keys. A bad signature keeps the
   current bundle and records the error.
4. Take the highest valid version above every version this phone has activated.
5. Activate it for new work. Reading state, saved stories and history stay.

Results: a newer version activates; the same version is a success; an older version is
ignored and recorded. A host offering nothing newer does not stop the next address.

### Safety rules

- Never put a private key, token or password in the repository, a ticket or a chat.
- Never commit publishers' pages. Live checks are small and polite, and never access an
  address that robots.txt disallows.
- Only release through `make sources-release`; it signs through the Gradle task and
  never reads the private key itself.
- Do not hand-edit `sources/dist/` or `sources/published.json`.
- Keep the publish log and the earlier bundles; they are how an undo and an app release
  prove which bytes were published.
