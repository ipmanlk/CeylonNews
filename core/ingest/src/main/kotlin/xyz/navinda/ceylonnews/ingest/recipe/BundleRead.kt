package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.json.JsonObject

/** Everything a reader found in a bundle it verified, or the reasons it refused the bundle. */
sealed interface BundleRead {
    /** The whole bundle is refused. The problems name the envelope fields that failed. */
    data class Rejected(val problems: List<RecipeProblem>) : BundleRead {
        val reason: String
            get() = problems.joinToString("; ") { it.toString() }
    }

    /**
     * The signature and envelope were accepted. Each pipeline is decoded on its own,
     * so the pipelines that failed are listed in [pipelines] and [refused] without
     * affecting the rest.
     */
    data class Accepted(
        val keyId: String,
        val envelope: BundleEnvelope,
        val tables: Map<String, JsonObject>,
        val pipelines: List<LoadedPipeline>,
        val retired: List<RetiredSource>,
        val refused: List<RecipeProblem>
    ) : BundleRead {
        val usable: List<LoadedPipeline.Usable>
            get() = pipelines.filterIsInstance<LoadedPipeline.Usable>()

        val unsupported: List<LoadedPipeline.Unsupported>
            get() = pipelines.filterIsInstance<LoadedPipeline.Unsupported>()

        val paused: List<LoadedPipeline.Paused>
            get() = pipelines.filterIsInstance<LoadedPipeline.Paused>()
    }
}

/** One pipeline as the reader could use it, pause it or refuse it. */
sealed interface LoadedPipeline {
    val id: String

    /** The first revision whose engine level this app supports and whose rules pass. */
    data class Usable(
        override val id: String,
        val source: SourceInfo,
        val language: String,
        val revision: RecipeRevision
    ) : LoadedPipeline

    /** Fetching is stopped by the bundle; a revision is included when one passed. */
    data class Paused(
        override val id: String,
        val source: SourceInfo,
        val language: String,
        val reason: String,
        val revision: RecipeRevision?
    ) : LoadedPipeline

    /** The pipeline itself is malformed or no revision is usable. */
    data class Unsupported(
        override val id: String,
        val source: SourceInfo?,
        val language: String?,
        val problems: List<RecipeProblem>
    ) : LoadedPipeline {
        val reason: String
            get() = problems.joinToString("; ") { it.toString() }
    }
}
