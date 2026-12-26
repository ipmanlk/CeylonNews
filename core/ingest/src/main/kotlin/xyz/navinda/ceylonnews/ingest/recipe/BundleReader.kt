package xyz.navinda.ceylonnews.ingest.recipe

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

/**
 * Reads a signed bundle into the pipelines the app can use, refusing only the
 * pipelines that break. It does no I/O and no rendering, so a caller may run it on a
 * background dispatcher; it never throws and reports refusals for diagnostics.
 */
class BundleReader(
    private val trustedKeys: Map<String, String> = SourceBundleSignature.productionKeys,
    private val engineLevel: Int = EngineLevel.CURRENT
) {
    fun read(bundleBytes: ByteArray, signatureBytes: ByteArray): BundleRead = try {
        readChecked(bundleBytes, signatureBytes)
    } catch (error: Exception) {
        BundleRead.Rejected(
            listOf(problem("", "the bundle could not be read: ${reason(error)}"))
        )
    }

    private fun readChecked(bundleBytes: ByteArray, signatureBytes: ByteArray): BundleRead {
        if (bundleBytes.size > BundleRules.MAX_BYTES) {
            return BundleRead.Rejected(listOf(problem("", "the bundle is larger than 2 MB")))
        }
        val signature = BundleSignatureCheck.verify(bundleBytes, signatureBytes, trustedKeys)
        if (signature is SignatureCheck.Invalid) {
            return BundleRead.Rejected(listOf(problem("signature", signature.reason)))
        }
        val keyId = (signature as SignatureCheck.Valid).keyId
        val document = try {
            decodeDocument(bundleBytes)
        } catch (error: Exception) {
            return BundleRead.Rejected(
                listOf(problem("", "does not fit the bundle schema: ${reason(error)}"))
            )
        }
        return readDocument(document, keyId, bundleBytes.size)
    }

    private fun readDocument(document: RawBundle, signingKey: String, sizeBytes: Int): BundleRead {
        val pipelineIds = document.pipelines.map { it.pipelineId() }
        val envelope = BundleEnvelope(
            format = document.format,
            version = document.version,
            publishedAt = document.publishedAt,
            keyId = document.keyId,
            updateUrls = document.updateUrls,
            policy = document.policy,
            tables = document.tables,
            pipelineIds = pipelineIds,
            retired = document.retired
        )
        val envelopeProblems = BundleRules.envelopeProblems(envelope, sizeBytes).toMutableList()
        envelopeProblems += BundleRules.retiredProblems(document.retired)
        if (document.keyId != signingKey) {
            envelopeProblems += problem("key_id", "the bundle key_id is not the signing key")
        }
        if (envelopeProblems.isNotEmpty()) {
            return BundleRead.Rejected(envelopeProblems)
        }

        val duplicates = BundleRules.duplicatePipelineProblems(pipelineIds)
        val tableProblems = BundleRules.tableProblems(document.tables)
        val pipelines = mutableListOf<LoadedPipeline>()
        val refused = BundleRules.sharedTableProblems(document.tables).toMutableList()
        document.pipelines.forEachIndexed { index, element ->
            val pipeline =
                readPipeline(document, index, element, duplicates, tableProblems, refused)
            pipelines += pipeline
        }
        return BundleRead.Accepted(
            keyId = signingKey,
            envelope = envelope,
            tables = document.tables.mapNotNull { (name, value) ->
                (value as? JsonObject)?.let { name to it }
            }.toMap(),
            pipelines = pipelines,
            retired = document.retired,
            refused = refused
        )
    }

    private fun readPipeline(
        document: RawBundle,
        index: Int,
        element: JsonElement,
        duplicates: Map<Int, RecipeProblem>,
        tableProblems: Map<String, List<RecipeProblem>>,
        refused: MutableList<RecipeProblem>
    ): LoadedPipeline {
        val path = "pipelines[$index]"
        val raw = element as? JsonObject
        if (raw == null) {
            val value = problem(path, "a pipeline must be an object")
            refused += value
            return LoadedPipeline.Unsupported("", null, null, listOf(value))
        }
        val header = try {
            RecipeJson.format.decodeFromJsonElement(RawPipeline.serializer(), raw)
        } catch (error: Exception) {
            val value = RecipeProblem(
                raw.pipelineId(),
                path,
                "does not fit the pipeline schema: ${reason(error)}"
            )
            refused += value
            return LoadedPipeline.Unsupported(
                raw.pipelineId(),
                null,
                raw.text("language"),
                listOf(value)
            )
        }

        val metadata = BundleRules.pipelineProblems(
            index = index,
            id = header.id,
            sourceId = header.source.id,
            language = header.language,
            state = header.state,
            reason = header.reason,
            revisionCount = header.recipes.size
        ).toMutableList()
        duplicates[index]?.let(metadata::add)
        if (metadata.isNotEmpty()) {
            refused += metadata
            return LoadedPipeline.Unsupported(header.id, header.source, header.language, metadata)
        }

        val revisionProblems = mutableListOf<RecipeProblem>()
        var previous = Int.MAX_VALUE
        var chosen: RecipeRevision? = null
        for ((revisionIndex, revisionElement) in header.recipes.withIndex()) {
            val revisionPath = "$path.recipes[$revisionIndex]"
            val level = revisionElement.minEngine()
            if (level != null && level > engineLevel) {
                revisionProblems += RecipeProblem(
                    header.id,
                    "$revisionPath.min_engine",
                    "needs engine level $level; this app has $engineLevel"
                )
                previous = level
                continue
            }
            val revision = try {
                RecipeJson.format.decodeFromJsonElement(
                    RecipeRevision.serializer(),
                    revisionElement
                )
            } catch (error: Exception) {
                revisionProblems += RecipeProblem(
                    header.id,
                    revisionPath,
                    "does not fit the revision schema: ${reason(error)}"
                )
                if (level != null) previous = level
                continue
            }
            val problems = BundleRules.revisionProblems(
                pipeline = header.id,
                path = revisionPath,
                previousMinEngine = previous,
                revision = revision,
                tables = document.tables,
                context = BundleRules.contextFor(document.tables, revision.recipe.words)
            ) + BundleRules.tableProblemsFor(
                pipeline = header.id,
                path = revisionPath,
                words = revision.recipe.words,
                tableProblems = tableProblems
            )
            previous = revision.minEngine
            if (problems.isNotEmpty()) {
                revisionProblems += problems
                continue
            }
            chosen = revision
            break
        }

        refused += revisionProblems
        return when {
            isPaused(header) -> LoadedPipeline.Paused(
                header.id,
                header.source,
                header.language,
                header.reason.orEmpty(),
                chosen
            )

            chosen != null -> LoadedPipeline.Usable(
                header.id,
                header.source,
                header.language,
                chosen
            )

            else -> LoadedPipeline.Unsupported(
                header.id,
                header.source,
                header.language,
                revisionProblems.ifEmpty {
                    listOf(RecipeProblem(header.id, "$path.recipes", "no revision is usable"))
                }
            )
        }
    }

    private fun decodeDocument(bytes: ByteArray): RawBundle {
        val text = strictUtf8(bytes)
            ?: throw IllegalArgumentException("the bundle is not valid UTF-8 text")
        return RecipeJson.format.decodeFromString(RawBundle.serializer(), text)
    }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (error: CharacterCodingException) {
        null
    }

    private fun isPaused(header: RawPipeline): Boolean = header.state == PipelineState.PAUSED

    private fun problem(path: String, message: String): RecipeProblem =
        RecipeProblem("bundle", path, message)

    private fun reason(error: Exception): String =
        error.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: "the decoder gave no reason"

    private fun JsonElement.pipelineId(): String {
        val value = (this as? JsonObject)?.get("id") as? JsonPrimitive
        return value?.contentOrNull.orEmpty()
    }

    private fun JsonElement.minEngine(): Int? {
        val value = (this as? JsonObject)?.get("min_engine") as? JsonPrimitive
        return value?.intOrNull
    }

    private fun JsonObject.text(name: String): String? =
        (get(name) as? JsonPrimitive)?.contentOrNull
}

/** The envelope with its pipelines still raw, so each one can be decoded on its own. */
@Serializable
private data class RawBundle(
    val format: Int,
    val version: Int,
    @SerialName("published_at")
    val publishedAt: String,
    @SerialName("key_id")
    val keyId: String,
    @SerialName("update_urls")
    val updateUrls: List<String>? = null,
    val policy: BundlePolicy,
    val tables: Map<String, JsonElement>,
    val pipelines: List<JsonElement>,
    val retired: List<RetiredSource> = emptyList()
)

/** One pipeline with its revisions still raw, so a bad revision can be skipped. */
@Serializable
private data class RawPipeline(
    val id: String,
    val source: SourceInfo,
    val language: String,
    val state: PipelineState,
    val reason: String? = null,
    val recipes: List<JsonElement>
)
