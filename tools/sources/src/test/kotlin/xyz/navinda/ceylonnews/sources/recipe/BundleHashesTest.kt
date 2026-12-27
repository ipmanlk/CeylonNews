package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes

class BundleHashesTest {
    private val recipe = Json.parseToJsonElement(RECIPE) as JsonObject
    private val table = Json.parseToJsonElement(WORDS) as JsonObject

    @Test
    fun `settings the hashes leave out change no hash`() {
        val baseline = hashes(recipe)
        for (path in SETTINGS) {
            val changed = mutate(recipe, path, different(node(recipe, path)))
            assertEquals(
                "changing ${path.joinToString(".")} changed a hash",
                baseline,
                hashes(changed)
            )
        }
    }

    @Test
    fun `the same names inside query, body and vars still change the hash`() {
        for (name in SETTING_NAMES) {
            for (home in listOf("latest", "history")) {
                for (path in authorMaps[home].orEmpty()) {
                    val before = hashes(put(recipe, path, name, JsonPrimitive("first")))
                    val after = hashes(put(recipe, path, name, JsonPrimitive("second")))
                    assertOnlyChanged(home, name, path, before, after)
                }
            }
        }
    }

    @Test
    fun `quality max is not a fill max`() {
        val baseline = hashes(recipe)
        val changed = mutate(
            recipe,
            listOf("article", "quality", "max_phrases", "max"),
            JsonPrimitive(2)
        )
        val after = hashes(changed)
        assertEquals(baseline.card, after.card)
        assertEquals(baseline.latest, after.latest)
        assertEquals(baseline.history, after.history)
        assertNotEquals(baseline.article, after.article)
    }

    private fun assertOnlyChanged(
        home: String,
        name: String,
        path: List<String>,
        before: RecipeHashes,
        after: RecipeHashes
    ) {
        val where = "$name in ${path.joinToString(".")}"
        assertEquals("card changed for $where", before.card, after.card)
        assertEquals("article changed for $where", before.article, after.article)
        if (home == "latest") {
            assertEquals("history changed for $where", before.history, after.history)
            assertNotEquals("latest did not change for $where", before.latest, after.latest)
        } else {
            assertEquals("latest changed for $where", before.latest, after.latest)
            assertNotEquals("history did not change for $where", before.history, after.history)
        }
    }

    private fun hashes(value: JsonElement): RecipeHashes {
        val objectValue = value as? JsonObject
            ?: throw IllegalArgumentException("not an object")
        return BundleHashes.of(objectValue, table, 1)
    }

    private fun node(element: JsonElement, path: List<String>): JsonElement {
        if (path.isEmpty()) return element
        val head = path.first()
        val child = when (element) {
            is JsonObject -> element.getValue(head)
            is JsonArray -> element[head.toInt()]
            else -> throw IllegalArgumentException("not a container at $head")
        }
        return node(child, path.drop(1))
    }

    private fun mutate(element: JsonElement, path: List<String>, value: JsonElement): JsonElement {
        if (path.isEmpty()) return value
        val head = path.first()
        return when (element) {
            is JsonObject -> JsonObject(
                element + (head to mutate(element.getValue(head), path.drop(1), value))
            )

            is JsonArray -> JsonArray(
                element.mapIndexed { index, item ->
                    if (index == head.toInt()) mutate(item, path.drop(1), value) else item
                }
            )

            else -> throw IllegalArgumentException("not a container at $head")
        }
    }

    private fun put(
        element: JsonElement,
        path: List<String>,
        name: String,
        value: JsonPrimitive
    ): JsonElement {
        if (path.isEmpty()) {
            val objectValue = element as? JsonObject
                ?: throw IllegalArgumentException("not an object")
            return JsonObject(objectValue + (name to value))
        }
        val head = path.first()
        return when (element) {
            is JsonObject -> JsonObject(
                element + (head to put(element.getValue(head), path.drop(1), name, value))
            )

            is JsonArray -> JsonArray(
                element.mapIndexed { index, item ->
                    if (index == head.toInt()) put(item, path.drop(1), name, value) else item
                }
            )

            else -> throw IllegalArgumentException("not a container at $head")
        }
    }

    private fun different(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(mapOf("changed" to JsonPrimitive(true)))

        is JsonArray -> JsonArray(listOf(JsonPrimitive("changed")))

        is JsonPrimitive -> when {
            element.isString -> JsonPrimitive("${element.content}-changed")

            element.content.toBooleanStrictOrNull() != null ->
                JsonPrimitive(!element.content.toBooleanStrict())

            else -> JsonPrimitive(element.content.toInt() + 1)
        }
    }

    private companion object {
        val SETTINGS = listOf(
            listOf("latest", "every_minutes"),
            listOf("latest", "limit"),
            listOf("history", "joins_home"),
            listOf("history", "max_age_days"),
            listOf("history", "recheck_days"),
            listOf("latest", "fetch", "via"),
            listOf("latest", "fetch", "headers"),
            listOf("latest", "fetch", "browser"),
            listOf("history", "fetch", "via"),
            listOf("history", "fetch", "headers"),
            listOf("history", "fetch", "browser"),
            listOf("latest", "fetch", "prepare", "fetch", "via"),
            listOf("latest", "fetch", "prepare", "fetch", "headers"),
            listOf("history", "fetch", "prepare", "fetch", "headers"),
            listOf("article", "from", "0", "fetch", "via"),
            listOf("article", "from", "0", "fetch", "headers"),
            listOf("article", "from", "0", "fetch", "browser"),
            listOf("site", "robots"),
            listOf("site", "headers"),
            listOf("article", "image", "referer"),
            listOf("latest", "fill", "0", "max"),
            listOf("history", "fill", "0", "max"),
            listOf("article", "from", "0", "fill", "0", "max")
        )
        val SETTING_NAMES = listOf(
            "every_minutes",
            "limit",
            "joins_home",
            "max_age_days",
            "recheck_days",
            "via",
            "browser",
            "headers",
            "robots",
            "referer",
            "max"
        )
        val authorMaps = mapOf(
            "latest" to listOf(
                listOf("latest", "fetch", "query"),
                listOf("latest", "fetch", "body", "json"),
                listOf("latest", "lists", "0", "vars")
            ),
            "history" to listOf(
                listOf("history", "fetch", "query"),
                listOf("history", "fetch", "body", "json"),
                listOf("history", "lists", "0", "vars")
            )
        )
        const val WORDS = """
            {
              "language": "en",
              "months": [["january"]],
              "weekdays": [["monday"]],
              "am": ["am"],
              "pm": ["pm"],
              "now": ["now"],
              "today": ["today"],
              "yesterday": ["yesterday"],
              "one": ["one"],
              "units": {"day": ["day"]},
              "relative": ["ago"],
              "date_labels": ["published"],
              "sentence_ends": ["."],
              "phrases": {}
            }
        """
        const val RECIPE = """
            {
              "site": {
                "domains": ["example.com"],
                "robots": {"ignore": ["/private"], "reason": "Test pages"},
                "headers": {"Accept-Language": "en"}
              },
              "dates": {"formats": ["d M yyyy"], "zones": {}, "order": "dmy"},
              "card": [{"css": "h2"}],
              "browser": {"quiet_ms": 1000},
              "latest": {
                "every_minutes": 60,
                "limit": 40,
                "fetch": {
                  "url": "https://example.com/latest",
                  "via": ["http"],
                  "headers": {"Accept": "text/html"},
                  "browser": false,
                  "prepare": {
                    "fetch": {
                      "url": "https://example.com/token",
                      "via": ["http"],
                      "headers": {"X-Token": "old"}
                    }
                  },
                  "query": {"page": "1"},
                  "body": {"json": {"page": "1"}}
                },
                "parse": {
                  "as": "html",
                  "items": "article",
                  "url": {"css": "a", "attr": "href"},
                  "title": {"css": "h1"}
                },
                "fill": [{"from": "fetch", "fields": ["title"], "max": 10}],
                "lists": [{"id": "latest", "vars": {"page": "1"}}]
              },
              "history": {
                "joins_home": true,
                "max_age_days": 365,
                "recheck_days": 7,
                "fetch": {
                  "url": "https://example.com/archive",
                  "via": ["http"],
                  "headers": {"Accept": "text/html"},
                  "browser": false,
                  "body": {"json": {"page": "1", "query": {"limit": 5}}},
                  "prepare": {
                    "fetch": {
                      "url": "https://example.com/token",
                      "headers": {"X-Token": "old"}
                    }
                  },
                  "query": {"page": "1"}
                },
                "parse": {
                  "as": "html",
                  "items": "article",
                  "url": {"css": "a", "attr": "href"},
                  "title": {"css": "h1"}
                },
                "fill": [{"from": "fetch", "fields": ["title"], "max": 10}],
                "lists": [{"id": "archive", "vars": {"page": "1"}}]
              },
              "article": {
                "from": [{
                  "as": "page",
                  "fetch": {
                    "url": "{url}",
                    "via": ["http"],
                    "headers": {"Accept": "text/html"},
                    "browser": false,
                    "prepare": {
                      "fetch": {
                        "url": "https://example.com/token",
                        "via": ["http"]
                      }
                    }
                  },
                  "fill": [{"from": "fetch", "fields": ["body"], "max": 10}]
                }],
                "body": [{"readable": true}],
                "image": {"from": ["card"], "referer": "article"},
                "quality": {
                  "min_chars": 100,
                  "max_phrases": {"list": "related", "max": 1}
                }
              }
            }
        """
    }
}
