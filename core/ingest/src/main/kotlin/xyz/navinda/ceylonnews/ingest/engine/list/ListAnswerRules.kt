package xyz.navinda.ceylonnews.ingest.engine.list

import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchAnswer
import xyz.navinda.ceylonnews.ingest.net.ExpectedContent
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs

/**
 * The small decisions shared by a list answer and its fill: what content it expects,
 * which address relative links resolve against, how its validators are read, and how
 * its body is read for a value that sits outside the cards.
 */
internal object ListAnswerRules {
    private val json = Json { ignoreUnknownKeys = true }

    fun expected(parse: Parse): ExpectedContent = when (parse.kind) {
        ParseAs.JSON -> if (parse.embedded == null) ExpectedContent.JSON else ExpectedContent.HTML
        ParseAs.RSS, ParseAs.SITEMAP -> ExpectedContent.XML
        ParseAs.HTML -> ExpectedContent.HTML
    }

    /** The whole answer as JSON when it is JSON, otherwise as a page. */
    fun source(text: String, address: String): ExtractionSource {
        val value = runCatching { json.parseToJsonElement(text.trim()) }.getOrNull()
        return if (value != null) {
            ExtractionSource.ofJson(value, address)
        } else {
            ExtractionSource.ofPage(text, address)
        }
    }

    /** The one instant every dated card on a page shared, or null when none is left. */
    fun singleTime(times: List<ParsedTime?>): Instant? {
        val dated = times.mapNotNull { it?.at }
        if (dated.isEmpty() || dated.size != times.size) return null
        val second = dated.first().truncatedTo(ChronoUnit.SECONDS)
        val same = dated.all { at -> at.truncatedTo(ChronoUnit.SECONDS) == second }
        return second.takeIf { same }
    }

    fun baseUrl(parse: Parse, address: String): HttpUrl {
        val answer = address.toHttpUrlOrNull() ?: return HttpUrl.Builder()
            .scheme("https")
            .host("invalid.invalid")
            .build()
        val given = parse.base?.trim()?.takeIf { it.isNotEmpty() }
        if (given != null) {
            answer.resolve(given)?.let { return it }
        }
        return if (parse.kind == ParseAs.HTML || parse.embedded != null) {
            answer
        } else {
            answer.newBuilder()
                .encodedPath("/")
                .query(null)
                .fragment(null)
                .build()
        }
    }

    fun validators(answer: FetchAnswer): Validators? {
        val etag = answer.headers?.get("ETag")
        val lastModified = answer.headers?.get("Last-Modified")
        return if (etag == null && lastModified == null) {
            null
        } else {
            Validators(etag, lastModified)
        }
    }

    fun mergeQuery(fetch: Fetch, extra: Map<String, String>): Fetch {
        if (extra.isEmpty()) return fetch
        return fetch.copy(
            query = (fetch.query.orEmpty()) + extra.mapValues { (_, value) ->
                JsonPrimitive(value)
            }
        )
    }

    fun keyIdentity(key: ArticleKey): String = "${key.kind.name}\n${key.value}"
}
