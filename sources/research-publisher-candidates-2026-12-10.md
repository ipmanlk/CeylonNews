# Sri Lankan publisher candidates

Checked 2026-12-10 with direct unauthenticated HTTP GETs. These publishers are absent from the current source catalog. All discovery and sample article text was present in ordinary HTTP responses; no browser rendering was needed. “About” statements are attributed to the publishers themselves.

## Lanka Business Online — English

**Best low-friction addition.** Its [About Us page](https://www.lankabusinessonline.com/about-us/) returned `200 text/html`; it says Lanka Business Online (Private) Limited launched in 1998 and describes itself as an established local media-industry publisher.

- [RSS feed](https://www.lankabusinessonline.com/feed/) returned `200 application/rss+xml; charset=UTF-8` (82,016 bytes read) and parsed as RSS 2.0. A current item, “United States Announces $15 Million Initiative to Strengthen Sri Lanka’s Digital Infrastructure,” links to [its article](https://www.lankabusinessonline.com/2026/12/09/united-states-announces-15-million-initiative-to-strengthen-sri-lankas-digital-infrastructure/) and is dated `Wed, 09 Dec 2026 06:25:13 +0000`. Its `content:encoded` contains article text and an image.
- The article returned `200 text/html`; its title is in `h1` and six paragraphs are present in `.entry-content`. The first-party image [`Image-1-1024x683.jpg`](https://www.lankabusinessonline.com/wp-content/uploads/2026/12/Image-1-1024x683.jpg) returned `200 image/jpeg` (126,355 bytes).
- [robots.txt](https://www.lankabusinessonline.com/robots.txt) returned `200 text/plain`: it disallows `/wp-admin/`, allows `/wp-admin/admin-ajax.php`, and publishes a sitemap. The feed and article paths are not disallowed.

**Implementation fit:** use RSS discovery with browser disabled; feed content already carries body text and article imagery.

## Virakesari — Tamil

**Useful Tamil daily, with a URL-shape caveat.** Its [About page](https://www.virakesari.lk/about) returned `200 text/html`; the publisher describes Virakesari as a leading Tamil daily, says its first edition was published on 6 August 1930, and identifies Express Newspapers (Ceylon) as its owner.

- [Local-news listing](https://www.virakesari.lk/category/local) returned `200 text/html` (about 86 KB) with Tamil article links, timestamps and card images. For example, it links to article `269816` and a `cdn.virakesari.lk` thumbnail.
- **Preserve the trailing slash on article URLs.** The listing's [`/article/269816` link](https://www.virakesari.lk/article/269816) returned a 1,138-byte generic “404 - Not Found” HTML page despite HTTP status `200`. The slash form [ `/article/269816/`](https://www.virakesari.lk/article/269816/) returned the actual article (`200 text/html`, about 76 KB), with its Tamil title, publication details and body text embedded in the response. Its `og:image` URL, [`thumb_large_20.jpg`](https://cdn.virakesari.lk/uploads/post/featured_image/269816/thumb_large_20.jpg), returned `200 image/jpeg` (271,644 bytes).
- [robots.txt](https://www.virakesari.lk/robots.txt) returned `200 text/plain` with `User-agent: *` and an empty `Disallow:`. No alternate feed was advertised on the listing; `/feed/` returned `500`, while `/rss` and `/rss.xml` returned `404`.

**Implementation fit:** HTML discovery from `/category/local`, selecting `/article/` links; append `/` to each discovered article URL before extraction. Do not configure the tested feed paths.

## Newsfirst — Sinhala, English and Tamil

**Strong language-diversity option.** The [About Us page](https://www.newsfirst.lk/about-us) returned `200 text/html`; it says News 1st provides reporting “in all 3 languages; Sinhala, English and Tamil” and describes three corresponding news websites.

- All three official listings returned HTML `200`: [English](https://www.newsfirst.lk/latest-news), [Sinhala](https://www.newsfirst.lk/sinhala/latest-news), and [Tamil](https://www.newsfirst.lk/tamil/latest-news). Responses were about 205–236 KB and each contained 15 article links.
- A Tamil article linked by the [Tamil listing](https://www.newsfirst.lk/tamil/latest-news) returned `200 text/html` (about 406 KB). Its Tamil `h1`, date/byline and article paragraphs were in the response. The article's [`og:image`](https://cdn.newsfirst.lk/tamil-uploads/2026/12/Site%20%281%29-561892_850x460.jpg) on `cdn.newsfirst.lk` returned `200 image/jpeg` (39,873 bytes).
- [robots.txt](https://www.newsfirst.lk/robots.txt) returned `200 text/plain` with `User-agent: *` and `Allow: /`. `/feed/` returned `403` with an HTML challenge page, not an RSS feed.
- The publisher's own pages use the offset API `PostPagination/{page}/{pageSize}/` on `apienglish.newsfirst.lk`, `apisinhala.newsfirst.lk` and `apitamil.newsfirst.lk`. Each returned `200 application/json` with `rowCount` and `postResponseDto`; offsets 0, 1 and 2 returned distinct posts with `post_url`, `date_gmt`, rendered title/excerpt and a first-party `images.post_thumb`. The article links use `/`, `/sinhala/` and `/tamil/` paths respectively.

**Implementation fit:** use the three HTML listing paths as separate language discoveries with browser disabled, and the publisher's offset API for archive pages. Article text is server-rendered. Treat `/feed/` as unavailable. Article-page image metadata is available if a listing card lacks a thumbnail.
