package xyz.navinda.ceylonnews.ingest.engine

import java.net.URI
import java.time.Clock
import java.time.ZoneId
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value

internal fun entryBaseUrl(raw: RawArticle, entry: ArticleSource): String = when (entry.kind) {
    ArticleAs.PAGE -> raw.finalUrl ?: raw.url

    ArticleAs.JSON ->
        if (entry.embedded != null) raw.finalUrl ?: raw.url else raw.url

    ArticleAs.INLINE, ArticleAs.EXCERPT -> raw.url
}

internal fun readEntryTime(
    value: Value?,
    source: ExtractionSource,
    origin: TimeSource,
    recipe: Recipe,
    raw: RawArticle,
    plan: ArticleLanguage,
    clock: Clock,
    tick: () -> Unit
): ParsedTime? {
    if (value == null) return null
    val zone = runCatching { ZoneId.of(recipe.site.timezone) }
        .getOrDefault(ZoneId.of("Asia/Colombo"))
    for (extractor in extractorList(value)) {
        tick()
        val text = ExtractorReader.read(Value.One(extractor), source)
            ?.trim()
            ?.takeIf { it.isNotEmpty() } ?: continue
        val parsed = plan.dateReader.read(
            text,
            DateReadContext(
                now = raw.fetchedAt ?: clock.instant(),
                zone = zone,
                dates = recipe.dates,
                source = origin,
                format = extractor.format,
                zoneOverride = extractor.zone
            )
        )
        if (parsed != null) return parsed
    }
    return null
}

internal fun imageRefererFor(mode: ImageReferer, raw: RawArticle): String? = when (mode) {
    ImageReferer.ARTICLE -> raw.finalUrl ?: raw.url
    ImageReferer.SITE -> originOf(raw.finalUrl ?: raw.url)
    ImageReferer.NONE -> null
}

private fun originOf(url: String): String? = runCatching {
    val uri = URI(url)
    val scheme = uri.scheme ?: return@runCatching null
    val host = uri.host ?: return@runCatching null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    "$scheme://$host$port/"
}.getOrNull()

internal fun extractorList(value: Value): List<Extractor> = when (value) {
    is Value.One -> listOf(value.extractor)
    is Value.Many -> value.items
}
