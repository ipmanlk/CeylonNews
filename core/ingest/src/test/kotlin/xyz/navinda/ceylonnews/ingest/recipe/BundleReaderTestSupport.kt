package xyz.navinda.ceylonnews.ingest.recipe

import java.io.FileNotFoundException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider

/** A throwaway signing key and a real finished-recipe bundle that every test can reuse. */
private val testProvider = BouncyCastleProvider()

private val testKeyPair: KeyPair = KeyPairGenerator.getInstance("MLDSA", testProvider).apply {
    initialize(MLDSAParameterSpec.ml_dsa_65)
}.generateKeyPair()

internal const val TEST_KEY_ID = "test-bundle-key"
internal const val TEST_ALGORITHM = "ML-DSA-65"

internal val testPublicKey: String =
    Base64.getEncoder().encodeToString(testKeyPair.public.encoded)

internal val testBundle: Bundle by lazy {
    testBundleOf(testPipelineIds())
}

internal fun testPipelineIds(): List<String> = testResource("/recipes/index.txt")
    .lineSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .toList()

internal fun testBundleOf(
    ids: List<String>,
    retired: List<RetiredSource> = emptyList()
): Bundle {
    val pipelines = ids.map { id ->
        val language = id.substringAfter('/')
        val sourceId = id.substringBefore('/')
        val recipe = RecipeJson.format.decodeFromString(
            Recipe.serializer(),
            testResource("/recipes/${id.replace('/', '-')}.json")
        )
        PipelineEntry(
            id = id,
            source = SourceInfo(sourceId, sourceId, "https://example.lk"),
            language = language,
            state = PipelineState.ACTIVE,
            recipes = listOf(
                RecipeRevision(
                    minEngine = EngineLevel.CURRENT,
                    hashes = RecipeHashes("card", "latest", "history", "article"),
                    recipe = recipe
                )
            )
        )
    }
    val words = ids.map { it.substringAfter('/') }.toSet().associate { language ->
        language to (
            RecipeJson.format.parseToJsonElement(
                testResource("/words/$language.json")
            ) as JsonObject
            )
    }
    val special = mapOf(
        BundleTables.BOT_CHECKS to (
            RecipeJson.format.parseToJsonElement(testResource("/tables/bot-checks.json"))
                as JsonObject
            ),
        BundleTables.AD_HOSTS to JsonObject(
            mapOf(
                "hosts" to RecipeJson.format.parseToJsonElement(
                    testResource("/tables/ad-hosts.json")
                )
            )
        )
    )
    val tables = words + special
    return Bundle(
        format = 1,
        version = 1,
        publishedAt = "2026-12-25T06:00:00Z",
        keyId = TEST_KEY_ID,
        updateUrls = listOf("https://example.lk/recipes/v1"),
        policy = BundlePolicy(minRefreshMinutes = 30, prefetch = true, historyPerDay = 60),
        tables = tables,
        pipelines = pipelines,
        retired = retired
    )
}

internal fun bundleBytes(bundle: Bundle): ByteArray =
    RecipeJson.format.encodeToString(Bundle.serializer(), bundle).toByteArray(Charsets.UTF_8)

internal fun bundleTree(bundle: Bundle): JsonObject =
    RecipeJson.format.parseToJsonElement(bundleBytes(bundle).toString(Charsets.UTF_8)).jsonObject

internal fun testSign(bytes: ByteArray): ByteArray {
    val signer = Signature.getInstance(TEST_ALGORITHM, testProvider)
    signer.initSign(testKeyPair.private)
    signer.update(bytes)
    val encoded = Base64.getEncoder().encodeToString(signer.sign())
    return "$TEST_ALGORITHM\n$TEST_KEY_ID\n$encoded\n".toByteArray(Charsets.US_ASCII)
}

internal fun testReader(
    keys: Map<String, String> = mapOf(TEST_KEY_ID to testPublicKey),
    engineLevel: Int = EngineLevel.CURRENT
): BundleReader = BundleReader(keys, engineLevel)

internal fun testRead(bytes: ByteArray, engineLevel: Int = EngineLevel.CURRENT): BundleRead =
    testReader(engineLevel = engineLevel).read(bytes, testSign(bytes))

internal fun testText(text: String): JsonPrimitive = JsonPrimitive(text)

internal fun testNumber(value: Int): JsonPrimitive = JsonPrimitive(value)

internal fun JsonElement.testWith(path: String, value: JsonElement): JsonElement {
    val slash = path.indexOf('/')
    val head = if (slash < 0) path else path.substring(0, slash)
    val rest = if (slash < 0) null else path.substring(slash + 1)
    return when (this) {
        is JsonObject -> {
            val updated = if (rest == null) {
                value
            } else {
                (this[head] ?: JsonObject(emptyMap())).testWith(rest, value)
            }
            JsonObject(toMutableMap().apply { put(head, updated) })
        }

        is JsonArray -> {
            val index = head.toIntOrNull() ?: return this
            val current = getOrNull(index) ?: JsonObject(emptyMap())
            val updated = if (rest == null) value else current.testWith(rest, value)
            JsonArray(
                toMutableList().apply {
                    if (index < size) set(index, updated) else add(updated)
                }
            )
        }

        else -> this
    }
}

internal fun JsonObject.testWith(path: String, value: JsonElement): JsonObject =
    (this as JsonElement).testWith(path, value) as JsonObject

internal fun JsonObject.testWithout(path: String): JsonObject =
    ((this as JsonElement).testWithout(path) as? JsonObject) ?: this

internal fun JsonElement.testWithout(path: String): JsonElement {
    val slash = path.indexOf('/')
    val head = if (slash < 0) path else path.substring(0, slash)
    val rest = if (slash < 0) null else path.substring(slash + 1)
    return when (this) {
        is JsonObject -> {
            if (rest == null) {
                JsonObject(toMutableMap().apply { remove(head) })
            } else {
                val child = this[head] ?: return this
                JsonObject(toMutableMap().apply { put(head, child.testWithout(rest)) })
            }
        }

        is JsonArray -> {
            val index = head.toIntOrNull()
            val updated = rest?.let { getOrNull(index ?: return this)?.testWithout(it) }
            JsonArray(
                toMutableList().apply {
                    if (index != null && index in indices && updated != null) set(index, updated)
                }
            )
        }

        else -> this
    }
}

internal fun testResource(name: String): String {
    val stream = object {}.javaClass.getResourceAsStream(name)
        ?: throw FileNotFoundException("Missing test resource $name")
    return stream.use { it.readBytes().toString(Charsets.UTF_8) }
}
