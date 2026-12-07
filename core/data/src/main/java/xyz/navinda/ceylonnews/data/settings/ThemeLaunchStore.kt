package xyz.navinda.ceylonnews.data.settings

import android.content.Context
import androidx.core.content.edit
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.model.ThemeChoice

/** Stores the theme choice in a synchronous cache for the Android launch window. */
interface ThemeLaunchStore {
    fun read(): ThemeChoice?

    fun write(theme: ThemeChoice)
}

@Singleton
internal class PreferencesThemeLaunchStore @Inject constructor(
    @ApplicationContext context: Context
) : ThemeLaunchStore {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun read(): ThemeChoice? = if (preferences.contains(THEME_KEY)) {
        ThemeChoice.fromValue(preferences.getString(THEME_KEY, null))
    } else {
        null
    }

    override fun write(theme: ThemeChoice) {
        preferences.edit { putString(THEME_KEY, theme.value) }
    }

    private companion object {
        const val PREFERENCES_NAME = "theme_launch"
        const val THEME_KEY = "theme"
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal object ThemeLaunchStoreModule {
    @Provides
    @Singleton
    fun provideThemeLaunchStore(store: PreferencesThemeLaunchStore): ThemeLaunchStore = store
}

internal object NoopThemeLaunchStore : ThemeLaunchStore {
    override fun read(): ThemeChoice? = null

    override fun write(theme: ThemeChoice) = Unit
}
