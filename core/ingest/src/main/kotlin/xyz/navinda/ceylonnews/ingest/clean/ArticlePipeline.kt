package xyz.navinda.ceylonnews.ingest.clean

import java.time.Instant
import java.util.regex.Pattern
import xyz.navinda.ceylonnews.ingest.config.NormalizeOp
import xyz.navinda.ceylonnews.ingest.config.QualityGateConfig
import xyz.navinda.ceylonnews.ingest.config.Re2Regex
import xyz.navinda.ceylonnews.ingest.config.ReplaceRule
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.config.TextField
import xyz.navinda.ceylonnews.ingest.config.ValidationField
import xyz.navinda.ceylonnews.ingest.config.ValidationRule
import xyz.navinda.ceylonnews.ingest.config.ValidationRuleType
import xyz.navinda.ceylonnews.ingest.discovery.UrlRules
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleImageCounter
import xyz.navinda.ceylonnews.ingest.engine.block.blocksJson
import xyz.navinda.ceylonnews.ingest.engine.text.LanguageDetector
import xyz.navinda.ceylonnews.ingest.engine.text.Text
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage
import xyz.navinda.ceylonnews.ingest.extraction.FeedArticleAdapter
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampInput
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampPipeline
import xyz.navinda.ceylonnews.ingest.time.ResolvedTime

/** The cleaned projections ready for local storage, plus the gate decision. */
data class PreparedArticle(
    val title: String,
    val canonicalUrl: String,
    val language: String,
    val languageSource: String,
    val excerpt: String,
    val bodyText: String,
    val bodyHtml: String,
    val blocksJson: String,
    val extractor: String,
    val resolvedTime: ResolvedTime,
    val rejectionReason: String?
) {
    val accepted: Boolean get() = rejectionReason == null
}

data class ArticlePreparationInput(
    val page: ExtractedArticlePage,
    val timestampInput: ArticleTimestampInput = ArticleTimestampInput.fromPage(page, Instant.now()),
    val feedFallbackPage: ExtractedArticlePage? = null
)

/** Applies source transforms, cleanup, language detection, block conversion and quality gates. */
object ArticlePipeline {
    const val DEFAULT_MIN_TEXT_LENGTH = 200
    const val DEFAULT_MAX_LINK_DENSITY = 0.5
    const val EMBED_TEXT_CREDIT = 200
    private val summaryExtractors = setOf("feed", "summary")

    fun titleValidationFailure(title: String, sourceLanguage: SourceLanguage): String? {
        sourceLanguage.validation.skip.firstOrNull { rule ->
            rule.field != ValidationField.Body && evaluateValue(title, rule)
        }?.let { return "skip rule matched on title" }
        sourceLanguage.validation.require.firstOrNull { rule ->
            rule.field != ValidationField.Body && !evaluateValue(title, rule)
        }?.let { return "require rule failed on title" }
        return null
    }

    fun prepare(
        page: ExtractedArticlePage,
        sourceLanguage: SourceLanguage,
        timestampInput: ArticleTimestampInput =
            ArticleTimestampInput.fromPage(page, Instant.now()),
        now: Instant = timestampInput.firstSeen,
        feedFallbackPage: ExtractedArticlePage? = null
    ): PreparedArticle = prepareResolved(
        page,
        sourceLanguage,
        ArticleTimestampPipeline.resolve(timestampInput, sourceLanguage, now),
        feedFallbackPage
    )

    fun prepareBatch(
        inputs: List<ArticlePreparationInput>,
        sourceLanguage: SourceLanguage,
        now: Instant
    ): List<PreparedArticle> {
        if (inputs.isEmpty()) return emptyList()
        val resolved = ArticleTimestampPipeline.resolveBatch(
            inputs.map { it.timestampInput },
            sourceLanguage,
            now
        )
        return inputs.mapIndexed { index, input ->
            prepareResolved(input.page, sourceLanguage, resolved[index], input.feedFallbackPage)
        }
    }

    private fun prepareResolved(
        page: ExtractedArticlePage,
        sourceLanguage: SourceLanguage,
        resolvedTime: ResolvedTime,
        feedFallbackPage: ExtractedArticlePage? = null
    ): PreparedArticle {
        val transformed = transform(page.title, page.bodyHtml, sourceLanguage)
        val originalBody = ArticleCleanup.visibleText(page.bodyHtml)
        val title = ArticleCleanup.cleanTitle(transformed.first)
        val bodyHtml = ArticleCleanup.cleanHtml(transformed.second, title, page.canonicalUrl)
        val bodyText = removeLeadingTitle(
            ArticleCleanup.cleanText(ArticleCleanup.visibleText(bodyHtml)),
            title
        )
        val blocks = ArticleBlockConverter.convert(bodyHtml, page.canonicalUrl)
        val imageCount = ArticleImageCounter.substantiveCount(blocks)
        val detected = LanguageDetector.detect(title, bodyText, sourceLanguage.language)
        val validationFailure = validationFailure(
            page.title,
            originalBody,
            sourceLanguage,
            imageCount
        )
        val qualityFailureReason = if (
            validationFailure == null && page.extractor !in summaryExtractors
        ) {
            qualityFailure(
                bodyText,
                bodyHtml,
                blocks,
                imageCount,
                sourceLanguage.qualityGate,
                page.extractor
            )
        } else {
            null
        }
        if (qualityFailureReason != null) {
            val fallback = feedFallbackPage?.takeIf { it.extractor == "feed" }
                ?: FeedArticleAdapter.fromPageExcerpt(page)
            if (fallback != null) return prepareResolved(fallback, sourceLanguage, resolvedTime)
        }
        return PreparedArticle(
            title = title,
            canonicalUrl = UrlRules.canonicalize(page.canonicalUrl) ?: page.canonicalUrl,
            language = detected.language,
            languageSource = detected.source,
            excerpt = Text.excerpt(bodyText),
            bodyText = bodyText,
            bodyHtml = bodyHtml,
            blocksJson = blocks.blocksJson().toString(),
            extractor = page.extractor,
            resolvedTime = resolvedTime,
            rejectionReason = validationFailure ?: qualityFailureReason
        )
    }

    private fun validationFailure(
        title: String,
        body: String,
        sourceLanguage: SourceLanguage,
        bodyImageCount: Int
    ): String? {
        sourceLanguage.validation.skip.firstOrNull {
            evaluate(it, title, body, bodyImageCount)
        }?.let {
            return "skip rule matched: ${it.type.name.lowercase()} on ${it.field.name.lowercase()}"
        }
        sourceLanguage.validation.require.firstOrNull {
            !evaluate(it, title, body, bodyImageCount)
        }?.let {
            return "require rule failed: ${it.type.name.lowercase()} on " +
                it.field.name.lowercase()
        }
        return null
    }

    private fun evaluate(
        rule: ValidationRule,
        title: String,
        body: String,
        bodyImageCount: Int
    ): Boolean {
        if (rule.type == ValidationRuleType.MinLength) {
            val minimum = rule.value.toIntOrNull().orZero()
            val creditedBodyLength = codePointLength(body) + bodyImageCount * IMAGE_TEXT_CREDIT
            return when (rule.field) {
                ValidationField.Title -> evaluateValue(title, rule)
                ValidationField.Body -> creditedBodyLength >= minimum
                ValidationField.Any -> evaluateValue(title, rule) || creditedBodyLength >= minimum
            }
        }
        val fields = when (rule.field) {
            ValidationField.Title -> listOf(title)
            ValidationField.Body -> listOf(body)
            ValidationField.Any -> listOf(title, body)
        }
        return when (rule.type) {
            else -> fields.any { evaluateValue(it, rule) }
        }
    }

    private fun evaluateValue(value: String, rule: ValidationRule): Boolean = when (rule.type) {
        ValidationRuleType.Contains -> contains(value, rule.value, rule.caseSensitive)

        ValidationRuleType.NotContains -> !contains(value, rule.value, rule.caseSensitive)

        ValidationRuleType.Equals -> equals(value, rule.value, rule.caseSensitive)

        ValidationRuleType.NotEquals -> !equals(value, rule.value, rule.caseSensitive)

        ValidationRuleType.Regex -> rule.pattern.takeIf(String::isNotEmpty)
            ?.let { pattern ->
                val options = if (rule.caseSensitive) {
                    emptySet()
                } else {
                    setOf(RegexOption.IGNORE_CASE)
                }
                runCatching {
                    Re2Regex.compile(pattern, options).containsMatchIn(value)
                }.getOrDefault(false)
            }
            ?: false

        ValidationRuleType.MinLength -> codePointLength(value) >= rule.value.toIntOrNull().orZero()

        ValidationRuleType.MaxLength -> codePointLength(value) <= rule.value.toIntOrNull().orZero()
    }

    private fun transform(
        title: String,
        html: String,
        source: SourceLanguage
    ): Pair<String, String> {
        var transformedTitle = title
        var transformedHtml = html
        var bodyText = ArticleCleanup.visibleText(html)
        source.transformation.replace.forEach { rule ->
            when (rule.field) {
                TextField.Title -> transformedTitle = replace(transformedTitle, rule)

                TextField.Body -> {
                    bodyText = replace(bodyText, rule)
                    transformedHtml = replace(transformedHtml, rule)
                }
            }
        }
        transformedTitle = normalize(transformedTitle, source.transformation.normalize.title)
        bodyText = normalize(bodyText, source.transformation.normalize.body)
        transformedHtml = normalize(transformedHtml, source.transformation.normalize.body)
        if (transformedHtml.isBlank() && bodyText.isNotBlank()) transformedHtml = "<p>$bodyText</p>"
        return transformedTitle to transformedHtml
    }

    private fun replace(input: String, rule: ReplaceRule): String {
        if (rule.pattern.isEmpty()) return input
        val flags = if (rule.caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return runCatching {
            val pattern = if (rule.regex) {
                Pattern.compile(Re2Regex.translate(rule.pattern), flags)
            } else {
                Pattern.compile(Pattern.quote(rule.pattern), flags)
            }
            val matcher = pattern.matcher(input)
            if (rule.regex) {
                matcher.replaceAll(rule.replacement)
            } else {
                matcher.replaceAll(java.util.regex.Matcher.quoteReplacement(rule.replacement))
            }
        }.getOrDefault(input)
    }

    private fun normalize(input: String, operations: List<NormalizeOp>): String {
        var value = input
        operations.forEach { operation ->
            value = when (operation) {
                NormalizeOp.Trim -> value.trim()

                NormalizeOp.CollapseSpaces -> value.replace(Regex(" +"), " ")

                NormalizeOp.CollapseNewlines ->
                    value.replace(Regex("\\n{3,}"), "\n\n")

                NormalizeOp.RemoveEmptyParagraphs ->
                    value.replace(Regex("(?i)<p>\\s*</p>"), "")

                NormalizeOp.DecodeHtmlEntities ->
                    org.jsoup.parser.Parser.unescapeEntities(value, false)
            }
        }
        return value
    }

    private fun qualityFailure(
        bodyText: String,
        bodyHtml: String,
        blocks: List<ArticleContentBlock>,
        imageCount: Int,
        config: QualityGateConfig?,
        extractor: String
    ): String? {
        if (config?.disabled == true) return null
        val minimum = config?.minTextLength?.takeIf { it > 0 }
            ?: if (extractor == "selector") SCOPED_MIN_TEXT_LENGTH else DEFAULT_MIN_TEXT_LENGTH
        val densityLimit = config?.maxLinkDensity?.takeIf { it > 0.0 } ?: DEFAULT_MAX_LINK_DENSITY
        val creditedLength = codePointLength(bodyText) +
            ArticleBlockConverter.embedCount(blocks) * EMBED_TEXT_CREDIT +
            imageCount * IMAGE_TEXT_CREDIT
        if (creditedLength < minimum) {
            return "short_text"
        }
        if (Text.linkDensity(bodyHtml) > densityLimit) return "link_density"
        if (extractor != "selector" && chromeMarkerCount(bodyText) >= 2) return "chrome_body"
        if (
            !Text.hasSentenceTerminator(bodyText) &&
            imageCount < MIN_DOCUMENT_GALLERY_IMAGES
        ) {
            return "no_sentence"
        }
        return null
    }

    private fun chromeMarkerCount(text: String): Int {
        val lower = text.lowercase()
        return CHROME_MARKERS.count(lower::contains)
    }

    private fun removeLeadingTitle(text: String, title: String): String {
        val normalizedText = Text.normalize(text)
        val normalizedTitle = Text.normalize(title)
        if (normalizedTitle.isEmpty()) return normalizedText
        return when {
            normalizedText == normalizedTitle -> ""

            normalizedText.startsWith("$normalizedTitle $normalizedTitle") ->
                normalizedText.removePrefix("$normalizedTitle ")

            else -> normalizedText
        }
    }

    private fun contains(value: String, target: String, caseSensitive: Boolean): Boolean {
        if (target.isEmpty()) return false
        return if (caseSensitive) {
            value.contains(target)
        } else {
            value.contains(target, ignoreCase = true)
        }
    }

    private fun equals(value: String, target: String, caseSensitive: Boolean): Boolean =
        if (caseSensitive) value == target else value.equals(target, ignoreCase = true)

    private fun codePointLength(value: String): Int = value.codePointCount(0, value.length)

    private fun Int?.orZero(): Int = this ?: 0

    private const val IMAGE_TEXT_CREDIT = 50
    private const val MIN_DOCUMENT_GALLERY_IMAGES = 3

    /** A publisher-scoped body may be a legitimate short news brief. */
    private const val SCOPED_MIN_TEXT_LENGTH = 60

    private val CHROME_MARKERS = listOf(
        "you may also like",
        "related stories",
        "related articles",
        "most read",
        "recommended for you",
        "share this article",
        "subscribe to our newsletter",
        "download our app",
        "follow us on"
    )
}
