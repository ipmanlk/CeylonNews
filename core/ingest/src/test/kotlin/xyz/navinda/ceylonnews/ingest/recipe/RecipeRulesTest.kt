package xyz.navinda.ceylonnews.ingest.recipe

import java.io.FileNotFoundException
import kotlin.system.measureTimeMillis
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One bad recipe for each rule the build refuses. The good recipe shows that the rule
 * is the only reason the variant fails, so a rule cannot pass by refusing everything.
 */
class RecipeRulesTest {
    @Test
    fun `a good recipe has no problems`() {
        assertGood(base())
    }

    @Test
    fun `an unknown field does not fit the recipe schema`() {
        assertBad(base().with("unknown", bool(true)), "", "does not fit the recipe schema")
    }

    @Test
    fun `a phrase list must be one the words define`() {
        val recipe = base().with(
            "article/clean",
            obj("""{"anywhere":[{"drop_words":"nope"}]}""")
        )
        assertBad(recipe, "article.clean.anywhere[0].drop_words", "unknown phrase list")
    }

    @Test
    fun `a pattern must compile`() {
        val recipe = base().with("article/body", obj("""{"css":"article","match":"("}"""))
        assertBad(recipe, "article.body.match", "does not compile")
    }

    @Test
    fun `a selector must be one jsoup reads`() {
        val recipe = base().with("article/body", obj("""{"css":"div["}"""))
        assertBad(recipe, "article.body.css", "jsoup cannot read")
    }

    @Test
    fun `a JSON path must be one the reader walks`() {
        val recipe = base().with(
            "latest/parse",
            obj("""{"as":"json","url":{"json":"link"},"items":"items[0"}""")
        )
        assertBad(recipe, "latest.parse.items", "JSON path is not valid")
    }

    @Test
    fun `a date format must be one the parser reads`() {
        val recipe = base().with("dates/formats", arr(str("yyyyy")))
        assertBad(recipe, "dates.formats[0]", "date format is not valid")
    }

    @Test
    fun `a placeholder that belongs to no place is refused`() {
        val recipe = base().with(
            "latest/fetch",
            obj("""{"via":["http"],"url":"https://example.lk/news?page={page}"}""")
        )
        assertBad(recipe, "latest.fetch.url", "unknown placeholder {page}")
    }

    @Test
    fun `a history fill may read the same page of another list`() {
        val fill = """{"from":"listing","fields":["image"],""" +
            """"fetch":{"via":["http"],"url":"https://example.lk/html?page={page}"},""" +
            """"parse":{"as":"html","items":"article","url":{"css":"a","attr":"href"}}}"""
        val history = base().with("history", pages().with("fill", arr(obj(fill))))
        assertGood(history)

        val latest = base().with("latest/fill", arr(obj(fill)))
        assertBad(latest, "latest.fill[0].fetch.url", "unknown placeholder {page}")
    }

    @Test
    fun `a pager whose placeholder is not used is refused`() {
        val recipe = base().with(
            "history",
            pages().with(
                "fetch",
                obj("""{"via":["http"],"url":"https://example.lk/old"}""")
            )
        )
        assertBad(recipe, "history.pager", "must use a {page} placeholder")
    }

    @Test
    fun `an address must use HTTPS`() {
        val recipe = base().with(
            "latest/fetch",
            obj("""{"via":["http"],"url":"http://example.lk/news"}""")
        )
        assertBad(recipe, "latest.fetch.url", "must use HTTPS")
    }

    @Test
    fun `an address must stay inside the site domains and hosts`() {
        val recipe = base().with(
            "latest/fetch",
            obj("""{"via":["http"],"url":"https://other.lk/news"}""")
        )
        assertBad(recipe, "latest.fetch.url", "not in site.domains or site.hosts")
    }

    @Test
    fun `match identity and url patterns allow one group`() {
        val recipe = base().with("article/body", obj("""{"css":"article","match":"(a)(b)"}"""))
        assertBad(recipe, "article.body.match", "at most one group")
    }

    @Test
    fun `html needs items and url`() {
        val recipe = base().with("latest/parse", obj("""{"as":"html","items":"article"}"""))
        assertBad(recipe, "latest.parse.url", "html needs url")
    }

    @Test
    fun `json needs url`() {
        val recipe = base().with("latest/parse", obj("""{"as":"json"}"""))
        assertBad(recipe, "latest.parse.url", "json needs url")
    }

    @Test
    fun `rss and sitemap take no items`() {
        val recipe = base().with("latest/parse", obj("""{"as":"rss","items":"article"}"""))
        assertBad(recipe, "latest.parse.items", "rss and sitemap need no items")
    }

    @Test
    fun `embedded is only for json`() {
        val recipe = base().with(
            "latest/parse",
            obj(
                """{"as":"html","items":"article","url":{"css":"a","attr":"href"},"embedded":{"find":{"css":"script"}}}"""
            )
        )
        assertBad(recipe, "latest.parse.embedded", "embedded is only for json")
    }

    @Test
    fun `covers must name a history list`() {
        val recipe = base().with("latest/covers", arr(str("main")))
        assertBad(recipe, "latest.covers[0]", "covers names no history list")
    }

    @Test
    fun `covers with same_as does not fit the schema`() {
        val recipe = base().with("latest", obj("""{"same_as":"history","covers":["main"]}"""))
        assertBad(recipe, "", "does not fit the recipe schema")
    }

    @Test
    fun `same_as history needs a history list`() {
        val recipe = base().with("latest", obj("""{"same_as":"history"}"""))
        assertBad(recipe, "latest.same_as", "same_as history needs a history list")
    }

    @Test
    fun `parse latest and same_as history cannot point at each other`() {
        val recipe = base()
            .with("latest", obj("""{"same_as":"history"}"""))
            .with("history", pages().with("parse", str("latest")))
        assertBad(recipe, "history.parse", "cannot take the latest parser")
    }

    @Test
    fun `joins_home cannot take a title from fill`() {
        val recipe = base().with(
            "history",
            pages()
                .with("joins_home", bool(true))
                .with(
                    "fill",
                    arr(
                        obj(
                            """{"from":"listing","fields":["title"],"fetch":{"url":"https://example.lk/feed"},"parse":{"as":"rss"}}"""
                        )
                    )
                )
        )
        assertBad(recipe, "history.fill[0]", "cannot take a title or a date from fill")
    }

    @Test
    fun `joins_home needs titles and dates from the list`() {
        val recipe = base().with(
            "history",
            pages()
                .with("parse", obj("""{"as":"json","url":{"json":"link"}}"""))
                .with("fetch", obj("""{"via":["http"],"url":"https://example.lk/old"}"""))
                .with("pager", obj("""{"by":"none"}"""))
        )
        assertBad(recipe, "history", "joins_home needs titles and dates")
    }

    @Test
    fun `a history list without dates is refused`() {
        val recipe = base().with(
            "history",
            pages()
                .with("parse", obj("""{"as":"json","url":{"json":"link"}}"""))
                .with("fetch", obj("""{"via":["http"],"url":"https://example.lk/old"}"""))
                .with("pager", obj("""{"by":"none"}"""))
        )
            .with("history/joins_home", bool(false))
        assertBad(recipe, "history", "history needs a date")
    }

    @Test
    fun `a history list may take its dates from a fill listing`() {
        val recipe = base().with(
            "history",
            pages()
                .with("parse", obj("""{"as":"json","url":{"json":"link"}}"""))
                .with("fetch", obj("""{"via":["http"],"url":"https://example.lk/old"}"""))
                .with("pager", obj("""{"by":"none"}"""))
        )
            .with("history/joins_home", bool(false))
            .with(
                "history/fill",
                arr(
                    obj(
                        """{"from":"listing","fields":["time"],"fetch":{"url":"https://example.lk/feed"},"parse":{"as":"rss"}}"""
                    )
                )
            )
        assertGood(recipe)
    }

    @Test
    fun `a json entry that uses ref needs a ref from a list`() {
        val recipe = base().with(
            "article/from",
            arr(
                obj(
                    """{"as":"json","fetch":{"via":["http"],"url":"https://example.lk/api/{ref}"},"body":{"json":"content"}}"""
                )
            )
        )
        assertBad(recipe, "article.from[0].fetch.url", "json entry needs a ref")
    }

    @Test
    fun `an inline entry needs a body from a list`() {
        val recipe = base().with("article/from", arr(obj("""{"as":"inline"}""")))
        assertBad(recipe, "article.from[0].as", "inline entry needs a body")
    }

    @Test
    fun `an inline entry is fine when rss carries the text`() {
        val recipe = base()
            .with("latest/parse", obj("""{"as":"rss"}"""))
            .with("history", obj("""{"none":"No older list is available"}"""))
            .with("article/from", arr(obj("""{"as":"inline"}""")))
        assertGood(recipe)
    }

    @Test
    fun `latest takes at most six lists`() {
        val lists = JsonArray((0..6).map { obj("""{"id":"list-$it"}""") })
        assertBad(base().with("latest/lists", lists), "latest.lists", "more than 6 lists")
    }

    @Test
    fun `history takes at most six lists`() {
        val lists = JsonArray((0..6).map { obj("""{"id":"list-$it"}""") })
        assertBad(
            base().with("history", pages().with("lists", lists)),
            "history.lists",
            "more than 6 lists"
        )
    }

    @Test
    fun `a pipeline takes at most 500 patterns`() {
        val blocks = JsonArray((1..501).map { obj("""{"cut":"x"}""") })
        val recipe = base().with("article/clean", obj("""{"anywhere":[]}"""))
            .with("article/clean/anywhere", blocks)
        assertBad(recipe, "", "more than 500 patterns")
    }

    @Test
    fun `a pattern takes at most 500 characters`() {
        val recipe = base().with(
            "article/body",
            obj("""{"css":"article","match":"${"a".repeat(501)}"}""")
        )
        assertBad(recipe, "article.body.match", "longer than 500 characters")
    }

    @Test
    fun `order slack must be zero with a time pager`() {
        val recipe = base().with(
            "history",
            pages()
                .with(
                    "fetch",
                    obj("""{"via":["http"],"url":"https://example.lk/old?before={before}"}""")
                )
                .with("pager", obj("""{"by":"time"}"""))
                .with("order_slack_minutes", num(15))
        )
        assertBad(recipe, "history.order_slack_minutes", "must be 0")
    }

    @Test
    fun `a selector must not name a four digit year`() {
        val recipe = base().with("browser/dismiss", arr(str("#news-2026")))
        assertBad(recipe, "browser.dismiss[0]", "must not name 2026")
    }

    @Test
    fun `a links pattern must not name a four digit year`() {
        val recipe = base().with(
            "history",
            pages().with(
                "links",
                arr(obj("""{"keep":"/news/2026/"}"""))
            )
        )
        assertBad(recipe, "history.links[0].keep", "must not name 2026")
    }

    @Test
    fun `readable is only for article bodies`() {
        val recipe = base().with("article/title", obj("""{"css":"h1","readable":true}"""))
        assertBad(recipe, "article.title", "readable is only for article bodies")
    }

    @Test
    fun `attr needs css or xml`() {
        val recipe = base().with("article/body", obj("""{"attr":"href"}"""))
        assertBad(recipe, "article.body", "attr needs css or xml")
    }

    @Test
    fun `text needs css`() {
        val recipe = base().with("article/body", obj("""{"text":"all"}"""))
        assertBad(recipe, "article.body", "text needs css")
    }

    @Test
    fun `format is only for dates`() {
        val recipe = base().with("article/title", obj("""{"css":"h1","format":"yyyy"}"""))
        assertBad(recipe, "article.title", "format is only for dates")
    }

    @Test
    fun `zone is only for dates`() {
        val recipe = base().with("article/title", obj("""{"css":"h1","zone":"Asia/Colombo"}"""))
        assertBad(recipe, "article.title", "zone is only for dates")
    }

    @Test
    fun `a replacement must have a pattern and new text`() {
        val recipe = base().with(
            "article/body",
            obj("""{"css":"article","replace":[["only"]]}""")
        )
        assertBad(recipe, "", "does not fit the recipe schema")
    }

    @Test
    fun `prepare cannot contain another prepare`() {
        val recipe = base().with(
            "latest/fetch",
            obj(
                """{"via":["http"],"url":"https://example.lk/news",
               "prepare":{"fetch":{"url":"https://example.lk/login",
                 "prepare":{"fetch":{"url":"https://example.lk/login"},"take":{"t":{"css":"meta"}}}},
                 "take":{"token":{"css":"meta"}}}}"""
            )
        )
        assertBad(recipe, "latest.fetch.prepare.fetch.prepare", "cannot contain another prepare")
    }

    @Test
    fun `robots ignore needs a reason`() {
        val recipe = base().with("site/robots", obj("""{"ignore":true}"""))
        assertBad(recipe, "site.robots", "robots ignore needs a reason")
    }

    @Test
    fun `POST cannot use the browser`() {
        val recipe = base().with(
            "latest/fetch",
            obj("""{"via":["browser"],"method":"POST","url":"https://example.lk/news"}""")
        )
        assertBad(recipe, "latest.fetch", "POST cannot use the browser")
    }

    @Test
    fun `headers may not set Host Authorization or connection headers`() {
        val recipe = base().with("site/headers", obj("""{"Host":"example.lk"}"""))
        assertBad(recipe, "site.headers.Host", "cannot set the Host header")
    }

    @Test
    fun `all finished recipes pass the rules`() {
        val pipelines = resource("/recipes/index.txt").lineSequence()
            .map(String::trim).filter(String::isNotEmpty).toList()
        assertTrue(pipelines.isNotEmpty())

        fun validate(): Int {
            var problems = 0
            pipelines.forEach { pipeline ->
                val text = resource("/recipes/${pipeline.replace('/', '-')}.json")
                val found = RecipeRules.problems(pipeline, text)
                problems += found.size
                assertTrue("$pipeline: $found", found.isEmpty())
            }
            return problems
        }

        repeat(2) { validate() }
        val elapsedMs = (1..TIMING_TRIES).minOf {
            measureTimeMillis { assertEquals(0, validate()) }
        }

        println("validated ${pipelines.size} recipes in $elapsedMs ms")
        assertTrue("validated ${pipelines.size} recipes in $elapsedMs ms", elapsedMs < 5_000)
    }

    private fun assertGood(recipe: JsonObject) {
        val problems = RecipeRules.problems("example/en", recipe.toString())
        assertTrue(problems.toString(), problems.isEmpty())
    }

    private fun assertBad(recipe: JsonObject, path: String, message: String) {
        val problems = RecipeRules.problems("example/en", recipe.toString())
        assertTrue(
            "no $path problem saying $message in $problems",
            problems.any { it.path == path && message in it.message }
        )
    }

    private fun base(): JsonObject = obj(BASE)

    private fun pages(): JsonObject = obj(
        """
        {
          "fetch": {"via":["http"],"url":"https://example.lk/old/{page}"},
          "parse": {"as":"rss"},
          "lists": [{"id":"main"}],
          "pager": {"by":"page","first":1}
        }
    """
    )

    private fun JsonObject.with(path: String, value: JsonElement): JsonObject {
        val slash = path.indexOf('/')
        if (slash < 0) {
            return JsonObject(toMutableMap().apply { put(path, value) })
        }
        val head = path.substring(0, slash)
        val child = this[head] as? JsonObject ?: JsonObject(emptyMap())
        return JsonObject(
            toMutableMap().apply {
                put(head, child.with(path.substring(slash + 1), value))
            }
        )
    }

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun str(text: String): JsonPrimitive = JsonPrimitive(text)

    private fun num(value: Int): JsonPrimitive = JsonPrimitive(value)

    private fun bool(value: Boolean): JsonPrimitive = JsonPrimitive(value)

    private fun arr(vararg items: JsonElement): JsonArray = JsonArray(items.toList())

    private fun resource(name: String): String {
        val stream = javaClass.getResourceAsStream(name)
            ?: throw FileNotFoundException(name)
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private companion object {
        const val TIMING_TRIES = 3

        val BASE = """
            {
              "site": {"domains":["example.lk"],"timezone":"Asia/Colombo"},
              "dates": {"formats":[],"zones":{},"order":"dmy"},
              "words": "words-en",
              "browser": {},
              "latest": {
                "fetch": {"via":["http"],"url":"https://example.lk/news"},
                "parse": {"as":"html","items":"article","url":{"css":"a","attr":"href"}}
              },
              "history": {"none":"No older list is available"},
              "card": {},
              "article": {
                "from": [{"as":"page","fetch":{"via":["http"],"url":"{url}"}}],
                "body": {"css":"article"}
              }
            }
        """
    }
}
