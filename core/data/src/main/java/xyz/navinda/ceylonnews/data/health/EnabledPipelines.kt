package xyz.navinda.ceylonnews.data.health

import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.UserSettings

/** Which pipelines the reader's current language and source choice refresh now. */
object EnabledPipelines {
    /** The content language Settings uses, with English when the stored value is unknown. */
    fun language(stored: UserSettings): String =
        Language.fromCode(stored.language ?: "en")
            .takeIf { it != Language.Unknown }
            ?.code
            ?: "en"

    fun ids(catalog: CatalogState, stored: UserSettings): Set<String> {
        val language = language(stored)
        val selected = stored.sourcesFor(language, catalog.recommended)
        return catalog.pipelinesIn(language)
            .filter { selected == null || it.sourceId in selected }
            .mapTo(mutableSetOf(), CatalogPipeline::id)
    }
}
