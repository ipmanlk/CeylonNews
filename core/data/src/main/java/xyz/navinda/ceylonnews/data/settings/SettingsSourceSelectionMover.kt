package xyz.navinda.ceylonnews.data.settings

import xyz.navinda.ceylonnews.data.catalog.SourceSelectionMover

/**
 * Moves the user's chosen sources when a bundle renames or removes a pipeline. A pipeline
 * id is `source/language`, while the stored selection holds source ids per language.
 */
class SettingsSourceSelectionMover(private val settings: SettingsRepository) :
    SourceSelectionMover {
    override suspend fun renamed(fromPipeline: String, toPipeline: String) {
        val language = fromPipeline.substringAfter('/', "")
        val from = fromPipeline.substringBefore('/')
        val to = toPipeline.substringBefore('/')
        if (language.isEmpty() || from.isEmpty() || to.isEmpty()) return
        settings.renameSelectedSource(language, from, to)
    }

    override suspend fun removed(pipeline: String) {
        val language = pipeline.substringAfter('/', "")
        val source = pipeline.substringBefore('/')
        if (language.isEmpty() || source.isEmpty()) return
        settings.removeSelectedSource(language, source)
    }
}
