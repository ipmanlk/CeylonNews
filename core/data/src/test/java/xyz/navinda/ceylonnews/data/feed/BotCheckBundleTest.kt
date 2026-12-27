package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.activeWordTables
import xyz.navinda.ceylonnews.data.catalog.catalogWordTable
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson

/**
 * A security check answered over plain HTTP. The bot-check markers come only from the
 * installed bundle: with them the list is reported as a bot check, and a recipe that allows
 * the browser asks the renderer; without them the same answer is an ordinary page.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class BotCheckBundleTest : FeedTestBase() {
    private val site = "https://bot-check.example"
    private val challenge = "<!doctype html><html><head><title>Just a moment...</title></head>" +
        "<body><p>Checking your browser</p></body></html>"
    private val rendered = "<!doctype html><html><head><title>News</title></head><body>" +
        "<article class=\"story\"><a href=\"$site/story/501-harbour-road\">" +
        "<h2>Harbour road reopens</h2></a></article>" +
        "</body></html>"

    @Test
    fun `a challenge over HTTP is a bot check when the installed bundle names it`() = runTest {
        val renderer = RecordingRenderer(rendered)
        val catalog = loadCatalog(recipe(listOf("http")), tables = tablesWith(BOT_MARKERS))

        val result = runner(catalog, renderer).latest(recipe(listOf("http")), "bot-check/en")

        assertEquals(FailureKind.BOT_CHECK, (result as ListResult.Failed).kind)
        assertTrue(renderer.requested.isEmpty())
    }

    @Test
    fun `a recipe that allows the browser asks it after the bundle's bot check`() = runTest {
        val renderer = RecordingRenderer(rendered)
        val via = listOf("http", "browser")
        val catalog = loadCatalog(recipe(via), tables = tablesWith(BOT_MARKERS))

        val result = runner(
            catalog,
            renderer
        ).latest(recipe(via), "bot-check/en", lane = Lane.SCROLL)

        assertEquals(listOf("$site/news/"), renderer.requested)
        val page = result as ListResult.Page
        assertEquals(listOf("Harbour road reopens"), page.items.map { it.title })
    }

    @Test
    fun `without the bundle's markers the same challenge is an ordinary page`() = runTest {
        val renderer = RecordingRenderer(rendered)
        val via = listOf("http", "browser")
        val catalog = loadCatalog(recipe(via), tables = tablesWith(null))

        val result = runner(
            catalog,
            renderer
        ).latest(recipe(via), "bot-check/en", lane = Lane.SCROLL)

        assertTrue(result !is ListResult.Failed || result.kind != FailureKind.BOT_CHECK)
        assertTrue(renderer.requested.isEmpty())
    }

    private fun runner(catalog: CatalogStore, renderer: PageRenderer) = realListRunner(
        database = database,
        clock = clock,
        client = fakePublisher { challenge },
        botChecks = { catalog.activeWordTables().botChecks },
        renderer = renderer
    )

    private fun tablesWith(markers: JsonObject?): Map<String, JsonObject> {
        val tables = mutableMapOf("words-en" to catalogWordTable())
        if (markers != null) tables["bot-checks"] = markers
        return tables
    }

    private fun recipe(via: List<String>): Recipe {
        val viaJson = via.joinToString(", ") { "\"$it\"" }
        return RecipeJson.format.decodeFromString(
            Recipe.serializer(),
            """
            {
              "site": {"domains": ["bot-check.example"], "timezone": "Asia/Colombo"},
              "dates": {"formats": [], "zones": {}, "order": "dmy"},
              "words": "words-en",
              "browser": {},
              "latest": {
                "fetch": {"via": [$viaJson], "url": "$site/news/"},
                "parse": {
                  "as": "html",
                  "items": "article.story",
                  "url": {"css": "a", "attr": "href"},
                  "title": {"css": "h2"}
                }
              },
              "history": {"none": "No older list is available"},
              "card": {},
              "article": {
                "from": [{"as": "page", "fetch": {"via": ["http"], "url": "{url}"}}],
                "body": [{"css": "article", "text": "html"}]
              }
            }
            """.trimIndent()
        )
    }

    private class RecordingRenderer(private val page: String) : PageRenderer {
        val requested = mutableListOf<String>()

        override suspend fun render(request: RenderRequest): RenderResult {
            requested += request.url
            return RenderResult.Data(page, request.url)
        }
    }

    private companion object {
        /** The bundle's bot-checks table: every field is a list, and the title pattern recognises the challenge. */
        val BOT_MARKERS = JsonObject(
            mapOf(
                "title" to JsonArray(listOf(JsonPrimitive("(?i)just a moment"))),
                "text" to JsonArray(emptyList()),
                "script" to JsonArray(emptyList())
            )
        )
    }
}
