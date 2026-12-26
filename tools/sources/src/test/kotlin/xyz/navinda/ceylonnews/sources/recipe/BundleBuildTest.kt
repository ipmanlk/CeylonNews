package xyz.navinda.ceylonnews.sources.recipe

import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.sources.BundleBuild
import xyz.navinda.ceylonnews.sources.BundleValidation
import xyz.navinda.ceylonnews.sources.SourcesTool

class BundleBuildTest {
    private val json = Json { prettyPrint = true }
    private val keyId = "test-ml-dsa-1"
    private val publishedAt = "2020-01-01T00:00:00Z"
    private val sources: File by lazy {
        File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
    }

    @Test
    fun `the same input gives identical bytes and one table per language`() {
        val directory = copySources()
        val first = build(directory)
        val second = build(directory)
        assertEquals(first.text, second.text)
        assertTrue(first.text.trim().lines().size == 1)
        assertEquals(56, first.bundle.pipelines.size)
        assertEquals(5, first.bundle.tables.size)
        assertTrue(
            first.bundle.pipelines.all {
                it.recipes.all { recipe -> recipe.minEngine == 1 }
            }
        )
    }

    @Test
    fun `shared tables are bundled without notes and ad hosts are wrapped`() {
        val built = build(copySources()).bundle
        val bot = built.tables.getValue("bot-checks")
        assertEquals(setOf("title", "text", "script"), bot.keys)
        assertTrue((bot.getValue("title") as JsonArray).isNotEmpty())
        val adHosts = built.tables.getValue("ad-hosts")
        assertEquals(setOf("hosts"), adHosts.keys)
        val hosts = (adHosts.getValue("hosts") as JsonArray)
            .map { (it as JsonPrimitive).content }
        assertTrue(hosts.contains("doubleclick.net"))
        assertTrue(
            built.tables.any { (key, value) ->
                key.startsWith("words-en-") && value.containsKey("phrases")
            }
        )
    }

    @Test
    fun `a bad bot check table names its file and pattern`() {
        val directory = copySources()
        editJson(directory.resolve("shared/bot-checks.json")) { table ->
            JsonObject(table + ("title" to JsonArray(listOf(JsonPrimitive("(")))))
        }
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        val message = error.message.orEmpty()
        assertTrue(message, message.contains("shared/bot-checks.json"))
        assertTrue(message, message.contains("title[0]"))
        assertTrue(message, message.contains("does not compile"))
    }

    @Test
    fun `a bad ad host table names its file and host`() {
        val directory = copySources()
        directory.resolve("shared/ad-hosts.json").writeText("""["Bad Host"]""" + "\n")
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        val message = error.message.orEmpty()
        assertTrue(message, message.contains("shared/ad-hosts.json"))
        assertTrue(message, message.contains("is not a host name"))
    }

    @Test
    fun `a missing shared table names the file`() {
        val directory = copySources()
        directory.resolve("shared/bot-checks.json").delete()
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        assertTrue(
            error.message.orEmpty(),
            error.message.orEmpty().contains("shared table not found: shared/bot-checks.json")
        )
    }

    @Test
    fun `changing every_minutes changes no hash`() {
        val directory = copySources()
        val baseline = hashes(directory)
        editJson(directory.resolve("shared/defaults.json")) { defaults ->
            JsonObject(
                defaults + ("latest" to JsonObject(mapOf("every_minutes" to JsonPrimitive(120))))
            )
        }
        assertEquals(baseline, hashes(directory))
    }

    @Test
    fun `changing a Sinhala word table changes only Sinhala pipelines`() {
        val directory = copySources()
        val baseline = hashes(directory)
        editJson(directory.resolve("shared/words/si.json")) { words ->
            val months = (words["months"] as JsonArray).toMutableList()
            val january = (months[0] as JsonArray).toMutableList()
            january += JsonPrimitive("ජනවාරි-අලුත්")
            months[0] = JsonArray(january)
            JsonObject(words + ("months" to JsonArray(months)))
        }
        val changed = hashes(directory)
        assertEquals(baseline.keys, changed.keys)
        for (id in baseline.keys) {
            val before = baseline.getValue(id)
            val after = changed.getValue(id)
            if (id.substringAfter('/') == "si") {
                assertEquals(before.card, after.card)
                assertNotEquals(before.latest, after.latest)
                assertNotEquals(before.history, after.history)
                assertNotEquals(before.article, after.article)
            } else {
                assertEquals(before, after)
            }
        }
    }

    @Test
    fun `changing a body rule changes only the article hash`() {
        val directory = copySources()
        val baseline = hashes(directory)
        editJson(directory.resolve("shared/defaults.json")) { defaults ->
            val article = defaults["article"] as JsonObject
            val body = JsonArray(
                listOf(JsonObject(mapOf("css" to JsonPrimitive("div.story-body"))))
            )
            JsonObject(defaults + ("article" to JsonObject(article + ("body" to body))))
        }
        val changed = hashes(directory)
        for (id in baseline.keys) {
            val before = baseline.getValue(id)
            val after = changed.getValue(id)
            assertEquals(before.card, after.card)
            assertEquals(before.latest, after.latest)
            assertEquals(before.history, after.history)
            assertNotEquals(before.article, after.article)
        }
    }

    @Test
    fun `a request body key named limit still changes the history hash`() {
        val built = build(copySources()).bundle
        val pipeline = built.pipelines.first { it.id == "aruna/si" }
        val table = built.tables.getValue(pipeline.recipes.first().recipe.words)
        val recipe = RecipeJson.format.encodeToJsonElement(
            Recipe.serializer(),
            pipeline.recipes.first().recipe
        ) as JsonObject
        val baseline = BundleHashes.of(recipe, table, 1)
        val changed = mutate(
            recipe,
            listOf("history", "fetch", "body", "json", "structuredQuery", "limit"),
            JsonPrimitive(13)
        ) as JsonObject
        val after = BundleHashes.of(changed, table, 1)
        assertEquals(baseline.card, after.card)
        assertEquals(baseline.article, after.article)
        assertNotEquals(baseline.history, after.history)
        assertNotEquals(baseline.latest, after.latest)
    }

    @Test
    fun `a higher output version changes only card and article`() {
        val directory = copySources()
        val built = build(directory).bundle
        val pipeline = built.pipelines.first()
        val table = built.tables.getValue(pipeline.recipes.first().recipe.words)
        val recipe = RecipeJson.format.encodeToJsonElement(
            Recipe.serializer(),
            pipeline.recipes.first().recipe
        ) as JsonObject
        val first = BundleHashes.of(recipe, table, 1)
        val second = BundleHashes.of(recipe, table, 2)
        assertEquals(first.latest, second.latest)
        assertEquals(first.history, second.history)
        assertNotEquals(first.card, second.card)
        assertNotEquals(first.article, second.article)
    }

    @Test
    fun `a word table with eleven months names its file`() {
        val directory = copySources()
        editJson(directory.resolve("shared/words/si.json")) { words ->
            val months = (words["months"] as JsonArray).toMutableList()
            JsonObject(words + ("months" to JsonArray(months.dropLast(1))))
        }
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        val message = error.message.orEmpty()
        assertTrue(message, message.contains("shared/words/si.json"))
        assertTrue(message, message.contains("12"))
    }

    @Test
    fun `an older entry that needs the same level fails`() {
        val directory = copySources()
        editJson(directory.resolve("publishers/hiru-news.json")) { publisher ->
            val pipelines = publisher["pipelines"] as JsonObject
            val english = pipelines["en"] as JsonObject
            val older = JsonArray(
                listOf(
                    JsonObject(
                        mapOf(
                            "latest" to JsonObject(
                                mapOf(
                                    "\$unset" to JsonPrimitive(true),
                                    "same_as" to JsonPrimitive("history")
                                )
                            )
                        )
                    )
                )
            )
            val olderPipelines = JsonObject(
                pipelines + ("en" to JsonObject(english + ("older" to older)))
            )
            JsonObject(publisher + ("pipelines" to olderPipelines))
        }
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        assertTrue(error.message.orEmpty().contains("older[0]"))
        assertTrue(error.message.orEmpty().contains("engine level"))
    }

    @Test
    fun `a recipe with two mistakes lists both and names its authoring file`() {
        val directory = copySources()
        editJson(directory.resolve("publishers/hiru-news.json")) { publisher ->
            val pipelines = publisher["pipelines"] as JsonObject
            val english = pipelines["en"] as JsonObject
            val article = JsonObject(
                mapOf(
                    "body" to JsonArray(
                        listOf(JsonObject(mapOf("css" to JsonPrimitive("div["))))
                    )
                )
            )
            val card = JsonObject(
                mapOf(
                    "title" to JsonArray(
                        listOf(JsonObject(mapOf("cut" to JsonPrimitive("("))))
                    )
                )
            )
            val broken = JsonObject(english + ("article" to article) + ("card" to card))
            JsonObject(publisher + ("pipelines" to JsonObject(pipelines + ("en" to broken))))
        }
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        val message = error.message.orEmpty()
        assertTrue(message, message.contains("jsoup cannot read"))
        assertTrue(message, message.contains("does not compile"))
        assertTrue(message, message.contains("publishers/hiru-news.json"))
    }

    @Test
    fun `an unknown field in a publisher file names that file`() {
        val directory = copySources()
        editJson(directory.resolve("publishers/hiru-news.json")) { publisher ->
            JsonObject(publisher + ("mystery" to JsonPrimitive(true)))
        }
        val error = assertThrows(AuthoringException::class.java) { build(directory) }
        val message = error.message.orEmpty()
        assertTrue(message, message.contains("publishers/hiru-news.json"))
        assertTrue(message, message.contains("mystery"))
    }

    @Test
    fun `the built bundle matches the bundle schema`() {
        val directory = copySources()
        val built = build(directory)
        val problems = BundleValidation(directory).bundleProblems(built.text)
        assertTrue(problems.toString(), problems.isEmpty())
    }

    @Test
    fun `a bundle envelope with the wrong format is refused`() {
        val directory = copySources()
        val built = build(directory)
        val bundle = Json.parseToJsonElement(built.text).jsonObject
        val text = json.encodeToString(
            JsonObject.serializer(),
            JsonObject(bundle + ("format" to JsonPrimitive(2)))
        )
        val problems = BundleValidation(directory).bundleProblems(text)
        assertTrue(problems.toString(), problems.any { "format must be 1" in it.message })
    }

    @Test
    fun `the built bundle signs with a throwaway key`() {
        val directory = copySources()
        val built = build(directory)
        val output = Files.createTempDirectory("bundle-signing-test").toFile()
        val bundleFile = output.resolve("bundle.json")
        bundleFile.writeText(built.text)
        val signatureFile = output.resolve("bundle.sig")
        val privateKeyFile = output.resolve("private-key.pem")
        val provider = BouncyCastleProvider()
        val keyPair = KeyPairGenerator.getInstance("MLDSA", provider).apply {
            initialize(MLDSAParameterSpec.ml_dsa_65)
        }.generateKeyPair()
        privateKeyFile.writeText(
            """
            -----BEGIN PRIVATE KEY-----
            ${Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(keyPair.private.encoded)}
            -----END PRIVATE KEY-----
            """.trimIndent()
        )
        SourcesTool.main(
            arrayOf(
                "sign",
                bundleFile.toString(),
                signatureFile.toString(),
                privateKeyFile.toString(),
                keyId
            )
        )
        val signature = signatureFile.readText().trim().split("\n")
        assertEquals("ML-DSA-65", signature[0].trim())
        assertEquals(keyId, signature[1].trim())
        val verifier = org.bouncycastle.crypto.signers.MLDSASigner().apply {
            init(
                false,
                org.bouncycastle.crypto.params.MLDSAPublicKeyParameters(
                    org.bouncycastle.crypto.params.MLDSAParameters.ml_dsa_65,
                    org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
                        .getInstance(keyPair.public.encoded)
                        .publicKeyData.bytes
                )
            )
            update(bundleFile.readBytes(), 0, bundleFile.readBytes().size)
        }
        assertTrue(
            verifier.verifySignature(Base64.getDecoder().decode(signature[2].trim()))
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(bundleFile.readBytes())
            .joinToString("") { "%02x".format(it) }
        assertTrue(output.resolve("signatures/$digest.sig").isFile)
    }

    private fun build(directory: File): BundleBuild.Built =
        BundleBuild(directory).build(1, keyId, publishedAt)

    private fun hashes(directory: File): Map<String, RecipeHashes> =
        build(directory).bundle.pipelines.associate { pipeline ->
            pipeline.id to pipeline.recipes.first().hashes
        }

    private fun editJson(file: File, edit: (JsonObject) -> JsonObject) {
        val value = Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject
        file.writeText(json.encodeToString(JsonObject.serializer(), edit(value)) + "\n")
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

    private fun copySources(): File {
        val target = Files.createTempDirectory("bundle-sources").toFile()
        sources.walkTopDown().forEach { file ->
            val relative = file.toRelativeString(sources)
            if (relative.startsWith("dist")) return@forEach
            val destination = File(target, relative)
            if (file.isDirectory) {
                destination.mkdirs()
            } else {
                destination.parentFile.mkdirs()
                file.copyTo(destination, overwrite = true)
            }
        }
        return target
    }
}
