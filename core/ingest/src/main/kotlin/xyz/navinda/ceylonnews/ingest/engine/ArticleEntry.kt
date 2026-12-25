package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import kotlinx.serialization.json.Json
import xyz.navinda.ceylonnews.ingest.clean.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.clean.LanguageDetector
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleQuality
import xyz.navinda.ceylonnews.ingest.engine.block.BodyPrep
import xyz.navinda.ceylonnews.ingest.engine.extract.EmbeddedJson
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.image.ArticleImagePicker
import xyz.navinda.ceylonnews.ingest.engine.text.BodyCleaner
import xyz.navinda.ceylonnews.ingest.engine.text.TextOps
import xyz.navinda.ceylonnews.ingest.image.ImageExtractor
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.mergeOverride

/** What one `from` entry produced, before the runner chooses a winner. */
internal sealed interface EntryEvaluation {
    data class Passed(val result: ArticleResult.Success, val reducedContent: String?) :
        EntryEvaluation

    data class Failed(
        val reason: String,
        val kind: FailureKind?,
        val detail: String? = null,
        val checksFailed: Boolean = false
    ) : EntryEvaluation
}

/**
 * Processes one entry of an article's `from` chain. The body candidates are walked
 * lazily, and the entry's clean and quality overrides are merged over the article's.
 */
internal object ArticleEntryEvaluator {
    private val json = Json { ignoreUnknownKeys = true }

    fun evaluate(
        recipe: Recipe,
        raw: RawArticle,
        entry: ArticleSource,
        rawContent: String?,
        plan: ArticleLanguage,
        lazyAttributes: List<String>,
        embeddedFinds: List<Value>,
        clock: Clock,
        tick: () -> Unit
    ): EntryEvaluation {
        val baseUrl = entryBaseUrl(raw, entry)
        val reduced = reduce(entry, rawContent, embeddedFinds, lazyAttributes, baseUrl, tick)
        if (reduced is Reduced.Failed) {
            return EntryEvaluation.Failed(reduced.reason, reduced.kind, reduced.detail)
        }
        val payload = (reduced as Reduced.Ready).payload
        return evaluatePayload(
            recipe = recipe,
            raw = raw,
            entry = entry,
            payload = payload,
            baseUrl = baseUrl,
            plan = plan,
            lazyAttributes = lazyAttributes,
            clock = clock,
            tick = tick
        )
    }

    private sealed interface Reduced {
        data class Ready(val payload: String?) : Reduced

        data class Failed(val reason: String, val kind: FailureKind?, val detail: String? = null) :
            Reduced
    }

    private fun reduce(
        entry: ArticleSource,
        rawContent: String?,
        embeddedFinds: List<Value>,
        lazyAttributes: List<String>,
        baseUrl: String,
        tick: () -> Unit
    ): Reduced = when (entry.kind) {
        ArticleAs.PAGE -> {
            val content = rawContent ?: return Reduced.Failed("no_body", FailureKind.NO_BODY)
            val html = PageReducer.reduce(content, embeddedFinds, lazyAttributes, tick)
                ?: return Reduced.Failed("too_large", FailureKind.TOO_LARGE, "page_too_large")
            Reduced.Ready(html)
        }

        ArticleAs.JSON -> {
            if (entry.embedded != null) {
                val content = rawContent ?: return Reduced.Failed("no_body", FailureKind.NO_BODY)
                val html = PageReducer.reduce(content, embeddedFinds, lazyAttributes, tick)
                    ?: return Reduced.Failed(
                        "too_large",
                        FailureKind.TOO_LARGE,
                        "page_too_large"
                    )
                Reduced.Ready(html)
            } else {
                val content = rawContent ?: return Reduced.Failed("no_body", FailureKind.NO_BODY)
                tick()
                val parsed = runCatching { json.parseToJsonElement(content.trim()) }.getOrNull()
                    ?: return Reduced.Failed("invalid_json", FailureKind.WRONG_TYPE, "invalid_json")
                val compact = parsed.toString()
                if (compact.toByteArray(Charsets.UTF_8).size > PageReducer.MAX_BYTES) {
                    return Reduced.Failed("too_large", FailureKind.TOO_LARGE, "json_too_large")
                }
                Reduced.Ready(compact)
            }
        }

        ArticleAs.INLINE -> Reduced.Ready(null)

        ArticleAs.EXCERPT -> Reduced.Ready(null)
    }

    private fun evaluatePayload(
        recipe: Recipe,
        raw: RawArticle,
        entry: ArticleSource,
        payload: String?,
        baseUrl: String,
        plan: ArticleLanguage,
        lazyAttributes: List<String>,
        clock: Clock,
        tick: () -> Unit
    ): EntryEvaluation {
        val pageSource: ExtractionSource? = when (entry.kind) {
            ArticleAs.PAGE -> payload?.let { ExtractionSource.ofPage(it, baseUrl) }

            ArticleAs.JSON -> if (entry.embedded != null) {
                val page = payload?.let { ExtractionSource.ofPage(it, baseUrl) }
                    ?: return EntryEvaluation.Failed("no_body", FailureKind.NO_BODY)
                val found = EmbeddedJson.read(entry.embedded, page)
                    ?: return EntryEvaluation.Failed(
                        "no_embedded",
                        FailureKind.WRONG_TYPE,
                        "no_embedded"
                    )
                ExtractionSource.ofJson(found, baseUrl)
            } else {
                val content = payload
                    ?: return EntryEvaluation.Failed("no_body", FailureKind.NO_BODY)
                tick()
                val parsed = runCatching { json.parseToJsonElement(content.trim()) }.getOrNull()
                    ?: return EntryEvaluation.Failed(
                        "invalid_json",
                        FailureKind.WRONG_TYPE,
                        "invalid_json"
                    )
                ExtractionSource.ofJson(parsed, baseUrl)
            }

            ArticleAs.INLINE, ArticleAs.EXCERPT -> null
        }

        val titleValue = when (entry.kind) {
            ArticleAs.PAGE -> entry.title ?: recipe.article.title
            ArticleAs.JSON -> entry.title
            ArticleAs.INLINE, ArticleAs.EXCERPT -> null
        }
        val publishedValue = when (entry.kind) {
            ArticleAs.PAGE -> entry.published ?: recipe.article.published
            ArticleAs.JSON -> entry.published
            ArticleAs.INLINE, ArticleAs.EXCERPT -> null
        }
        val updatedValue = when (entry.kind) {
            ArticleAs.PAGE -> entry.updated ?: recipe.article.updated
            ArticleAs.JSON -> entry.updated
            ArticleAs.INLINE, ArticleAs.EXCERPT -> null
        }
        val extractedTitle = if (pageSource != null && titleValue != null) {
            ExtractorReader.read(titleValue, pageSource)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { TextOps.apply(recipe.card.title, it).text.trim() }
                ?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val title = extractedTitle ?: raw.title ?: ""
        val published = if (pageSource != null) {
            readEntryTime(
                publishedValue,
                pageSource,
                TimeSource.PAGE,
                recipe,
                raw,
                plan,
                clock,
                tick
            ) ?: raw.time
        } else {
            raw.time
        }
        val updated = if (pageSource != null) {
            readEntryTime(
                updatedValue,
                pageSource,
                TimeSource.UPDATED,
                recipe,
                raw,
                plan,
                clock,
                tick
            )
        } else {
            null
        }

        if (entry.kind == ArticleAs.INLINE || entry.kind == ArticleAs.EXCERPT) {
            val text = if (entry.kind == ArticleAs.INLINE) raw.inlineBody else raw.excerpt
            if (text == null) return EntryEvaluation.Failed("no_body", FailureKind.NO_BODY)
            return evaluateCandidate(
                recipe,
                raw,
                entry,
                readable = false,
                candidate = text,
                source = null,
                baseUrl = baseUrl,
                title = title,
                published = published,
                updated = updated,
                plan = plan,
                lazyAttributes = lazyAttributes,
                tick = tick
            ).toEntry(reducedContent = null)
        }

        val source = pageSource ?: return EntryEvaluation.Failed("no_body", FailureKind.NO_BODY)
        val bodyValue = entry.body ?: recipe.article.body
        var lastReason = "no_body"
        var checksFailed = false
        for (extractor in extractorList(bodyValue)) {
            tick()
            val candidate = ExtractorReader.bodyCandidates(Value.One(extractor), source)
                .firstOrNull() ?: continue
            when (
                val result = evaluateCandidate(
                    recipe,
                    raw,
                    entry,
                    readable = extractor.readable == true,
                    candidate = candidate,
                    source = source,
                    baseUrl = baseUrl,
                    title = title,
                    published = published,
                    updated = updated,
                    plan = plan,
                    lazyAttributes = lazyAttributes,
                    tick = tick
                )
            ) {
                is CandidateResult.Pass ->
                    return EntryEvaluation.Passed(result.success, payload)

                is CandidateResult.Abort ->
                    return EntryEvaluation.Failed(result.reason, result.kind, result.detail)

                is CandidateResult.Reject -> {
                    lastReason = result.reason
                    if (result.checksFailed) checksFailed = true
                }
            }
        }
        if (checksFailed) {
            return EntryEvaluation.Failed(
                "checks_failed",
                FailureKind.CHECKS_FAILED,
                "checks_failed",
                checksFailed = true
            )
        }
        return EntryEvaluation.Failed(lastReason, FailureKind.NO_BODY)
    }

    private sealed interface CandidateResult {
        data class Pass(val success: ArticleResult.Success) : CandidateResult

        data class Reject(val reason: String, val checksFailed: Boolean = false) :
            CandidateResult

        data class Abort(val reason: String, val kind: FailureKind?, val detail: String? = null) :
            CandidateResult

        fun toEntry(reducedContent: String?): EntryEvaluation = when (this) {
            is Pass -> EntryEvaluation.Passed(success, reducedContent)

            is Abort -> EntryEvaluation.Failed(reason, kind, detail)

            is Reject -> if (checksFailed) {
                EntryEvaluation.Failed(
                    "checks_failed",
                    FailureKind.CHECKS_FAILED,
                    "checks_failed",
                    true
                )
            } else {
                EntryEvaluation.Failed(reason, FailureKind.NO_BODY)
            }
        }
    }

    private fun evaluateCandidate(
        recipe: Recipe,
        raw: RawArticle,
        entry: ArticleSource,
        readable: Boolean,
        candidate: String,
        source: ExtractionSource?,
        baseUrl: String,
        title: String,
        published: ParsedTime?,
        updated: ParsedTime?,
        plan: ArticleLanguage,
        lazyAttributes: List<String>,
        tick: () -> Unit
    ): CandidateResult {
        tick()
        val prepped = BodyPrep.prepare(candidate, lazyAttributes, baseUrl, tick)
        val clean = recipe.article.clean.mergeOverride(entry.clean)
        val cleaned = BodyCleaner.clean(prepped, clean, plan.table, title, baseUrl)
        tick()
        if (cleaned.failed) return CandidateResult.Abort("clean_failed", FailureKind.NO_BODY)
        val rules = recipe.article.image
        val picked = ArticleImagePicker.pick(rules, source, baseUrl, raw.image, cleaned.html, tick)
        val bodyHtml = if (picked != null) {
            ImageExtractor.removeRepeatedHero(cleaned.html, picked.url, baseUrl)
        } else {
            cleaned.html
        }
        tick()
        val blocks = ArticleBlockConverter.convert(bodyHtml, baseUrl)
        tick()
        val text = ArticleBlockConverter.plainText(blocks)
        val quality = recipe.article.quality.mergeOverride(entry.quality)
        val failed = ArticleQuality.failureReason(
            quality,
            readable,
            blocks,
            text,
            bodyHtml,
            plan.sentenceEnds,
            plan.phrasePatterns,
            tick
        )
        if (failed != null) return CandidateResult.Reject(failed)
        tick()
        if (!ArticleChecks.passes(
                recipe.article.checks,
                title,
                raw.url,
                raw.excerpt.orEmpty(),
                text,
                source,
                tick
            )
        ) {
            return CandidateResult.Reject("checks_failed", checksFailed = true)
        }
        val detected = LanguageDetector.detect(title, text, recipe.words)
        return CandidateResult.Pass(
            ArticleResult.Success(
                title = title,
                published = published,
                updated = updated,
                image = picked,
                bodyHtml = bodyHtml,
                text = text,
                source = entry.kind,
                blocks = blocks,
                textLanguage = detected.detected.ifEmpty { detected.language },
                imageReferer = imageRefererFor(rules.referer, raw)
            )
        )
    }
}
