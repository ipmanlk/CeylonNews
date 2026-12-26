package xyz.navinda.ceylonnews.data.catalog

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel
import xyz.navinda.ceylonnews.ingest.recipe.PipelineEntry
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision
import xyz.navinda.ceylonnews.ingest.recipe.RetiredSource
import xyz.navinda.ceylonnews.ingest.recipe.SourceInfo

/** A throwaway signing key for the catalog tests. */
internal object CatalogSigning {
    private val provider = BouncyCastleProvider()

    private val keyPair: KeyPair = KeyPairGenerator.getInstance("MLDSA", provider)
        .apply { initialize(MLDSAParameterSpec.ml_dsa_65) }
        .generateKeyPair()

    const val KEY_ID = "catalog-test-key"
    const val ALGORITHM = "ML-DSA-65"

    val publicKey: String = Base64.getEncoder().encodeToString(keyPair.public.encoded)

    fun reader(): BundleReader = BundleReader(mapOf(KEY_ID to publicKey))

    fun sign(bytes: ByteArray): ByteArray {
        val signer = Signature.getInstance(ALGORITHM, provider)
        signer.initSign(keyPair.private)
        signer.update(bytes)
        val encoded = Base64.getEncoder().encodeToString(signer.sign())
        return "$ALGORITHM\n$KEY_ID\n$encoded\n".toByteArray(Charsets.US_ASCII)
    }

    fun signed(bundle: Bundle): SignedBundle = signed(catalogBundleBytes(bundle))

    fun signed(bytes: ByteArray): SignedBundle = SignedBundle(bytes, sign(bytes))
}

internal fun catalogBundleBytes(bundle: Bundle): ByteArray =
    RecipeJson.format.encodeToString(Bundle.serializer(), bundle).toByteArray(Charsets.UTF_8)

internal fun catalogRecipe(): Recipe =
    RecipeJson.format.decodeFromString(Recipe.serializer(), RECIPE_JSON)

internal fun catalogHashes(
    card: String = "card-1",
    latest: String = "latest-1",
    history: String = "history-1",
    article: String = "article-1"
): RecipeHashes = RecipeHashes(card, latest, history, article)

internal fun catalogPipeline(
    id: String = "ada/en",
    name: String = id.substringBefore('/'),
    state: PipelineState = PipelineState.ACTIVE,
    reason: String? = null,
    hashes: RecipeHashes = catalogHashes(),
    minEngine: Int = EngineLevel.CURRENT,
    recipe: Recipe = catalogRecipe()
): PipelineEntry = PipelineEntry(
    id = id,
    source = SourceInfo(
        id.substringBefore('/'),
        name,
        "https://${id.substringBefore('/')}.example/"
    ),
    language = id.substringAfter('/'),
    state = state,
    reason = reason,
    recipes = listOf(RecipeRevision(minEngine, hashes, recipe))
)

internal fun catalogBundle(
    version: Int,
    pipelines: List<PipelineEntry>,
    retired: List<RetiredSource> = emptyList(),
    updateUrls: List<String> = listOf("https://example.lk/recipes/v$version"),
    historyPerDay: Int = 60
): Bundle = Bundle(
    format = 1,
    version = version,
    publishedAt = "2026-12-25T06:00:00Z",
    keyId = CatalogSigning.KEY_ID,
    updateUrls = updateUrls,
    policy = BundlePolicy(
        minRefreshMinutes = 30,
        prefetch = true,
        historyPerDay = historyPerDay
    ),
    tables = mapOf("words-en" to catalogWordTable()),
    pipelines = pipelines,
    retired = retired
)

/** A complete English word table, small enough for a bundle test. */
internal fun catalogWordTable(): JsonObject = RecipeJson.format
    .parseToJsonElement(WORDS_EN)
    .jsonObject

/** Counts how often the store read the packaged bundle. */
internal class CountingPackaged(private val bundle: SignedBundle?) : PackagedBundle {
    var reads = 0

    override fun read(): SignedBundle? {
        reads++
        return bundle
    }
}

/** Records the selection moves an activation asks for. */
internal class RecordingSelection : SourceSelectionMover {
    val renamed = mutableListOf<Pair<String, String>>()
    val removed = mutableListOf<String>()

    override suspend fun renamed(fromPipeline: String, toPipeline: String) {
        renamed += fromPipeline to toPipeline
    }

    override suspend fun removed(pipeline: String) {
        removed += pipeline
    }
}

/** Records the recipe changes applied inside the activation transaction. */
internal class RecordingChanges : RecipeChangeApplier {
    val applied = mutableListOf<RecipeChange>()

    override suspend fun apply(change: RecipeChange) {
        applied += change
    }
}

/** Records the change and then throws, so a test can make an activation fail. */
internal class FailingChanges : RecipeChangeApplier {
    val applied = mutableListOf<RecipeChange>()

    override suspend fun apply(change: RecipeChange) {
        applied += change
        throw IllegalStateException("the recipe change failed")
    }
}

/** Throws when an install reaches [target], so a test can stop it there. */
internal class KillAt(private val target: CatalogStep) : CatalogStepListener {
    override fun reached(step: CatalogStep) {
        if (step == target) throw CatalogStop()
    }
}

internal class CatalogStop : Error("a fatal stop")

private val RECIPE_JSON = """
    {
      "site": {"domains":["ada.example"],"timezone":"Asia/Colombo"},
      "dates": {"formats":[],"zones":{},"order":"dmy"},
      "words": "words-en",
      "browser": {},
      "latest": {
        "fetch": {"via":["http"],"url":"https://ada.example/news"},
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

private val WORDS_EN = """
    {
      "language": "en",
      "months": [
        ["January"], ["February"], ["March"], ["April"], ["May"], ["June"],
        ["July"], ["August"], ["September"], ["October"], ["November"], ["December"]
      ],
      "weekdays": [
        ["Monday"], ["Tuesday"], ["Wednesday"], ["Thursday"],
        ["Friday"], ["Saturday"], ["Sunday"]
      ],
      "am": ["am"],
      "pm": ["pm"],
      "now": ["now"],
      "today": ["today"],
      "yesterday": ["yesterday"],
      "one": ["one"],
      "units": {
        "second": ["second"],
        "minute": ["minute"],
        "hour": ["hour"],
        "day": ["day"],
        "week": ["week"],
        "month": ["month"],
        "year": ["year"]
      },
      "relative": ["{n} {unit} ago"],
      "date_labels": ["Published"],
      "sentence_ends": ["."],
      "phrases": {}
    }
"""
