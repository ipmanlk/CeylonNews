package xyz.navinda.ceylonnews.data.db.entity

/** One source with the languages it covers, read from the bundled source catalog. */
data class SourceEntity(
    val id: String,
    val name: String,
    val languages: String,
    val homepage: String? = null,
    val fetchedAt: Long
)
