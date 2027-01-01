package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.serialization.CnJson

private const val RECOMMENDED_CHOICE = "recommended"
private const val ALL_CHOICE = "all"
private const val ONLY_PREFIX = "only:"

/** Where one language's source choice is stored. */
internal fun sourceChoiceKey(language: String): Preferences.Key<String> =
    stringPreferencesKey("source_choice_$language")

/** The stored text of a source choice. */
internal fun encodeSourceChoice(choice: SourceChoice): String = when (choice) {
    SourceChoice.Recommended -> RECOMMENDED_CHOICE
    SourceChoice.All -> ALL_CHOICE
    is SourceChoice.Only -> ONLY_PREFIX + CnJson.encodeToString(choice.ids.sorted())
}

/** Reads a stored choice; nothing stored, or text that cannot be read, means Recommended. */
internal fun decodeSourceChoice(raw: String?, logger: CnLogger): SourceChoice = when {
    raw == ALL_CHOICE -> SourceChoice.All

    raw != null && raw.startsWith(ONLY_PREFIX) -> {
        val ids = runCatching {
            CnJson.decodeFromString<List<String>>(raw.removePrefix(ONLY_PREFIX))
        }.getOrElse { error ->
            logger.warn("ignoring a malformed source choice", error)
            emptyList()
        }
        sourceChoiceOf(ids.filter(String::isNotBlank).toSet())
    }

    else -> SourceChoice.Recommended
}

/** A custom choice, or Recommended when no source is left in it. */
internal fun sourceChoiceOf(ids: Set<String>): SourceChoice =
    if (ids.isEmpty()) SourceChoice.Recommended else SourceChoice.Only(ids)
