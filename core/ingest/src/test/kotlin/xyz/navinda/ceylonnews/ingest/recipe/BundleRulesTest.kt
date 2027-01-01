package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The envelope checks, and the proof that one bad pipeline stays inside its own id. */
class BundleRulesTest {
    @Test
    fun `a good bundle has no problems`() {
        assertGood(base())
    }

    @Test
    fun `format must be one`() {
        assertBad(base().with("format", num(2)), "format", "format must be 1")
    }

    @Test
    fun `version must be positive`() {
        assertBad(base().with("version", num(0)), "version", "version must be positive")
    }

    @Test
    fun `key_id must name the signing key`() {
        assertBad(base().with("key_id", str("")), "key_id", "key_id must name")
    }

    @Test
    fun `published_at must be an instant`() {
        assertBad(base().with("published_at", str("yesterday")), "published_at", "ISO-8601")
    }

    @Test
    fun `policy cannot make the app less gentle`() {
        assertBad(
            base().with("policy/min_refresh_minutes", num(5)),
            "policy.min_refresh_minutes",
            "cannot refresh more often"
        )
        assertBad(
            base().with("policy/history_per_day", num(61)),
            "policy.history_per_day",
            "history_per_day is 0 to 60"
        )
    }

    @Test
    fun `a bundle holds at most two hundred pipelines`() {
        val pipelines = JsonArray((1..201).map { pipeline("p$it/en") })
        assertBad(base().with("pipelines", pipelines), "pipelines", "at most 200")
    }

    @Test
    fun `a bundle needs a pipeline`() {
        assertBad(base().with("pipelines", JsonArray(emptyList())), "pipelines", "at least one")
    }

    @Test
    fun `a pipeline id appears once`() {
        val pipelines = JsonArray(listOf(pipeline("example/en"), pipeline("example/en")))
        assertBad(base().with("pipelines", pipelines), "pipelines[1].id", "appears twice")
    }

    @Test
    fun `a pipeline needs a revision`() {
        val empty = pipeline("example/en", revisions = JsonArray(emptyList()))
        assertBad(
            base().with("pipelines", JsonArray(listOf(empty))),
            "pipelines[0].recipes",
            "at least one recipe"
        )
    }

    @Test
    fun `revisions come newest engine first`() {
        val revisions = JsonArray(listOf(revision(2), revision(2)))
        assertBad(
            base().with(
                "pipelines",
                JsonArray(
                    listOf(
                        pipeline("example/en", revisions = revisions)
                    )
                )
            ),
            "pipelines[0].recipes[1].min_engine",
            "lower level"
        )
    }

    @Test
    fun `a recipe names a word table the bundle carries`() {
        val recipe = recipe().with("words", str("words-missing"))
        assertBad(
            base()
                .with(
                    "pipelines",
                    JsonArray(listOf(pipeline("example/en", recipe)))
                ).with("tables", obj("""{"words-en":{"language":"en"}}""")),
            "pipelines[0].recipes[0].recipe.words",
            "is not in the bundle"
        )
    }

    @Test
    fun `the special shared tables are accepted in their bundled shape`() {
        val bundle = base()
            .with(
                "tables/bot-checks",
                obj(
                    """
                    {
                      "title": ["(?i)^just a moment$"],
                      "text": [],
                      "script": ["(?i)_cf_chl_opt"]
                    }
                    """
                )
            )
            .with("tables/ad-hosts", obj("""{"hosts":["doubleclick.net"]}"""))
        assertGood(bundle)
    }

    @Test
    fun `bot check tables reject unknown keys, wrong shapes and bad patterns`() {
        assertBad(
            base().with(
                "tables/bot-checks",
                obj("""{"title":[],"text":[],"script":[],"extra":[]}""")
            ),
            "tables/bot-checks/extra",
            "unknown key extra"
        )
        assertBad(
            base().with("tables/bot-checks", obj("""{"title":[],"text":[]}""")),
            "tables/bot-checks/script",
            "script must be a list of patterns"
        )
        assertBad(
            base().with(
                "tables/bot-checks",
                obj("""{"title":["ok","("],"text":[],"script":[]}""")
            ),
            "tables/bot-checks/title[1]",
            "does not compile"
        )
        assertBad(
            base().with(
                "tables/bot-checks",
                obj("""{"title":[1],"text":[],"script":[]}""")
            ),
            "tables/bot-checks/title[0]",
            "a pattern must be text"
        )
        assertBad(
            base().with("tables/bot-checks", JsonArray(emptyList())),
            "",
            "does not fit the bundle schema"
        )
    }

    @Test
    fun `ad host tables need a wrapped list of lower-case host names`() {
        assertBad(
            base().with("tables/ad-hosts", JsonArray(listOf(str("doubleclick.net")))),
            "",
            "does not fit the bundle schema"
        )
        assertBad(
            base().with("tables/ad-hosts", obj("""{"hosts":["Bad Host"]}""")),
            "tables/ad-hosts/hosts[0]",
            "is not a host name"
        )
        assertBad(
            base().with("tables/ad-hosts", obj("""{"hosts":"doubleclick.net"}""")),
            "tables/ad-hosts/hosts",
            "hosts must be a list of host names"
        )
        assertBad(
            base().with("tables/ad-hosts", obj("""{"hosts":[],"extra":[]}""")),
            "tables/ad-hosts/extra",
            "unknown key extra"
        )
    }

    @Test
    fun `recommended tables require publisher ids grouped by language`() {
        val good = base().with(
            "tables/recommended",
            obj("""{"en":["example"]}""")
        )
        assertGood(good)
        assertBad(
            base().with("tables/recommended", obj("""{"english":["example"]}""")),
            "tables/recommended/english",
            "not a language code"
        )
        assertBad(
            base().with("tables/recommended", obj("""{"en":["example","example"]}""")),
            "tables/recommended/en",
            "repeats a publisher"
        )
    }

    @Test
    fun `recommended sources must agree with bundle pipeline languages and ids`() {
        val withSinhalaPipeline = base().with(
            "pipelines",
            JsonArray(listOf(pipeline("example/en"), pipeline("sinhala-source/si")))
        )
        val baseBundle = RecipeJson.format.decodeFromString(
            Bundle.serializer(),
            withSinhalaPipeline
                .with("tables/recommended", obj("""{"en":["example"],"si":["sinhala-source"]}"""))
                .toString()
        )
        assertTrue(BundleRules.recommendedPipelineProblems(baseBundle).isEmpty())
        val bad = baseBundle.copy(
            tables =
                baseBundle.tables + ("recommended" to obj("""{"en":["missing"]}"""))
        )
        val problems = BundleRules.recommendedPipelineProblems(bad)
        assertTrue(problems.toString(), problems.any { "missing has no en pipeline" in it.message })
        assertTrue(
            problems.toString(),
            problems.any {
                "si has pipelines but no recommended" in
                    it.message
            }
        )
    }

    @Test
    fun `a recipe cannot name a shared table as its word table`() {
        val recipe = recipe().with("words", str("bot-checks"))
        assertBad(
            base().with(
                "pipelines",
                JsonArray(listOf(pipeline("example/en", recipe)))
            ),
            "pipelines[0].recipes[0].recipe.words",
            "bot-checks is not a word table"
        )
    }

    @Test
    fun `a bad shared table reports the bundle and not the pipelines`() {
        val problems = BundleRules.problems(
            base().with(
                "tables/bot-checks",
                obj("""{"title":["("],"text":[],"script":[]}""")
            ).toString()
        )
        assertTrue(
            problems.toString(),
            problems.any {
                it.pipeline == "bundle" &&
                    it.path == "tables/bot-checks/title[0]" &&
                    "the shared table bot-checks is invalid" in it.message
            }
        )
        assertTrue(
            problems.toString(),
            problems.none { it.pipeline != "bundle" }
        )
    }

    @Test
    fun `a paused pipeline needs a reason`() {
        assertBad(
            base().with(
                "pipelines",
                JsonArray(
                    listOf(
                        pipeline("example/en", state = "paused")
                    )
                )
            ),
            "pipelines[0].reason",
            "needs a reason"
        )
    }

    @Test
    fun `language and source id match the pipeline id`() {
        assertBad(
            base().with(
                "pipelines",
                JsonArray(
                    listOf(
                        pipeline("example/en", language = "si")
                    )
                )
            ),
            "pipelines[0].language",
            "does not match"
        )
        assertBad(
            base().with(
                "pipelines",
                JsonArray(
                    listOf(
                        pipeline("example/en", sourceId = "other")
                    )
                )
            ),
            "pipelines[0].source.id",
            "does not match"
        )
    }

    @Test
    fun `a retired source appears once and cannot replace itself`() {
        assertBad(
            base().with(
                "retired",
                JsonArray(
                    listOf(
                        obj("""{"id":"old/si"}"""),
                        obj("""{"id":"old/si"}""")
                    )
                )
            ),
            "retired[1].id",
            "appears twice"
        )
        assertBad(
            base().with(
                "retired",
                JsonArray(listOf(obj("""{"id":"old/si","replaced_by":"old/si"}""")))
            ),
            "retired[0].replaced_by",
            "cannot replace itself"
        )
    }

    @Test
    fun `a bundle larger than two megabytes is refused`() {
        val text = base().toString() + " ".repeat(2 * 1024 * 1024)
        val problems = BundleRules.problems(text)
        assertTrue(problems.toString(), problems.any { "larger than 2 MB" in it.message })
    }

    @Test
    fun `an unknown envelope field does not fit the bundle schema`() {
        assertBad(base().with("unknown", bool(true)), "", "does not fit the bundle schema")
    }

    @Test
    fun `a bad pipeline keeps its own id in the problem`() {
        val recipe = recipe().with("article/body", obj("""{"css":"div["}"""))
        val problems = BundleRules.problems(
            base().with("pipelines", JsonArray(listOf(pipeline("example/en", recipe)))).toString()
        )
        assertTrue(
            problems.toString(),
            problems.any { it.pipeline == "example/en" && it.path == "article.body.css" }
        )
        assertTrue(
            problems.toString(),
            problems.none { it.pipeline == "bundle" }
        )
    }

    @Test
    fun `a good pipeline in a broken sibling is not reported`() {
        val broken = recipe().with("article/body", obj("""{"css":"div["}"""))
        val problems = BundleRules.problems(
            base().with(
                "pipelines",
                JsonArray(
                    listOf(
                        pipeline("bad/en", broken),
                        pipeline("good/en")
                    )
                )
            ).toString()
        )
        val reported = problems.filter { it.pipeline != "bundle" }.map { it.pipeline }.toSet()
        assertEquals(setOf("bad/en"), reported)
    }

    private fun assertGood(bundle: JsonObject) {
        val problems = BundleRules.problems(bundle.toString())
        assertTrue(problems.toString(), problems.isEmpty())
    }

    private fun assertBad(bundle: JsonObject, path: String, message: String) {
        val problems = BundleRules.problems(bundle.toString())
        assertTrue(
            "no $path problem saying $message in $problems",
            problems.any { it.path == path && message in it.message }
        )
    }

    private fun base(): JsonObject = obj(
        """
        {
          "format": 1,
          "version": 1,
          "published_at": "2026-12-25T06:00:00Z",
          "key_id": "test-key",
          "policy": {"min_refresh_minutes":30,"prefetch":true,"history_per_day":60},
          "tables": {"words-en": ${validTable("en")}},
          "pipelines": [${pipeline("example/en")}],
          "retired": []
        }
    """
    )

    private fun validTable(language: String): String = """
        {
          "language": "$language",
          "months": ${JsonArray((1..12).map { JsonArray(listOf(str("month-$it"))) })},
          "weekdays": ${JsonArray((1..7).map { JsonArray(listOf(str("weekday-$it"))) })},
          "am": [], "pm": [], "now": [], "today": [], "yesterday": [], "one": [],
          "units": {
            "second": ["second"], "minute": ["minute"], "hour": ["hour"],
            "day": ["day"], "week": ["week"], "month": ["month"], "year": ["year"]
          },
          "relative": ["{n} {unit} ago"],
          "date_labels": [], "sentence_ends": [],
          "phrases": {}
        }
    """

    private fun pipeline(
        id: String,
        recipe: JsonObject = recipe(),
        state: String = "active",
        language: String = id.substringAfter('/'),
        sourceId: String = id.substringBefore('/'),
        revisions: JsonArray = JsonArray(listOf(revision(1, recipe)))
    ): JsonObject = obj(
        """
        {
          "id": "$id",
          "source": {"id":"$sourceId","name":"Example","homepage":"https://example.lk"},
          "language": "$language",
          "state": "$state",
          "recipes": $revisions
        }
    """
    )

    private fun revision(level: Int, recipe: JsonObject = recipe()): JsonObject = obj(
        """
        {
          "min_engine": $level,
          "hashes": {"card":"c","latest":"l","history":"h","article":"a"},
          "recipe": $recipe
        }
    """
    )

    private fun recipe(): JsonObject = obj(
        """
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
}
