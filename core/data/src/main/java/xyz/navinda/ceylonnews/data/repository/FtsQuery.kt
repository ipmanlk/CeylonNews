package xyz.navinda.ceylonnews.data.repository

/** Converts user text into literal FTS terms and a safely escaped title filter. */
internal object FtsQuery {
    private val words = Regex("[\\p{L}\\p{M}\\p{N}]+")

    fun matchQuery(query: String): String = words.findAll(query)
        .map { it.value.replace("\"", "\"\"") }
        .joinToString(" ") { "\"$it\"" }

    fun titlePattern(query: String): String = "%" + query
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_") + "%"
}
