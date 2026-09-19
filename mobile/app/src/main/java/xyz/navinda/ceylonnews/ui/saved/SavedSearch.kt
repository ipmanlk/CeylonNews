package xyz.navinda.ceylonnews.ui.saved

import java.util.Locale
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity

/** Whether a saved row matches a local query on its title or source. */
fun SavedEntity.matches(query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    val folded = needle.lowercase(Locale.ROOT)
    return title.lowercase(Locale.ROOT).contains(folded) ||
        sourceName.lowercase(Locale.ROOT).contains(folded)
}
