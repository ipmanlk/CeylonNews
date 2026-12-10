package xyz.navinda.ceylonnews.ingest.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The validated source catalog distributed to the app. */
@Serializable
data class SourceBundle(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("bundle_version") val bundleVersion: Long = 1,
    @SerialName("published_at") val publishedAt: String = "2000-01-01T00:00:00Z",
    @SerialName("key_id") val keyId: String = SourceBundleSignature.PRODUCTION_KEY_ID,
    val sources: List<SourceConfig> = emptyList()
)

/** One news source and its per-language pipelines. */
@Serializable
data class SourceConfig(
    val id: String,
    val name: String,
    val homepage: String? = null,
    val revision: Int,
    /** Zone used when a feed or page date carries no offset. */
    val timezone: String = "Asia/Colombo",
    val robots: RobotsConfig = RobotsConfig(),
    val languages: List<SourceLanguage> = emptyList()
)

/** One language pipeline for a source. */
@Serializable
data class SourceLanguage(
    val language: String,
    @SerialName("max_items") val maxItems: Int = 5,
    @SerialName("head_items") val headItems: Int = 2,
    @SerialName("refresh_minutes") val refreshMinutes: Int = 60,
    val timezone: String? = null,
    @SerialName("site_host") val siteHost: String? = null,
    @SerialName("date_formats") val dateFormats: List<String> = emptyList(),
    @SerialName("date_style") val dateStyle: DateStyle = DateStyle.Dmy,
    /** Ambiguous zone abbreviations this source actually uses, e.g. IST → +05:30. */
    @SerialName("zone_abbreviations") val zoneAbbreviations: Map<String, String> = emptyMap(),
    val discovery: DiscoveryConfig,
    val extraction: ExtractionConfig = ExtractionConfig(),
    val validation: ValidationConfig = ValidationConfig(),
    val transformation: TransformationConfig = TransformationConfig(),
    @SerialName("quality_gate") val qualityGate: QualityGateConfig? = null,
    val archive: ArchiveConfig = ArchiveConfig()
)

/** How older articles can be requested after the newest page has been read. */
@Serializable
data class ArchiveConfig(
    val type: ArchiveType = ArchiveType.None,
    val transport: ArchiveTransport = ArchiveTransport.Http,
    val url: String? = null,
    @SerialName("page_size") val pageSize: Int = 50,
    val fields: String = "date_gmt,link,title,excerpt",
    /** Query parameter used by feed and listing pagination, e.g. `paged`. */
    val param: String? = null,
    @SerialName("first_page") val firstPage: Int = 2,
    /** Path template for paginated listings and APIs, e.g. `/page/{page}/`. */
    val path: String? = null,
    @SerialName("max_pages_per_run") val maxPagesPerRun: Int = 2,
    @SerialName("max_age_days") val maxAgeDays: Int = 365,
    /** Why a pipeline cannot walk older pages. Required for [ArchiveType.None]. */
    val reason: String? = null
)

@Serializable
enum class ArchiveType {
    @SerialName("wordpress-rest")
    WordPressRest,

    @SerialName("feed-page")
    FeedPage,

    @SerialName("listing-page")
    ListingPage,

    @SerialName("offset-rest")
    OffsetRest,

    @SerialName("none")
    None
}

@Serializable
enum class ArchiveTransport {
    @SerialName("http")
    Http,

    @SerialName("browser")
    Browser
}

@Serializable
enum class DiscoveryType {
    @SerialName("rss")
    Rss,

    @SerialName("html")
    Html
}

@Serializable
data class DiscoveryConfig(
    val type: DiscoveryType,
    val url: String,
    val browser: Boolean = false,
    @SerialName("link_selectors") val linkSelectors: List<String> = emptyList(),
    @SerialName("url_rules") val urlRules: List<UrlRule> = emptyList(),
    val item: ItemConfig? = null,
    /**
     * A cheap listing page whose cards carry the same thumbnails a feed may
     * omit. It is fetched at most once per refresh and only when a candidate
     * has no feed image.
     */
    @SerialName("thumbnail_listing") val thumbnailListing: ThumbnailListingConfig? = null,
    /**
     * Reads one article page per card when the listing and feed leave a
     * thumbnail empty. The page read is bounded per refresh.
     */
    @SerialName("thumbnail_page") val thumbnailPage: Boolean = false,
    /** Overrides a publisher's incorrect response charset for this document. */
    val charset: String? = null
)

/** One listing page used to fill feed items that ship without an image. */
@Serializable
data class ThumbnailListingConfig(
    val url: String,
    @SerialName("link_selector") val linkSelector: String = "a[href]",
    @SerialName("image_selector") val imageSelector: String? = null,
    @SerialName("image_attribute") val imageAttribute: String? = null
)

/** Metadata selectors for an HTML listing card, relative to the card element. */
@Serializable
data class ItemConfig(
    @SerialName("title_selector") val titleSelector: String? = null,
    @SerialName("excerpt_selector") val excerptSelector: String? = null,
    @SerialName("image_selector") val imageSelector: String? = null,
    @SerialName("image_attribute") val imageAttribute: String? = null,
    /** Card text or element attribute that carries the published time. */
    @SerialName("timestamp_selector") val timestampSelector: String? = null,
    @SerialName("timestamp_attribute") val timestampAttribute: String? = null
)

@Serializable
enum class UrlRuleType {
    @SerialName("filter_prefix")
    FilterPrefix,

    @SerialName("filter_not_prefix")
    FilterNotPrefix,

    @SerialName("filter_contains")
    FilterContains,

    @SerialName("filter_not_contains")
    FilterNotContains,

    @SerialName("filter_regex")
    FilterRegex,

    @SerialName("prepend")
    Prepend,

    @SerialName("append")
    Append,

    @SerialName("regex_replace")
    RegexReplace,

    @SerialName("normalize")
    Normalize
}

@Serializable
data class UrlRule(
    val type: UrlRuleType,
    val value: String = "",
    val pattern: String = "",
    val replacement: String = "",
    val condition: PrependCondition = PrependCondition.Always
)

@Serializable
enum class PrependCondition {
    @SerialName("always")
    Always,

    @SerialName("if_relative")
    IfRelative,

    @SerialName("if_protocol_relative")
    IfProtocolRelative
}

@Serializable
data class ExtractionConfig(
    val browser: Boolean = false,
    @SerialName("allow_images") val allowImages: Boolean = false,
    @SerialName("allow_scripts") val allowScripts: List<String> = emptyList(),
    @SerialName("allow_xhr") val allowXhr: List<String> = emptyList(),
    val content: ContentConfig = ContentConfig()
)

@Serializable
data class ContentConfig(
    @SerialName("scope_selector") val scopeSelector: String? = null,
    @SerialName("title_selector") val titleSelector: String? = null,
    @SerialName("prune_selector") val pruneSelector: String? = null,
    @SerialName("image_selector") val imageSelector: String? = null,
    @SerialName("dismiss_selectors") val dismissSelectors: List<String> = emptyList(),
    /** Opt-in: parse a leading date from the body when no feed or page date exists. */
    @SerialName("body_dateline") val bodyDateline: Boolean = false
)

@Serializable
enum class DateStyle {
    @SerialName("dmy")
    Dmy,

    @SerialName("mdy")
    Mdy
}

@Serializable
data class ValidationConfig(
    val skip: List<ValidationRule> = emptyList(),
    val require: List<ValidationRule> = emptyList()
)

@Serializable
enum class ValidationField {
    @SerialName("title")
    Title,

    @SerialName("body")
    Body,

    @SerialName("any")
    Any
}

@Serializable
enum class ValidationRuleType {
    @SerialName("contains")
    Contains,

    @SerialName("not_contains")
    NotContains,

    @SerialName("regex")
    Regex,

    @SerialName("equals")
    Equals,

    @SerialName("not_equals")
    NotEquals,

    @SerialName("min_length")
    MinLength,

    @SerialName("max_length")
    MaxLength
}

@Serializable
data class ValidationRule(
    val field: ValidationField = ValidationField.Any,
    val type: ValidationRuleType,
    val value: String = "",
    val pattern: String = "",
    @SerialName("case_sensitive") val caseSensitive: Boolean = false
)

@Serializable
data class TransformationConfig(
    val replace: List<ReplaceRule> = emptyList(),
    val normalize: NormalizeConfig = NormalizeConfig()
)

@Serializable
enum class TextField {
    @SerialName("title")
    Title,

    @SerialName("body")
    Body
}

@Serializable
data class ReplaceRule(
    val field: TextField,
    val pattern: String,
    val replacement: String = "",
    val regex: Boolean = false,
    @SerialName("case_sensitive") val caseSensitive: Boolean = false
)

@Serializable
data class NormalizeConfig(
    val title: List<NormalizeOp> = emptyList(),
    val body: List<NormalizeOp> = emptyList()
)

@Serializable
enum class NormalizeOp {
    @SerialName("trim")
    Trim,

    @SerialName("collapse_spaces")
    CollapseSpaces,

    @SerialName("collapse_newlines")
    CollapseNewlines,

    @SerialName("remove_empty_paragraphs")
    RemoveEmptyParagraphs,

    @SerialName("decode_html_entities")
    DecodeHtmlEntities
}

@Serializable
data class RobotsConfig(
    val disabled: Boolean = false,
    @SerialName("crawl_delay") val crawlDelay: String? = null
)

@Serializable
data class QualityGateConfig(
    val disabled: Boolean = false,
    @SerialName("min_text_length") val minTextLength: Int? = null,
    @SerialName("max_link_density") val maxLinkDensity: Double? = null
)
