package xyz.navinda.ceylonnews.ui.language

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkScheduler

@HiltViewModel
class LanguageViewModel @Inject constructor(
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {
    /** Saves the language choice and opens the app. */
    fun select(language: Language) {
        viewModelScope.launch {
            settings.setLanguage(language.code)
            settings.setFirstRunCompleted(true)
            BackgroundWorkScheduler.enqueueRefreshNow(
                context,
                allowMobileData = settings.current().allowMobileData
            )
        }
    }
}
