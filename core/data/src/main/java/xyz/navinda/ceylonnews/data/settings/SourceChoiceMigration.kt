package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import xyz.navinda.ceylonnews.data.serialization.CnJson

/**
 * Moves legacy custom source lists into the current source-choice representation.
 */
internal class SourceChoiceMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData.asMap().keys.any { it.name.startsWith(LEGACY_PREFIX) }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val updated = currentData.toMutablePreferences()
        currentData.asMap().keys.filter { it.name.startsWith(LEGACY_PREFIX) }.forEach { oldKey ->
            val language = oldKey.name.removePrefix(LEGACY_PREFIX)
            val choiceKey = stringPreferencesKey("source_choice_$language")
            val raw = currentData[stringPreferencesKey(oldKey.name)]
            if (language.isNotBlank() && choiceKey !in currentData && raw != null) {
                val ids = runCatching { CnJson.decodeFromString<List<String>>(raw) }
                    .getOrDefault(emptyList())
                    .filter(String::isNotBlank)
                    .toSet()
                if (ids.isNotEmpty()) {
                    updated[choiceKey] =
                        encodeSourceChoice(SourceChoice.Only(ids))
                }
            }
            updated.remove(stringPreferencesKey(oldKey.name))
        }
        return updated
    }

    override suspend fun cleanUp() = Unit

    private companion object {
        const val LEGACY_PREFIX = "selected_source_ids_"
    }
}

internal fun encodeSourceChoice(choice: SourceChoice): String = when (choice) {
    SourceChoice.Recommended -> "recommended"
    SourceChoice.All -> "all"
    is SourceChoice.Only -> "only:" + CnJson.encodeToString(choice.ids.sorted())
}
