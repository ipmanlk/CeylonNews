package xyz.navinda.ceylonnews.sources.recipe

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeMergeTest {
    private val json = Json

    @Test
    fun `first goes in front and add goes after the inherited list`() {
        assertEquals(
            element("""[{"a":0},{"a":1},{"a":2},{"a":3}]"""),
            merge("""[{"a":1},{"a":2}]""", """{"${'$'}first":[{"a":0}],"${'$'}add":[{"a":3}]}""")
        )
    }

    @Test
    fun `remove runs before first and add`() {
        assertEquals(
            element("""["z","a","c","b"]"""),
            merge(
                """["a","b","c"]""",
                """{"${'$'}remove":["b"],"${'$'}first":["z"],"${'$'}add":["b"]}"""
            )
        )
    }

    @Test
    fun `remove that matches nothing fails with the file and field`() {
        val error = assertThrows(MergeException::class.java) {
            merge("""["a","b"]""", """{"${'$'}remove":["c"]}""", "latest.links")
        }
        assertTrue(error.message.orEmpty().contains("layer.json"))
        assertTrue(error.message.orEmpty().contains("latest.links"))
    }

    @Test
    fun `remove fails when nothing is inherited`() {
        assertThrows(MergeException::class.java) {
            merge(null, """{"${'$'}remove":["c"]}""")
        }
    }

    @Test
    fun `first and add work when nothing is inherited`() {
        assertEquals(
            element("""["a","b"]"""),
            merge(null, """{"${'$'}first":["a"],"${'$'}add":["b"]}""")
        )
    }

    @Test
    fun `a single value replaces an object`() {
        assertEquals(element("""{"x":5}"""), merge("""{"x":{"a":1}}""", """{"x":5}"""))
    }

    @Test
    fun `a list replaces the whole list`() {
        assertEquals(element("""{"x":[3]}"""), merge("""{"x":[1,2]}""", """{"x":[3]}"""))
    }

    @Test
    fun `objects join key by key`() {
        assertEquals(
            element("""{"x":{"a":1,"b":3}}"""),
            merge("""{"x":{"a":1,"b":2}}""", """{"x":{"b":3}}""")
        )
    }

    @Test
    fun `a field unset removes the inherited field`() {
        assertEquals(
            element("""{"keep":1}"""),
            merge("""{"keep":1,"drop":2}""", """{"drop":{"${'$'}unset":true}}""")
        )
    }

    @Test
    fun `an object unset forgets the inherited object and keeps the other keys`() {
        assertEquals(
            element("""{"one":{"a":9}}"""),
            merge("""{"one":{"a":1,"b":2}}""", """{"one":{"${'$'}unset":true,"a":9}}""")
        )
    }

    @Test
    fun `a single extractor counts as a list for first`() {
        assertEquals(
            element("""{"x":[{"css":"first"},{"css":"base"}]}"""),
            merge("""{"x":{"css":"base"}}""", """{"x":{"${'$'}first":[{"css":"first"}]}}""")
        )
    }

    private fun merge(base: String?, layer: String, field: String = "field"): JsonElement {
        val layerValue = node(layer, "layer.json")
        val baseValue = base?.let { node(it, "base.json") }
        return RecipeMerge.merge(baseValue, layerValue, field, layerValue.origin).toJson()
    }

    private fun node(text: String, origin: String): Sourced = sourced(element(text), origin)

    private fun element(text: String): JsonElement = json.parseToJsonElement(text)
}

class RecipeAuthoringTest {
    private val json = Json

    @Test
    fun `all 56 drafts merge to the recorded recipes`() {
        val sources = File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
        val recipes = File(requireNotNull(System.getProperty("finishedRecipesDirectory")))
        val pipelineIds = recipes.resolve("index.txt").readLines().filter(String::isNotBlank)
        val authoring = RecipeAuthoring(sources)
        assertEquals(56, pipelineIds.size)
        assertEquals(56, authoring.pipelines().size)
        for (pipeline in pipelineIds) {
            val expected = json.parseToJsonElement(
                recipes.resolve("${pipeline.replace('/', '-')}.json").readText()
            )
            val actual = authoring.build(pipeline).recipe
            assertEquals(pipeline, expected, actual)
        }
    }

    @Test
    fun `later layers win in the order defaults templates publisher pipeline`() {
        val authoring = authoring(
            defaults = """
                {"${'$'}schema":"ignored","note":"ignored",
                 "site":{"timezone":"Asia/Colombo"},
                 "card":{"title":[{"cut_end":"x"}]},
                 "article":{"from":[{"as":"inline"}],"body":{"css":"defaults"}}}
            """.trimIndent(),
            templates = mapOf(
                "base" to """
                    {"vars":{"tvar":"template"},
                     "site":{"domains":["template.example"]},
                     "latest":{"fetch":{"url":"{{site}}/list"},
                              "parse":{"as":"html","items":"a","url":{"css":"a","attr":"href"},
                                       "title":{"css":"a"}}},
                     "history":{"fetch":{"url":"{{site}}/older?page={page}"},
                               "parse":"latest","lists":[{"id":"main"}],"pager":{"by":"page"}},
                     "article":{"body":{"${'$'}first":[{"css":"template"}]}}}
                """.trimIndent()
            ),
            publishers = mapOf(
                "p" to """
                    {"id":"p","name":"P","homepage":"https://p.example/",
                     "site":{"domains":{"${'$'}add":["p.example"]}},
                     "article":{"clean":{"remove":{"${'$'}add":["pub"]}}},
                     "pipelines":{"en":{"use":["base"],
                       "vars":{"site":"https://p.example/site"},
                       "latest":{"${'$'}unset":true,"fetch":{"url":"{{site}}/rss"},"parse":{"as":"rss"}},
                       "history":{"order_slack_minutes":45}}}}
                """.trimIndent()
            )
        )
        val finished = authoring.build("p/en")
        val recipe = finished.recipe

        assertEquals(listOf("template.example", "p.example"), recipe.strings("site", "domains"))
        assertEquals(listOf("pub"), recipe.strings("article", "clean", "remove"))
        assertEquals(
            listOf("template", "defaults"),
            recipe.array("article", "body").map {
                it.jsonObject.getValue("css").jsonPrimitive.content
            }
        )
        assertEquals("rss", recipe.string("latest", "parse", "as"))
        assertEquals(
            "https://p.example/site/older?page={page}",
            recipe.string("history", "fetch", "url")
        )
        assertEquals(45, recipe.obj("history")["order_slack_minutes"]?.jsonPrimitive?.int)

        assertEquals("shared/defaults.json", finished.origins["site.timezone"])
        assertEquals("shared/templates/base.json", finished.origins["site.domains[0]"])
        assertEquals("publishers/p.json", finished.origins["site.domains[1]"])
        assertEquals("publishers/p.json", finished.origins["article.clean.remove[0]"])
        assertEquals("shared/templates/base.json", finished.origins["article.body[0].css"])
        assertEquals("shared/defaults.json", finished.origins["article.body[1].css"])
        assertEquals("shared/templates/base.json", finished.origins["history.fetch.url"])
        assertEquals(
            "publishers/p.json pipelines/en",
            finished.origins["history.order_slack_minutes"]
        )
        assertEquals("publishers/p.json pipelines/en", finished.origins["latest.fetch.url"])
        assertEquals("format", finished.origins["latest.fetch.via[0]"])
        assertEquals("pipeline language", finished.origins["words"])
    }

    @Test
    fun `an unresolved variable names the file and field`() {
        val error = assertThrows(MergeException::class.java) {
            authoring(
                defaults = "{}",
                publishers = mapOf(
                    "p" to minimalPublisher(
                        history = """{"none":"Older stories are missing {{nowhere}}"}"""
                    )
                )
            ).build("p/en")
        }
        assertTrue(error.message.orEmpty().contains("publishers/p.json pipelines/en"))
        assertTrue(error.message.orEmpty().contains("history.none"))
        assertTrue(error.message.orEmpty().contains("{{nowhere}}"))
    }

    @Test
    fun `a missing template names the publisher file and use entry`() {
        val error = assertThrows(MergeException::class.java) {
            authoring(
                defaults = "{}",
                publishers = mapOf("p" to minimalPublisher(extra = """"use":["gone"]"""))
            ).build("p/en")
        }
        assertTrue(error.message.orEmpty().contains("publishers/p.json"))
        assertTrue(error.message.orEmpty().contains("pipelines.en.use[0]"))
        assertTrue(error.message.orEmpty().contains("shared/templates/gone.json"))
    }

    @Test
    fun `duplicate publisher ids fail before merging`() {
        val error = assertThrows(MergeException::class.java) {
            authoring(
                defaults = "{}",
                publishers = mapOf(
                    "a" to minimalPublisher(),
                    "b" to minimalPublisher()
                )
            ).build("p/en")
        }
        assertTrue(error.message.orEmpty().contains("duplicate publisher id p"))
    }

    @Test
    fun `duplicate list ids name the second list`() {
        val error = assertThrows(MergeException::class.java) {
            authoring(
                defaults = "{}",
                publishers = mapOf(
                    "p" to minimalPublisher(
                        latest = """
                            {"fetch":{"url":"{{site}}/list"},
                             "parse":{"as":"html","items":"a","url":{"css":"a","attr":"href"},
                                      "title":{"css":"a"}},
                             "lists":[{"id":"main"},{"id":"main"}]}
                        """.trimIndent()
                    )
                )
            ).build("p/en")
        }
        assertTrue(error.message.orEmpty().contains("latest.lists[1].id"))
        assertTrue(error.message.orEmpty().contains("duplicate list id main"))
    }

    private fun authoring(
        defaults: String,
        templates: Map<String, String> = emptyMap(),
        publishers: Map<String, String>
    ): RecipeAuthoring {
        val directory = Files.createTempDirectory("recipe-authoring-test").toFile()
        directory.resolve("shared").mkdirs()
        directory.resolve("shared/templates").mkdirs()
        directory.resolve("publishers").mkdirs()
        directory.resolve("shared/defaults.json").writeText(defaults)
        for ((name, text) in templates) {
            directory.resolve("shared/templates/$name.json").writeText(text)
        }
        for ((name, text) in publishers) {
            directory.resolve("publishers/$name.json").writeText(text)
        }
        return RecipeAuthoring(directory)
    }

    private fun minimalPublisher(
        latest: String = """{"same_as":"history"}""",
        history: String = """{"none":"No older stories here"}""",
        extra: String = ""
    ): String {
        val separator = if (extra.isEmpty()) "" else ",$extra"
        return """
            {"id":"p","name":"P","homepage":"https://p.example",
             "pipelines":{"en":{"latest":$latest,
               "history":$history,
               "article":{"from":[{"as":"inline"}],"body":{"css":"x"}}$separator}}}
        """.trimIndent()
    }

    private fun element(text: String): JsonElement = json.parseToJsonElement(text)

    private fun JsonObject.strings(vararg path: String): List<String> =
        array(*path).map { it.jsonPrimitive.content }

    private fun JsonObject.array(vararg path: String): JsonArray =
        this.path(path) as JsonArray

    private fun JsonObject.string(vararg path: String): String =
        this.path(path).jsonPrimitive.content

    private fun JsonObject.obj(vararg path: String): JsonObject = this.path(path).jsonObject

    private fun JsonObject.path(path: Array<out String>): JsonElement {
        var value: JsonElement = this
        for (name in path) {
            value = (value as JsonObject).getValue(name)
        }
        return value
    }
}
