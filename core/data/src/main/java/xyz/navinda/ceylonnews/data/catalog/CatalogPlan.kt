package xyz.navinda.ceylonnews.data.catalog

import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.RecipeStateEntity
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.LoadedPipeline
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision
import xyz.navinda.ceylonnews.ingest.recipe.RetiredSource

/** A bundle whose signature and envelope were accepted, kept in memory while it is used. */
internal class VerifiedBundle(val bytes: ByteArray, val read: BundleRead.Accepted) {
    /** The first entry for each id; a repeated id later in the bundle is ignored. */
    private val firstEntries: Map<String, LoadedPipeline> = buildMap {
        read.pipelines.forEach { pipeline ->
            if (pipeline.id.isNotBlank() && pipeline.id !in this) put(pipeline.id, pipeline)
        }
    }

    val version: Int = read.envelope.version

    val policy: BundlePolicy = read.envelope.policy

    val updateUrls: List<String> = read.envelope.updateUrls.orEmpty()

    val retired: List<RetiredSource> = read.retired

    /** The language word tables in this bundle. */
    val wordTables: CatalogWordTables by lazy { CatalogWordTables.from(read.tables) }

    fun pipeline(id: String): LoadedPipeline? = firstEntries[id]

    /** The usable revision of [id] in this bundle, or null when it has none. */
    fun revision(id: String): RecipeRevision? =
        (firstEntries[id] as? LoadedPipeline.Usable)?.revision
}

/** One pipeline that a rename moves this activation. */
internal data class PipelineRename(val from: String, val to: String)

/** One bundle and the downloaded version its activation should record. */
internal data class BundleChoice(val bundle: VerifiedBundle, val downloaded: Int?)

/** The state to publish when no bundle can be used, with every pipeline waiting for one. */
internal fun emptyCatalog(
    packagedVersion: Int?,
    pipelines: List<PipelineEntity>,
    highestSeen: Int
): CatalogState = CatalogState(
    version = 0,
    packagedVersion = packagedVersion,
    downloadedVersion = null,
    highestSeen = highestSeen,
    policy = NoBundlePolicy,
    updateUrls = emptyList(),
    pipelines = pipelines.map { row ->
        CatalogPipeline(
            id = row.id,
            sourceId = row.sourceId ?: row.id.substringBefore('/'),
            sourceName = row.sourceId ?: row.id.substringBefore('/'),
            homepage = null,
            language = row.language ?: row.id.substringAfter('/'),
            status = CatalogStatus.NEEDS_UPDATE,
            revision = null,
            supplyVersion = null,
            goodVersion = null,
            detail = "no bundle is available"
        )
    }
)

/** One pipeline as it should look after the bundle is activated. */
internal data class PlannedPipeline(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val homepage: String?,
    val language: String,
    val status: CatalogStatus,
    val revision: RecipeRevision?,
    /** The hashes to store for this app, or null when no recipe applies. */
    val appliedHashes: AppliedHashes?,
    val supplyVersion: Int?,
    val goodVersion: Int?,
    val detail: String?,
    val failures: Int,
    val undoneIn: Int?,
    val generation: Long,
    val recheckPages: Int
)

/** Everything one activation changes, worked out before the write transaction opens. */
internal data class CatalogPlan(
    val baseVersion: Int,
    val packagedVersion: Int?,
    val downloadedVersion: Int?,
    val highestSeen: Int,
    val policy: BundlePolicy,
    val updateUrls: List<String>,
    val pipelines: List<PlannedPipeline>,
    val renames: List<PipelineRename>,
    val removals: List<String>,
    val changes: List<RecipeChange>,
    val keepVersions: Set<Int>,
    val recommended: xyz.navinda.ceylonnews.data.settings.RecommendedSources =
        xyz.navinda.ceylonnews.data.settings.RecommendedSources.None
) {
    fun toState(): CatalogState = CatalogState(
        version = baseVersion,
        packagedVersion = packagedVersion,
        downloadedVersion = downloadedVersion,
        highestSeen = highestSeen,
        policy = policy,
        updateUrls = updateUrls,
        recommended = recommended,
        pipelines = pipelines.map { planned ->
            CatalogPipeline(
                id = planned.id,
                sourceId = planned.sourceId,
                sourceName = planned.sourceName,
                homepage = planned.homepage,
                language = planned.language,
                status = planned.status,
                revision = planned.revision,
                supplyVersion = planned.supplyVersion,
                goodVersion = planned.goodVersion,
                detail = planned.detail,
                generation = planned.generation,
                recheckPages = planned.recheckPages
            )
        }
    )
}

/** What the planner needs from the store: the bundles on disk and the rows it keeps. */
internal class CatalogPlanInput(
    val base: VerifiedBundle,
    val packaged: VerifiedBundle?,
    val bundle: (Int) -> VerifiedBundle?,
    val pipelines: List<PipelineEntity>,
    val recipeStates: List<RecipeStateEntity>,
    val highestSeen: Int?,
    val downloadedVersion: Int?,
    val outputVersion: Int
) {
    val states: Map<String, RecipeStateEntity> = recipeStates.associateBy { it.pipelineId }

    val rows: Map<String, PipelineEntity> = pipelines.associateBy { it.id }

    fun revision(version: Int, pipelineId: String): RecipeRevision? =
        bundle(version)?.revision(pipelineId)
}

/** How one pipeline is supplied: now, paused, or waiting for an app update. */
private data class PipelineChoice(
    val status: CatalogStatus,
    val revision: RecipeRevision?,
    val supplyVersion: Int?,
    val detail: String?
)

/**
 * Decides the recipe for every pipeline. The higher bundle supplies the catalog; a
 * pipeline that is present but unsupported falls back to the last recipe that worked,
 * then the packaged one. A paused pipeline is never revived, and a pipeline missing
 * from the base bundle is removed. The planner does no I/O and writes nothing.
 */
internal fun planCatalog(input: CatalogPlanInput): CatalogPlan {
    val base = input.base
    val baseIds = base.read.pipelines.map { it.id }.filter { it.isNotBlank() }.toSet()
    val known = (input.pipelines.map { it.id } + input.recipeStates.map { it.pipelineId })
        .distinct()
    val replacements = base.retired.mapNotNull { entry ->
        entry.replacedBy?.let { replacement -> entry.id to replacement }
    }.toMap()
    val renames = mutableListOf<PipelineRename>()
    val removals = mutableListOf<String>()
    for (id in known) {
        if (id in baseIds) continue
        val target = renameTarget(id, replacements)
        if (target != null && target in baseIds) {
            renames += PipelineRename(id, target)
        } else {
            removals += id
        }
    }

    val planned = mutableListOf<PlannedPipeline>()
    val changes = mutableListOf<RecipeChange>()
    val seen = mutableSetOf<String>()
    for (entry in base.read.pipelines) {
        val id = entry.id
        if (id.isBlank() || !seen.add(id)) continue
        val renameFrom = renames.firstOrNull { it.to == id }?.from
        val ownState = input.states[id]
        val state = ownState ?: renameFrom?.let(input.states::get)
        val stateId = if (ownState != null) id else renameFrom ?: id
        val row = input.rows[id] ?: renameFrom?.let(input.rows::get)
        val source = when (entry) {
            is LoadedPipeline.Usable -> entry.source
            is LoadedPipeline.Paused -> entry.source
            is LoadedPipeline.Unsupported -> entry.source
        }
        val language = when (entry) {
            is LoadedPipeline.Usable -> entry.language
            is LoadedPipeline.Paused -> entry.language
            is LoadedPipeline.Unsupported -> entry.language
        }
        val goodRevision = state?.goodBundle?.let { input.revision(it, stateId) }
        val previousHashes = row?.hashes()
        val previousBundle = state?.activeBundle ?: base.version
        val previousRevision = previousHashes?.let {
            input.revision(previousBundle, stateId) ?: input.revision(previousBundle, id)
        }
        val previousRecipe = previousRevision?.recipe
        val undoneForBase = state?.undoneIn?.let { it >= base.version } == true
        // A recipe that never worked is undone, once per failed bundle, from what survives
        // a restart in recipe_state. The last good recipe must differ from the failing one:
        // when they are the same recipe the site itself changed, and going back would only
        // fail again.
        val undoNow = !undoneForBase &&
            state != null &&
            state.recipeFailures >= UNDO_FAILURES &&
            goodRevision != null &&
            failedRecipeDiffers(previousRevision, previousHashes, goodRevision, input.outputVersion)
        val undone = undoneForBase || undoNow
        val choice = choose(entry, goodRevision, undone, state, input, id)
        val revision = choice.revision
        val appliedHashes = revision
            ?.let { AppliedHashes.of(it.hashes, input.outputVersion) }
            ?.takeIf { choice.status == CatalogStatus.ACTIVE }
        val changed = appliedHashes != null && previousHashes != null &&
            choice.status == CatalogStatus.ACTIVE &&
            previousHashes.differsFrom(appliedHashes)
        val change = if (changed) {
            RecipeChange(
                pipelineId = id,
                previous = checkNotNull(previousHashes),
                previousRecipe = previousRecipe,
                current = checkNotNull(revision),
                previousBundle = previousBundle,
                bundleVersion = choice.supplyVersion ?: base.version,
                outputVersion = input.outputVersion
            ).also { changes += it }
        } else {
            null
        }
        val recheck = change != null && (change.latestChanged || change.historyChanged)
        planned += PlannedPipeline(
            id = id,
            sourceId = source?.id ?: row?.sourceId ?: id.substringBefore('/'),
            sourceName = source?.name ?: row?.sourceId ?: id.substringBefore('/'),
            homepage = source?.homepage,
            language = language ?: row?.language ?: id.substringAfter('/'),
            status = choice.status,
            revision = revision,
            appliedHashes = appliedHashes,
            supplyVersion = choice.supplyVersion,
            goodVersion = state?.goodBundle,
            detail = choice.detail,
            failures = if (changed) 0 else state?.recipeFailures ?: 0,
            undoneIn = if (undoNow) base.version else state?.undoneIn,
            generation = if (changed || undoNow) {
                (state?.generation ?: 0) + 1
            } else {
                state?.generation ?: 0
            },
            recheckPages = if (recheck) RECHECK_PAGES else state?.recheckPages ?: 0
        )
    }

    val kept = buildSet {
        planned.forEach { pipeline ->
            pipeline.supplyVersion?.let { add(it) }
            pipeline.goodVersion?.let { add(it) }
        }
    }
    val recordedDownload = input.downloadedVersion?.takeIf {
        it == base.version || it in kept
    }
    val highestSeen = maxOf(input.highestSeen ?: 0, base.version, input.packaged?.version ?: 0)
    return CatalogPlan(
        baseVersion = base.version,
        packagedVersion = input.packaged?.version,
        downloadedVersion = recordedDownload,
        highestSeen = highestSeen,
        policy = base.policy,
        updateUrls = base.updateUrls,
        pipelines = planned,
        renames = renames,
        removals = removals,
        changes = changes,
        keepVersions = kept + listOfNotNull(recordedDownload),
        recommended = recommendedFor(base, planned)
    )
}

/**
 * Whether the recipe that failed differs from the last good one. Comparing recipe hashes
 * keeps an app output version change from looking like a different recipe, since that
 * change is repaired without going back to an older bundle.
 */
private fun failedRecipeDiffers(
    failed: RecipeRevision?,
    failedHashes: AppliedHashes?,
    good: RecipeRevision,
    outputVersion: Int
): Boolean {
    val failedParts = failed?.hashes
    if (failedParts != null) {
        return failedParts.card != good.hashes.card ||
            failedParts.latest != good.hashes.latest ||
            failedParts.history != good.hashes.history ||
            failedParts.article != good.hashes.article
    }
    return failedHashes?.differsFrom(AppliedHashes.of(good.hashes, outputVersion)) == true
}

private fun choose(
    entry: LoadedPipeline,
    goodRevision: RecipeRevision?,
    undone: Boolean,
    state: RecipeStateEntity?,
    input: CatalogPlanInput,
    id: String
): PipelineChoice = when (entry) {
    is LoadedPipeline.Usable -> when {
        !undone -> PipelineChoice(CatalogStatus.ACTIVE, entry.revision, input.base.version, null)

        goodRevision != null ->
            PipelineChoice(CatalogStatus.ACTIVE, goodRevision, state?.goodBundle, null)

        else -> PipelineChoice(CatalogStatus.ACTIVE, entry.revision, input.base.version, null)
    }

    is LoadedPipeline.Paused -> PipelineChoice(
        CatalogStatus.PAUSED,
        entry.revision,
        entry.revision?.let { input.base.version },
        entry.reason.ifBlank { "paused" }
    )

    is LoadedPipeline.Unsupported -> {
        val packaged = input.packaged
        val packagedEntry = packaged?.pipeline(id) as? LoadedPipeline.Usable
        when {
            goodRevision != null ->
                PipelineChoice(CatalogStatus.ACTIVE, goodRevision, state?.goodBundle, null)

            packaged != null && packagedEntry != null ->
                PipelineChoice(
                    CatalogStatus.ACTIVE,
                    packagedEntry.revision,
                    packaged.version,
                    null
                )

            else -> PipelineChoice(
                CatalogStatus.NEEDS_UPDATE,
                null,
                null,
                entry.reason
            )
        }
    }
}

/** Follows a retired pipeline id through the replacements, or null when it is not renamed. */
private fun renameTarget(id: String, replacements: Map<String, String>): String? {
    var current = id
    val seen = mutableSetOf(current)
    repeat(MAX_RENAME_STEPS) {
        val next = replacements[current] ?: return if (current == id) null else current
        if (!seen.add(next)) return null
        current = next
    }
    return null
}

/** The hashes stored for a pipeline, or null when no recipe was ever applied here. */
private fun PipelineEntity.hashes(): AppliedHashes? {
    if (cardHash == null && latestHash == null && historyHash == null && articleHash == null) {
        return null
    }
    return AppliedHashes(cardHash, latestHash, historyHash, articleHash)
}

private const val MAX_RENAME_STEPS = 16

/** The history pages the next refresh reads to close a recipe-change gap. */
private const val RECHECK_PAGES = 3

/** The state of a device that has no readable bundle, from what the database remembers. */
internal suspend fun emptyCatalog(database: NewsDatabase, packagedVersion: Int?): CatalogState =
    emptyCatalog(
        packagedVersion = packagedVersion,
        pipelines = database.pipelineDao().all(),
        highestSeen = database.catalogStateDao().read()?.highestSeen ?: 0
    )
