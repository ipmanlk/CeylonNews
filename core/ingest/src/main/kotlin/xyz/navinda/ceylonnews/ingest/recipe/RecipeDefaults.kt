package xyz.navinda.ceylonnews.ingest.recipe

/**
 * The defaults the recipe format gives to fields the build fills in, so the app has
 * no defaults of its own to disagree with the build.
 */
object RecipeDefaults {
    const val TIMEZONE = "Asia/Colombo"

    const val BROWSER_QUIET_MS = 1_500
    const val BROWSER_MAX_MS = 20_000
    const val LISTING_EVERY_MINUTES = 60
    const val LISTING_LIMIT = 50

    const val HISTORY_ORDER_SLACK_MINUTES = 0
    const val HISTORY_JOINS_HOME = true
    const val HISTORY_MAX_AGE_DAYS = 365
    const val HISTORY_RECHECK_DAYS = 3

    const val PAGER_TIME_OVERLAP_MS = 1_000
    const val PAGER_PAGE_FIRST = 1
    const val PAGER_OFFSET_FIRST = 0

    const val FILL_PAGE_MAX = 6
    const val FILL_PAGE_MAX_CEILING = 10

    const val IMAGE_MIN_WIDTH = 64

    const val QUALITY_MIN_CHARS = 200
    const val QUALITY_MIN_CHARS_SELECTED = 60
    const val QUALITY_MAX_LINK_SHARE = 0.5
    const val QUALITY_NEEDS_SENTENCE = true
    const val QUALITY_IMAGE_CREDIT = 50
    const val QUALITY_EMBED_CREDIT = 200
    const val QUALITY_PHRASE_LIST = "related"
    const val QUALITY_PHRASE_MAX = 1

    val PHRASE_LISTS: Set<String> = setOf("promo", "tags", "read_more", "related", "legal")

    val IMAGE_LAZY_ATTRIBUTES: List<String> = listOf("data-src", "data-original", "data-lazy-src")

    val IMAGE_REJECT: List<RecipePattern> =
        listOf(RecipePattern("""(?i)/(?:logo|placeholder|blank|spacer|pixel|1x1)[^/]*\.\w+$"""))

    val IMAGE_FROM: List<ImageSource> = listOf(
        ImageSource.Given(Extractor(meta = "og:image")),
        ImageSource.Given(Extractor(meta = "twitter:image")),
        ImageSource.Card,
        ImageSource.Body
    )

    val ARTICLE_FROM: List<ArticleSource> = listOf(
        ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}")),
        ArticleSource(
            kind = ArticleAs.EXCERPT,
            quality = QualityOverride(minChars = 1, minCharsSelected = 1, needsSentence = false)
        )
    )

    val ARTICLE_BODY: Value = Value.Many(listOf(Extractor(readable = true)))

    val ARTICLE_TITLE: Value = Value.Many(
        listOf(
            Extractor(meta = "og:title"),
            Extractor(ld = "headline"),
            Extractor(css = "h1")
        )
    )

    val ARTICLE_PUBLISHED: Value = Value.Many(
        listOf(
            Extractor(ld = "datePublished"),
            Extractor(meta = "article:published_time"),
            Extractor(css = "time[itemprop=datePublished]", attr = "datetime")
        )
    )

    val ARTICLE_UPDATED: Value = Value.Many(
        listOf(
            Extractor(ld = "dateModified"),
            Extractor(meta = "article:modified_time")
        )
    )

    val CARD_TITLE: List<TextOp> = listOf(
        TextOp(cut = RecipePattern("""\{\{[^{}]*\}\}""")),
        TextOp(
            cutEnd = RecipePattern(
                """(?i)\s*(?:[-–—:|·]\s*|\(\s*)\d[\d,]*\s*(?:views?|hits?|comments?)\s*\)?"""
            )
        )
    )

    val CARD_EXCERPT: List<TextOp> = listOf(
        TextOp(cut = RecipePattern("""\{\{[^{}]*\}\}""")),
        TextOp(cutFrom = RecipePattern("""(?i)the post .{1,300}? appeared first on"""))
    )

    val CLEAN: Clean = Clean(
        remove = listOf(
            ".sharedaddy",
            ".jp-relatedposts",
            ".addtoany_share_save_container",
            "ins.adsbygoogle"
        ),
        removeWords = listOf(
            "advert",
            "advertisement",
            "ad-banner",
            "also-read",
            "banner-ad",
            "banner-ads",
            "breadcrumb",
            "comment",
            "comments",
            "cookie",
            "follow-us",
            "hit-count",
            "jp-relatedposts",
            "more-link",
            "most-read",
            "newsletter",
            "outbrain",
            "popular-posts",
            "post-sharing",
            "post-tags",
            "post_tags",
            "print-button",
            "print-btn",
            "print-icon",
            "print-link",
            "print-this",
            "read-more",
            "recommend",
            "related",
            "screen-reader",
            "share-buttons",
            "share-icons",
            "share-links",
            "sidebar-area",
            "sidebar-widget",
            "social-icons",
            "social-links",
            "social-share",
            "social-sharing",
            "subscribe",
            "taboola",
            "trending-now",
            "trending-posts",
            "view-count",
            "whatsapp",
            "widget-area"
        ),
        leading = emptyList(),
        trailing = listOf(
            BlockOp(dropIf = RecipePattern("""(?i)^the post .{1,300}? appeared first on""")),
            BlockOp(dropWords = "promo"),
            BlockOp(dropWords = "tags")
        ),
        anywhere = listOf(
            BlockOp(cut = RecipePattern("""\{\{[^{}]*\}\}""")),
            BlockOp(dropWords = "read_more")
        ),
        tidy = Tidy()
    )

    val QUALITY: Quality = Quality()
}
