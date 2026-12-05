package xyz.navinda.ceylonnews.ui.language

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.work.RefreshWorkScheduler

/** What the language screen shows before the user has chosen anything. */
data class LanguageUiState(
    val highlighted: Language = Language.En,
    val theme: ThemeChoice = ThemeChoice.System
)

@HiltViewModel
class LanguageViewModel @Inject constructor(
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val deviceLanguage: Language =
        Language.fromCode(Locale.getDefault().language)
            .takeIf { it != Language.Unknown }
            ?: Language.En

    val state: StateFlow<LanguageUiState> = settings.settings
        .map { stored ->
            LanguageUiState(
                highlighted = deviceLanguage,
                theme = stored.theme
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LanguageUiState())

    /** Stores the language and marks the first run complete so the gate opens. */
    fun select(language: Language) {
        viewModelScope.launch {
            settings.setLanguage(language.code)
            settings.setFirstRunCompleted(true)
            RefreshWorkScheduler.enqueueImmediate(context)
        }
    }

    /** Stores the theme choice. */
    fun setTheme(theme: ThemeChoice) {
        viewModelScope.launch {
            settings.setTheme(theme)
        }
    }
}
