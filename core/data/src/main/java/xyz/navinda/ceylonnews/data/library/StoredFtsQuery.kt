package xyz.navinda.ceylonnews.data.library

/** Converts user text into safely quoted prefix terms for FTS5. */
internal object StoredFtsQuery {
    private val words = Regex("[\\p{L}\\p{M}\\p{N}]+")

    fun matchQuery(query: String): String = words.findAll(query)
        .map { it.value.replace("\"", "\"\"") }
        .joinToString(" ") { "\"$it\"*" }
}
