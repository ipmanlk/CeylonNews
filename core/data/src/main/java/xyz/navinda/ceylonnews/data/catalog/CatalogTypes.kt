package xyz.navinda.ceylonnews.data.catalog

import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.ingest.recipe.OutputVersion
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision

/** Whether a pipeline is fetched now, is paused by the bundle, or waits for an app update. */
enum class CatalogStatus {
    ACTIVE,
    PAUSED,
    NEEDS_UPDATE
}

/** One pipeline with the recipe this device runs for it. */
data class CatalogPipeline(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val homepage: String?,
    val language: String,
    val status: CatalogStatus,
    val revision: RecipeRevision?,
    /** The bundle that supplies this recipe now; null when no recipe is available. */
    val supplyVersion: Int?,
    /** The bundle of the last recipe that worked here, kept as the fallback. */
    val goodVersion: Int?,
    /** The pause reason, or why no recipe is available. */
    val detail: String?,
    /** The pipeline's recipe generation; work captures it and checks it before saving. */
    val generation: Long = 0,
    /** Older history pages a recipe-change recheck still owes the next refresh. */
    val recheckPages: Int = 0
) {
    /** The recipe the refresh service runs, or null when it has none. */
    val recipe: Recipe? get() = revision?.recipe

    /** The part hashes the recipe change handler compares. */
    val hashes: RecipeHashes? get() = revision?.hashes

    /** Whether a refresh may fetch this pipeline. */
    val fetches: Boolean get() = status == CatalogStatus.ACTIVE && revision != null
}

/** One publisher, with every language the catalog covers for it. */
data class CatalogSource(
    val id: String,
    val name: String,
    val homepage: String?,
    val languages: List<String>
)

/** The whole catalog: the bundle in use and the recipe chosen for each pipeline. */
data class CatalogState(
    val version: Int,
    val packagedVersion: Int?,
    val downloadedVersion: Int?,
    /** The highest bundle version this device has activated. */
    val highestSeen: Int,
    val policy: BundlePolicy,
    val updateUrls: List<String>,
    val pipelines: List<CatalogPipeline>,
    val recommended: RecommendedSources = RecommendedSources.None
) {
    /** One entry per publisher, ordered by name. */
    val sources: List<CatalogSource> = pipelines
        .filter { it.sourceId.isNotBlank() }
        .groupBy { it.sourceId }
        .map { (id, group) ->
            CatalogSource(
                id = id,
                name = group.first().sourceName,
                homepage = group.first().homepage,
                languages = group.map { it.language }.distinct().sorted()
            )
        }
        .sortedBy { it.name.lowercase() }

    /** The languages the catalog covers. */
    val languages: List<String> = pipelines.map { it.language }.distinct().sorted()

    /** Every pipeline in one language, including the ones waiting for an app update. */
    fun pipelinesIn(language: String): List<CatalogPipeline> =
        pipelines.filter { it.language == language }

    /** Every publisher that has a pipeline in one language. */
    fun sourcesIn(language: String): List<CatalogSource> =
        sources.filter { language in it.languages }

    fun pipeline(id: String): CatalogPipeline? = pipelines.firstOrNull { it.id == id }
}

/** The exact bundle bytes and the detached signature that travels with them. */
class SignedBundle(val bytes: ByteArray, val signature: ByteArray)

/** The bundle shipped in the app. A package that cannot be read falls back to the stored one. */
fun interface PackagedBundle {
    fun read(): SignedBundle?

    companion object {
        /** A store without a packaged bundle, used by tests and by development builds. */
        val None: PackagedBundle = PackagedBundle { null }
    }
}

/** Why a bundle could not be installed. */
sealed interface CatalogInstallFailure {
    /** The signature, envelope or whole bundle was refused. */
    data class InvalidBundle(val detail: String) : CatalogInstallFailure

    /** The verified bundle could not be written to local storage. */
    data class Storage(val detail: String?) : CatalogInstallFailure

    /** The stored bundle could not be activated. */
    data class Activation(val detail: String?) : CatalogInstallFailure
}

/** What installing an offered bundle did. */
sealed interface CatalogInstall {
    /** A verified, newer bundle is stored and in use now. */
    data class Activated(val version: Int) : CatalogInstall

    /** The bundle is not newer than a version this device has already seen. */
    data class Skipped(val version: Int, val highestSeen: Int) : CatalogInstall

    /** The bundle was refused for a typed reason. */
    data class Refused(val reason: CatalogInstallFailure) : CatalogInstall
}

/** A human-readable note for a refused install. */
internal fun CatalogInstallFailure.describe(): String = when (this) {
    is CatalogInstallFailure.InvalidBundle -> detail

    is CatalogInstallFailure.Storage ->
        "the bundle could not be stored" + detail?.let { ": $it" }.orEmpty()

    is CatalogInstallFailure.Activation ->
        "the bundle could not be activated" + detail?.let { ": $it" }.orEmpty()
}

/** Three recipe failures in a row without a success undo the recipe once. */
internal const val UNDO_FAILURES = 3

/** How long one activation may spend cleaning stored cards before leaving the rest dirty. */
internal const val CARD_CLEANING_BUDGET_MILLIS = 1_000L

/**
 * The recipe part hashes stored after the last activation that applied a recipe. A null
 * part was never applied on this device, so it says nothing about a change. The card and
 * article parts also carry the app's own output version, so an app update that changes
 * cleaning makes them differ even when the bundle did not change.
 */
data class AppliedHashes(
    val card: String?,
    val latest: String?,
    val history: String?,
    val article: String?
) {
    /** Whether any known part differs from [hashes]. */
    fun differsFrom(hashes: AppliedHashes): Boolean =
        (card != null && card != hashes.card) ||
            (latest != null && latest != hashes.latest) ||
            (history != null && history != hashes.history) ||
            (article != null && article != hashes.article)

    companion object {
        /** The stored form of a bundle's hashes for the app's [outputVersion]. */
        fun of(
            hashes: RecipeHashes,
            outputVersion: Int = OutputVersion.CURRENT
        ): AppliedHashes = AppliedHashes(
            card = withOutputVersion(hashes.card, outputVersion),
            latest = hashes.latest,
            history = hashes.history,
            article = withOutputVersion(hashes.article, outputVersion)
        )

        private fun withOutputVersion(hash: String, outputVersion: Int): String =
            "$hash#$outputVersion"
    }
}

/**
 * The recipe change for one pipeline when a newer bundle activated. The previous hashes
 * are what this device last applied, so a change is still noticed after an app update
 * removes the bundle that supplied them. The applier runs inside the activation
 * transaction, so its work commits or rolls back together with the new bundle.
 */
data class RecipeChange(
    val pipelineId: String,
    val previous: AppliedHashes,
    /** The recipe the stored hashes belonged to, or null when its bundle is gone. */
    val previousRecipe: Recipe?,
    val current: RecipeRevision,
    val previousBundle: Int,
    val bundleVersion: Int,
    val outputVersion: Int = OutputVersion.CURRENT
) {
    /** The hashes of the recipe that now applies, in the form stored for this app. */
    val applied: AppliedHashes get() = AppliedHashes.of(current.hashes, outputVersion)

    val cardChanged: Boolean get() = previous.card != null && previous.card != applied.card

    val latestChanged: Boolean
        get() = previous.latest != null && previous.latest != applied.latest

    val historyChanged: Boolean
        get() = previous.history != null && previous.history != applied.history

    val articleChanged: Boolean
        get() = previous.article != null && previous.article != applied.article
}

/** Reacts to a changed recipe while the bundle activation transaction is open. */
interface RecipeChangeApplier {
    suspend fun apply(change: RecipeChange)

    companion object {
        /** Applies nothing; recipe changes are handled by their own worker. */
        val None: RecipeChangeApplier = object : RecipeChangeApplier {
            override suspend fun apply(change: RecipeChange) = Unit
        }
    }
}

/** Moves the user's chosen sources when a pipeline is renamed or removed. */
interface SourceSelectionMover {
    /**
     * The selection is kept per language and holds source ids, so [fromPipeline] and
     * [toPipeline] name the source before the slash and the language after it.
     */
    suspend fun renamed(fromPipeline: String, toPipeline: String)

    suspend fun removed(pipeline: String)

    companion object {
        /** Keeps the selection as it is; a store without settings uses this. */
        val None: SourceSelectionMover = object : SourceSelectionMover {
            override suspend fun renamed(fromPipeline: String, toPipeline: String) = Unit

            override suspend fun removed(pipeline: String) = Unit
        }
    }
}

/** The policy a catalog uses when neither the packaged nor the downloaded bundle can be read. */
internal val NoBundlePolicy = BundlePolicy(
    minRefreshMinutes = 30,
    prefetch = false,
    historyPerDay = 0
)
