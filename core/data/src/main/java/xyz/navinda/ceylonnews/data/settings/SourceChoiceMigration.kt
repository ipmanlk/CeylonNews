package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/**
 * Removes the pre-choice source selection keys. The new preference keys are separate, so
 * every install starts on the recommended list once and later choices stay untouched.
 */
internal object SourceChoiceMigration {
    private const val LEGACY_PREFIX = "selected_source_ids_"

    suspend fun run(dataStore: DataStore<Preferences>) {
        val legacy = dataStore.data.first().asMap().keys
            .filter { key -> key.name.startsWith(LEGACY_PREFIX) }
        if (legacy.isEmpty()) return
        dataStore.edit { preferences ->
            legacy.forEach { key -> preferences.remove(stringPreferencesKey(key.name)) }
        }
    }
}
