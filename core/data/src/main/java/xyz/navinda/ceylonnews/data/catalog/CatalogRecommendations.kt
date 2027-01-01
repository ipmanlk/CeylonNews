package xyz.navinda.ceylonnews.data.catalog

import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables

/** Keeps only bundle recommendations that exist in the active catalog for that language. */
internal fun recommendedFor(
    bundle: VerifiedBundle,
    pipelines: List<PlannedPipeline>
): RecommendedSources {
    val parsed = RecommendedSources.from(bundle.read.tables[BundleTables.RECOMMENDED])
    return RecommendedSources(
        parsed.byLanguage.mapNotNull { (language, ids) ->
            val available = pipelines.filter { it.language == language }.map { it.sourceId }.toSet()
            ids.intersect(available).takeIf { it.isNotEmpty() }?.let { language to it }
        }.toMap()
    )
}
