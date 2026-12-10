# Sri Lankan news coverage audit

Checked 2026-12-10 with unauthenticated HTTP requests, the ingest pipeline's
live audit, Android Chrome and a three-page archive walk. The catalog now
covers every national newspaper group with a reachable web edition and the main
broadcast and online outlets.

## Coverage after this pass

- 45 sources and 57 language pipelines.
- English: 24 pipelines.
- Sinhala: 20 pipelines.
- Tamil: 13 pipelines.

Publisher groups represented:

- Associated Newspapers of Ceylon (Lake House): Daily News, Sunday Observer,
  Dinamina, Silumina and Thinakaran.
- Wijeya Newspapers: Daily Mirror, Daily FT, Lankadeepa, Ada, The Sunday Times
  and Tamil Mirror.
- Upali Newspapers: Divaina and The Island.
- Liberty Publishers: Aruna and The Morning.
- Ceylon Newspapers: Ceylon Today and Mawbima.
- Express Newspapers: Virakesari.
- Broadcast: Hiru, Derana, Newsfirst, Siyatha News, Neth News and ITN News.
- Online and specialist: Ada, Anidda, Athavan News, Colombo Telegraph,
  EconomyNext, JJ News, Lanka Business Online, Lanka News Web, LankaXpress,
  Mawbima, Newswire, Puthiya Kural, Sri Lanka Mirror, Tamilwin, Thamilan,
  The Examiner and Virakesari.
- State and international: News.lk, Lankapuvath, BBC and Al Jazeera.

## Sources added in this pass

| Source | Language | Discovery | Archive |
| --- | --- | --- | --- |
| Daily News | en | RSS | WordPress REST |
| Sunday Observer | en | RSS | WordPress REST |
| Ceylon Today | en | HTML listing | WordPress REST |
| EconomyNext | en | RSS | WordPress REST |
| Colombo Telegraph | en | RSS | WordPress REST |
| The Examiner | en | RSS | listing pages |
| Lanka News Web | en | RSS | WordPress REST |
| Sri Lanka Mirror | en | HTML listing | none: cursors repeat |
| Newswire | en | RSS | WordPress REST |
| LankaXpress | en | RSS | WordPress REST |
| Dinamina | si | RSS | WordPress REST |
| Silumina | si | RSS | WordPress REST |
| Mawbima | si | RSS | WordPress REST |
| Aruna | si | HTML listing | none: cursors repeat |
| Anidda | si | RSS | WordPress REST |
| Siyatha News | si | RSS | WordPress REST |
| ITN News | si | HTML listing, browser | none: Cloudflare challenge |
| Thinakaran | ta | RSS | WordPress REST |
| Tamil Mirror | ta | HTML listing | none: cursors repeat |
| Tamilwin | ta | HTML listing | none: cursors repeat |
| Athavan News | ta | RSS | WordPress REST |
| JJ News | ta | RSS | WordPress REST |
| Puthiya Kural | ta | HTML listing | none: no pagination |
| Thamilan | ta | HTML listing | none: cursors repeat |

## Verification

- `:tools:sources:live` with a limit of eight articles per pipeline completed
  every HTTP-added pipeline. Most returned `passed`; Dinamina and Sunday
  Observer returned `feed_only` for one short item each: a brief and a photo
  gallery whose publisher page has no fuller body, so the feed summary is the
  legitimate fallback.
- Thamilan and ITN require the Android browser renderer. The live audit reports
  them as `device_required`. Both article pages were loaded in Android Chrome on
  the emulator: Thamilan's client-rendered body and ITN's Cloudflare-protected
  listing rendered their full Sinhala and Tamil text.
- A sample article from every added source returned full body text through the
  configured selector. The audit recorded 126 to 9,862 code points per article
  and images on every added pipeline.
- Article lead images returned HTTP 200 with an image content type for every
  sampled HTTP source that publishes `og:image`. Anidda and ITN publish their
  lead image inside the article body; the audit confirmed an image in the
  extracted document.
- A three-page archive walk returned 31 to 148 distinct, older URLs for every
  enabled archive. All sixteen WordPress REST walks returned 146 to 148 unique
  articles across three pages.
- The final full audit also exercised existing sources. Hiru and Puthiya Kural
  returned an anti-bot interstitial to that datacenter request; both passed
  earlier runs and render in Android Chrome, so the catalog keeps their HTTP
  pipelines. Lankapuvath remains a publisher-side database outage.

## Checked but not added

| Publisher | Language | Reason |
| --- | --- | --- |
| Uthayan | ta | `newuthayan.com` did not resolve from the audit environment; `uthayan.com` is an account-suspended page. |
| Thinakkural | ta | `thinakkural.lk` returned HTTP 522; `thinakkural.com` returned a 15-byte placeholder. |
| Sudar Oli | ta | The publisher domain returns a Cloudflare 403 and has no public article pages. |
| Eelanadu | ta | The domain is parked for sale. |
| Ravaya | si | The domain has no DNS address. |
| Rivira and The Nation | si/en | `rivira.lk` has no DNS address; `nation.lk/online` is a general content portal without the newspaper's news feed. |
| Lakbima | si | The domain has no DNS address. |
| Deshaya and Sathhanda | si | The domains refuse connections. |
| Randiwa | si | The domain has no DNS address. |
| Resa | si | The feed and homepage stop at 20 October 2026; the weekly has not published since. |
| Vaikarai | ta | The domain has no DNS address. |
| Rupavahini | si | The feed's newest item is from October 2023 and the site exposes no current news listing. |
| Swarnavahini and Shakthi TV | si/ta | The sites publish programme catalogues, not news articles. |
| Lankasri | ta | Its listing is an aggregator whose Sri Lankan articles point at Tamilwin, which is in the catalog. |
| Colombo Page | en | The former news domain now serves an unrelated gambling site. |
| Roar Media | en | Every request returns a Cloudflare 403. |
| Groundviews | en | Accessible, but it is a citizen-analysis platform rather than a daily news publisher; left out to keep the news catalog focused. |
| Lanka Truth and Lanka C News | si | Active secondary online outlets; left out because the national print and broadcast titles already cover their reporting. |
