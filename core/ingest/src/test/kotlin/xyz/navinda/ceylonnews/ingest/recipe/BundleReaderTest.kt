package xyz.navinda.ceylonnews.ingest.recipe

import kotlin.system.measureTimeMillis
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList

/** Reading a signed bundle, the pipelines it refuses, and the envelope it rejects whole. */
class BundleReaderTest {
    @Test
    fun `an unknown extra table does not reject the bundle`() {
        val tree = bundleTree(testBundle).testWith(
            "tables/future-table",
            JsonObject(mapOf("enabled" to JsonPrimitive(true)))
        )
        val result = accepted(testRead(tree.toString().toByteArray()))
        assertTrue(result.refused.toString(), result.refused.isEmpty())
        assertTrue(result.tables.containsKey("future-table"))
    }

    @Test
    fun `all finished pipelines read from one signed bundle`() {
        val bundle = testBundle.copy(
            retired = listOf(RetiredSource("old-source/en", "ada/si"))
        )
        val bytes = bundleBytes(bundle)

        testReader().read(bytes, testSign(bytes))
        var result: BundleRead? = null
        val elapsedMs = (1..TIMING_TRIES).minOf {
            measureTimeMillis { result = testReader().read(bytes, testSign(bytes)) }
        }
        println("read ${testPipelineIds().size} pipelines in $elapsedMs ms")

        val accepted = accepted(requireNotNull(result))
        val expectedIds = testPipelineIds().sorted()
        assertEquals(expectedIds, accepted.usable.map { it.id }.sorted())
        assertEquals(expectedIds, accepted.pipelines.map { it.id }.sorted())
        assertTrue(accepted.unsupported.toString(), accepted.unsupported.isEmpty())
        assertTrue(accepted.paused.toString(), accepted.paused.isEmpty())
        assertTrue(accepted.refused.toString(), accepted.refused.isEmpty())
        assertEquals(5, accepted.tables.size)
        assertEquals(listOf("https://example.lk/recipes/v1"), accepted.envelope.updateUrls)
        assertEquals(30, accepted.envelope.policy.minRefreshMinutes)
        assertEquals(listOf(RetiredSource("old-source/en", "ada/si")), accepted.retired)
        assertTrue(
            "read ${testPipelineIds().size} pipelines in $elapsedMs ms",
            elapsedMs < 5_000
        )
    }

    @Test
    fun `an unknown field refuses only its own pipeline`() {
        val tree = twoPipelines().testWith(
            "pipelines/0/recipes/0/recipe/site/unexpected",
            testNumber(1)
        )

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        val refused = result.unsupported.single()
        assertEquals("ada/si", refused.id)
        assertTrue(refused.problems.toString(), refused.problems.any { "schema" in it.message })
        assertTrue(result.refused.any { it.pipeline == "ada/si" })
    }

    @Test
    fun `a bad pattern refuses only its own pipeline`() {
        val title = JsonArray(
            listOf(JsonObject(mapOf("cut" to testText("("))))
        )
        val tree = twoPipelines().testWith(
            "pipelines/0/recipes/0/recipe/card/title",
            title
        )

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        val refused = result.unsupported.single()
        assertEquals("ada/si", refused.id)
        assertTrue(
            refused.problems.toString(),
            refused.problems.any { "card.title" in it.path && "does not compile" in it.message }
        )
    }

    @Test
    fun `a too-new engine refuses only its own pipeline`() {
        val tree = twoPipelines().testWith(
            "pipelines/0/recipes/0/min_engine",
            testNumber(2)
        )

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        val refused = result.unsupported.single()
        assertEquals("ada/si", refused.id)
        assertTrue(
            refused.problems.toString(),
            refused.problems.any { "needs engine level 2" in it.message }
        )
    }

    @Test
    fun `a wrong type refuses only its own pipeline`() {
        val tree = twoPipelines().testWith(
            "pipelines/0/recipes/0/recipe/latest/fetch",
            testText("not a request")
        )

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        val refused = result.unsupported.single()
        assertEquals("ada/si", refused.id)
        assertTrue(refused.problems.toString(), refused.problems.any { "schema" in it.message })
    }

    @Test
    fun `an older revision is used when the newest needs a newer engine`() {
        val tree = twoPipelines()
        val revision = tree["pipelines"]!!.jsonArray[0].jsonObject["recipes"]!!
            .jsonArray[0].jsonObject
        val newest = revision.testWith("min_engine", testNumber(2))
        val older = revision.testWith("min_engine", testNumber(1))
        val updated = tree.testWith(
            "pipelines/0/recipes",
            JsonArray(listOf(newest, older))
        )

        val result = accepted(testRead(updated.toString().toByteArray()))
        assertEquals(setOf("ada/si", "bbc/en"), result.usable.map { it.id }.toSet())
        val chosen = result.usable.first { it.id == "ada/si" }
        assertEquals(1, chosen.revision.minEngine)
        assertTrue(
            result.refused.toString(),
            result.refused.any { it.pipeline == "ada/si" && "needs engine level 2" in it.message }
        )
    }

    @Test
    fun `a wrong word table refuses only the pipelines that use it`() {
        val tree = twoPipelines().testWith("tables/si", testText("not a table"))

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        val refused = result.unsupported.single()
        assertEquals("ada/si", refused.id)
        assertTrue(
            refused.problems.toString(),
            refused.problems.any { "not an object" in it.message }
        )
    }

    @Test
    fun `a missing word table refuses only the pipelines that use it`() {
        val tree = twoPipelines().testWithout("tables/si")

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        assertEquals(setOf("ada/si"), result.unsupported.map { it.id }.toSet())
        assertTrue(
            result.refused.toString(),
            result.refused.any { it.pipeline == "ada/si" && "not in the bundle" in it.message }
        )
    }

    @Test
    fun `a table with eleven months refuses only the pipelines that use it`() {
        val months = twoPipelines().getValue("tables").jsonObject
            .getValue("si").jsonObject.getValue("months").jsonArray.take(11)
        assertTableRefused(
            twoPipelines().testWith("tables/si/months", JsonArray(months)),
            "months must have 12 entries"
        )
    }

    @Test
    fun `a table without a unit refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWithout("tables/si/units/hour"),
            "units needs hour"
        )
    }

    @Test
    fun `a table with a text where a list belongs refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWith("tables/si/months", testText("january")),
            "months must be a list"
        )
    }

    @Test
    fun `a table with an empty weekday refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWith("tables/si/weekdays/0", JsonArray(emptyList())),
            "a name list needs at least one name"
        )
    }

    @Test
    fun `a table with no relative phrase refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWith("tables/si/relative", JsonArray(emptyList())),
            "relative needs at least one phrase"
        )
    }

    @Test
    fun `a relative phrase without placeholders refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWith("tables/si/relative/0", testText("recently")),
            "a relative phrase needs {n} and {unit}"
        )
    }

    @Test
    fun `a phrase that does not compile refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWith(
                "tables/si/phrases/related",
                JsonArray(listOf(testText("(")))
            ),
            "phrase pattern does not compile"
        )
    }

    @Test
    fun `a blank unit name refuses only the pipelines that use it`() {
        assertTableRefused(
            twoPipelines().testWith("tables/si/units/hour/0", testText("")),
            "a list cannot hold an empty value"
        )
    }

    @Test
    fun `a bad bot check table refuses no pipeline and leaves ad hosts usable`() {
        val tree = twoPipelines().testWith(
            "tables/bot-checks/title",
            JsonArray(listOf(testText("(")))
        )

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("ada/si", "bbc/en"), result.usable.map { it.id }.toSet())
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        assertTrue(result.paused.toString(), result.paused.isEmpty())
        assertTrue(
            result.refused.toString(),
            result.refused.any {
                it.pipeline == "bundle" &&
                    it.path == "tables/bot-checks/title[0]" &&
                    "the shared table bot-checks is invalid" in it.message
            }
        )
        assertTrue(BotChecks.fromTables(result.tables).title.isEmpty())
        assertTrue(AdHostList.fromTables(result.tables).contains("doubleclick.net"))
    }

    @Test
    fun `a bad ad host table refuses no pipeline and leaves bot checks usable`() {
        val tree = twoPipelines().testWith("tables/ad-hosts/hosts/0", testText("Bad Host"))

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("ada/si", "bbc/en"), result.usable.map { it.id }.toSet())
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        assertTrue(
            result.refused.toString(),
            result.refused.any {
                it.pipeline == "bundle" &&
                    it.path == "tables/ad-hosts/hosts[0]" &&
                    "is not a host name" in it.message
            }
        )
        assertTrue(AdHostList.fromTables(result.tables).isEmpty())
        val bot = BotChecks.fromTables(result.tables)
        assertTrue(bot.matches("<html><head><title>Just a moment...</title></head></html>"))
    }

    @Test
    fun `a malformed special table is reported without touching pipelines`() {
        val tree = twoPipelines().testWith("tables/ad-hosts", testText("not a table"))

        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("ada/si", "bbc/en"), result.usable.map { it.id }.toSet())
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        assertTrue(
            result.refused.toString(),
            result.refused.any {
                it.pipeline == "bundle" &&
                    it.path == "tables/ad-hosts" &&
                    "the table must be an object" in it.message
            }
        )
        assertFalse(result.tables.containsKey("ad-hosts"))
        assertTrue(BotChecks.fromTables(result.tables).title.isNotEmpty())
    }

    @Test
    fun `a tampered byte rejects the whole bundle`() {
        val bytes = bundleBytes(testBundle)
        val signature = testSign(bytes)
        val damaged = bytes.copyOf()
        val index = damaged.size / 2
        damaged[index] = (damaged[index].toInt() xor 1).toByte()

        val rejected = rejected(testReader().read(damaged, signature))
        assertTrue(rejected.reason, "signature" in rejected.reason)
    }

    @Test
    fun `an unknown key rejects the whole bundle`() {
        val bytes = bundleBytes(testBundle)
        val rejected = rejected(
            testReader(keys = mapOf("other-key" to testPublicKey))
                .read(bytes, testSign(bytes))
        )
        assertTrue(rejected.reason, "not pinned" in rejected.reason)
    }

    @Test
    fun `a bad envelope rejects the whole bundle`() {
        val format = bundleTree(testBundle).testWith("format", testNumber(2))
        val rejectedFormat = rejected(testRead(format.toString().toByteArray()))
        assertTrue(rejectedFormat.reason, "format must be 1" in rejectedFormat.reason)

        val unknown = bundleTree(testBundle).testWith("unexpected", testText("no"))
        val rejectedUnknown = rejected(testRead(unknown.toString().toByteArray()))
        assertTrue(rejectedUnknown.reason, "bundle schema" in rejectedUnknown.reason)
    }

    @Test
    fun `the size limit is checked before the signature`() {
        val oversized = ByteArray(BundleRules.MAX_BYTES + 1)
        val rejected = rejected(testReader().read(oversized, ByteArray(0)))
        assertTrue(rejected.reason, "larger than 2 MB" in rejected.reason)
    }

    @Test
    fun `a paused pipeline comes back with its reason and revision`() {
        val bundle = testBundleOf(listOf("ada/si"))
        val paused = bundle.copy(
            pipelines = bundle.pipelines.map {
                it.copy(state = PipelineState.PAUSED, reason = "Site is down")
            }
        )

        val result = accepted(testRead(bundleBytes(paused)))
        val pipeline = result.paused.single()
        assertEquals("ada/si", pipeline.id)
        assertEquals("Site is down", pipeline.reason)
        assertNotNull(pipeline.revision)
        assertTrue(result.usable.isEmpty())
    }

    private fun twoPipelines(): JsonObject = bundleTree(testBundleOf(listOf("ada/si", "bbc/en")))

    private fun assertTableRefused(tree: JsonObject, message: String) {
        val result = accepted(testRead(tree.toString().toByteArray()))
        assertEquals(setOf("bbc/en"), result.usable.map { it.id }.toSet())
        val refused = result.unsupported.single()
        assertEquals("ada/si", refused.id)
        assertTrue(
            refused.problems.toString(),
            refused.problems.any { message in it.message && "word table si" in it.message }
        )
        assertTrue(
            result.refused.toString(),
            result.refused.any { it.pipeline == "ada/si" && message in it.message }
        )
    }

    private fun accepted(result: BundleRead): BundleRead.Accepted {
        assertTrue(result.toString(), result is BundleRead.Accepted)
        return result as BundleRead.Accepted
    }

    private fun rejected(result: BundleRead): BundleRead.Rejected {
        assertTrue(result.toString(), result is BundleRead.Rejected)
        return result as BundleRead.Rejected
    }

    private companion object {
        const val TIMING_TRIES = 3
    }
}
