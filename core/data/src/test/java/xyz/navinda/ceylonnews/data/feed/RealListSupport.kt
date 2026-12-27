package xyz.navinda.ceylonnews.data.feed

import java.time.ZoneId
import java.time.ZoneOffset
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import xyz.navinda.ceylonnews.data.catalog.catalogWordTable
import xyz.navinda.ceylonnews.data.fetch.dataClock
import xyz.navinda.ceylonnews.data.fetch.databaseHttpFetcher
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListRunnerImpl
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.engine.list.ListDates
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.BotChecks

/**
 * A publisher that answers every address with the HTML page [page] reads at that moment,
 * and its robots file with no restrictions. Nothing leaves the test.
 */
internal fun fakePublisher(page: () -> String): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(
        Interceptor { chain ->
            val request: Request = chain.request()
            val robots = request.url.encodedPath == "/robots.txt"
            val body = if (robots) "User-agent: *\nAllow: /\n" else page()
            val type = if (robots) "text/plain; charset=utf-8" else "text/html; charset=utf-8"
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", type)
                .body(body.toResponseBody(type.toMediaType()))
                .build()
        }
    )
    .build()

/**
 * The list engine as the app builds it: the real fetcher with the given bot-check markers,
 * the real list reader and date rules, and the given browser.
 */
internal fun realListRunner(
    database: NewsDatabase,
    clock: TestClock,
    client: OkHttpClient,
    botChecks: () -> BotChecks = { BotChecks() },
    renderer: PageRenderer = NoBrowser
): ListRunnerImpl {
    val fetcher = databaseHttpFetcher(
        database = database,
        clock = clock,
        baseClient = client,
        botChecks = botChecks,
        wait = { millis -> clock.millis += millis }
    )
    val english = WordTable.fromJson(catalogWordTable().toString())
    val dates = ListDateFactory { recipe, now ->
        ListDates(
            DateReader(english, english),
            DateReadContext(
                now = now,
                zone = runCatching { ZoneId.of(recipe.site.timezone) }.getOrDefault(ZoneOffset.UTC),
                dates = recipe.dates
            )
        )
    }
    return ListRunnerImpl(
        http = fetcher,
        renderer = renderer,
        dates = dates,
        clock = dataClock(clock),
        lookup = DatabaseFillLookup(database)
    )
}

/** A browser that is never asked; a test that needs one passes its own. */
internal object NoBrowser : PageRenderer {
    override suspend fun render(request: RenderRequest): RenderResult =
        RenderResult.Failed(FailureKind.NETWORK, detail = "no browser in this test")
}
