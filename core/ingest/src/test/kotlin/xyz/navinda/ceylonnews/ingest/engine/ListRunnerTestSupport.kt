package xyz.navinda.ceylonnews.ingest.engine

import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import xyz.navinda.ceylonnews.ingest.engine.list.ListDates
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.testFetcher
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** Date rules for a list answer, using the same word tables the app ships. */
internal object ListRunnerTestDates {
    private const val WORDS_DIRECTORY = "sources/shared/words"

    private val english: WordTable by lazy { load("en") }

    val factory: ListDateFactory = ListDateFactory { recipe, now ->
        ListDates(
            DateReader(load(recipe.words), english),
            DateReadContext(
                now = now,
                zone = runCatching { ZoneId.of(recipe.site.timezone) }
                    .getOrDefault(ZoneId.of("Asia/Colombo")),
                dates = recipe.dates
            )
        )
    }

    private fun load(language: String): WordTable =
        WordTable.fromJson(
            Json.Default.parseToJsonElement(File(wordsDirectory(), "$language.json").readText())
        )

    private fun wordsDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, WORDS_DIRECTORY)
            if (File(candidate, "en.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("The word tables were not found")
    }
}

/** A renderer that records every request and answers from a fixed function. */
internal class RecordingRenderer(
    private val answer: (
        RenderRequest
    ) -> RenderResult = { RenderResult.Failed(FailureKind.NETWORK) }
) : PageRenderer {
    val requests = mutableListOf<RenderRequest>()

    override suspend fun render(request: RenderRequest): RenderResult {
        requests += request
        return answer(request)
    }
}

internal fun listRunner(
    fetcher: HttpFetcher,
    renderer: PageRenderer = RecordingRenderer(),
    clock: Clock = Clock.systemUTC(),
    lookup: FillLookup = FillLookup.NONE
): ListRunner = ListRunnerImpl(
    http = fetcher,
    renderer = renderer,
    dates = ListRunnerTestDates.factory,
    clock = clock,
    lookup = lookup
)

/** A clock a test can move forward between refreshes. */
internal class MutableJavaClock(start: Instant) : Clock() {
    private var current: Long = start.toEpochMilli()

    fun advanceMillis(millis: Long) {
        current += millis
    }

    override fun getZone(): java.time.ZoneId = java.time.ZoneOffset.UTC

    override fun withZone(zone: java.time.ZoneId): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(current)
}

/** Stored story fields and page-fill attempts a test sets up in memory. */
internal class FakeFillLookup(
    private val storedByPipeline: Map<String, List<StoredFill>> = emptyMap()
) : FillLookup {
    private data class AttemptKey(val pipelineId: String, val key: ArticleKey)

    private val attempts = mutableMapOf<AttemptKey, Pair<Int, Instant?>>()

    val recorded = mutableListOf<Pair<String, List<ArticleKey>>>()

    override suspend fun stored(pipelineId: String, keys: List<ArticleKey>): List<StoredFill> {
        val answer = mutableListOf<StoredFill>()
        val covered = mutableSetOf<ArticleKey>()
        storedByPipeline[pipelineId].orEmpty().forEach { entry ->
            val matches = entry.keys.filter { it in keys }
            if (matches.isNotEmpty()) {
                covered += matches
                val states = matches.map { attempts[AttemptKey(pipelineId, it)] }
                val maxAttempts = states.maxOfOrNull { it?.first ?: 0 } ?: 0
                val last = states.mapNotNull { it?.second }.maxOrNull()
                answer += entry.copy(
                    attempts = maxOf(entry.attempts, maxAttempts),
                    lastAttemptAt = listOfNotNull(entry.lastAttemptAt, last).maxOrNull()
                )
            }
        }
        keys.filter { it !in covered }.forEach { key ->
            val state = attempts[AttemptKey(pipelineId, key)] ?: return@forEach
            if (state.first > 0) {
                answer += StoredFill(
                    keys = listOf(key),
                    attempts = state.first,
                    lastAttemptAt = state.second
                )
            }
        }
        return answer
    }

    override suspend fun recordAttempt(
        pipelineId: String,
        keys: List<ArticleKey>,
        at: Instant
    ) {
        recorded += pipelineId to keys
        keys.forEach { key ->
            val current = attempts[AttemptKey(pipelineId, key)]
            val count = (current?.first ?: 0) + 1
            val last = listOfNotNull(current?.second, at).maxOrNull()
            attempts[AttemptKey(pipelineId, key)] = count to last
        }
    }

    fun attemptCount(pipelineId: String, key: ArticleKey): Int =
        attempts[AttemptKey(pipelineId, key)]?.first ?: 0
}

internal fun fetcher(clock: Clock, botChecks: xyz.navinda.ceylonnews.ingest.net.BotChecks? = null) =
    if (botChecks == null) {
        testFetcher(clock = xyz.navinda.ceylonnews.ingest.net.MutableClock(clock.millis()))
    } else {
        testFetcher(
            clock = xyz.navinda.ceylonnews.ingest.net.MutableClock(clock.millis()),
            botChecks = botChecks
        )
    }

/** One HTML answer with the given status, content type and headers. */
internal fun htmlAnswer(
    body: String,
    code: Int = 200,
    headers: Map<String, String> = emptyMap()
): MockResponse = answer("text/html; charset=utf-8", body, code, headers)

/** One JSON answer with the given status and headers. */
internal fun jsonAnswer(
    body: String,
    code: Int = 200,
    headers: Map<String, String> = emptyMap()
): MockResponse = answer("application/json; charset=utf-8", body, code, headers)

/** One XML answer with the given status and headers. */
internal fun xmlAnswer(
    body: String,
    code: Int = 200,
    headers: Map<String, String> = emptyMap()
): MockResponse = answer("application/xml; charset=utf-8", body, code, headers)

private fun answer(
    contentType: String,
    body: String,
    code: Int,
    headers: Map<String, String>
): MockResponse {
    val builder = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", contentType)
    headers.forEach { (name, value) -> builder.addHeader(name, value) }
    return builder.body(body).build()
}

/** The recipe files used by the end-to-end check, rewritten to one mock server origin. */
internal fun loadedRecipe(name: String, origin: String): Recipe {
    val raw = File(recipesDirectory(), "$name.json").readText()
    val tree = Json.Default.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject
    val site = tree["site"] as kotlinx.serialization.json.JsonObject
    val domains = (site["domains"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        .orEmpty()
    val hosts = (site["hosts"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        .orEmpty()
    val origins = domains + hosts + domains.map { "www.$it" }
    var rewritten = raw
    origins.forEach { host ->
        rewritten = rewritten.replace("https://$host", origin)
        rewritten = rewritten.replace("http://$host", origin)
    }
    val recipe = xyz.navinda.ceylonnews.ingest.recipe.RecipeJson.format.decodeFromString(
        Recipe.serializer(),
        rewritten
    )
    return recipe.copy(site = recipe.site.copy(domains = listOf("localhost"), hosts = null))
}

private fun recipesDirectory(): File {
    var directory: File? = File("").absoluteFile
    while (directory != null) {
        val candidate = File(directory, "core/ingest/src/test/resources/recipes")
        if (File(candidate, "bbc-en.json").isFile) return candidate
        directory = directory.parentFile
    }
    error("The recipe files were not found")
}

/** The instant a publisher's own `Date` header names, written the way HTTP writes it. */
internal fun httpDate(instant: Instant): String =
    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
        instant.atZone(java.time.ZoneOffset.UTC)
    )
