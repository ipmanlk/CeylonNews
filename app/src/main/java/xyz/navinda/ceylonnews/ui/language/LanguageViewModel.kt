package xyz.navinda.ceylonnews.ui.language

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.work.RefreshWorkScheduler

/** What the language screen shows before the user has chosen anything. */
data class LanguageUiState(val highlighted: Language = Language.En)

@HiltViewModel
class LanguageViewModel @Inject constructor(
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val deviceLanguage: Language =
        Language.fromCode(Locale.getDefault().language)
            .takeIf { it != Language.Unknown }
            ?: Language.En

    private val stateMutable = MutableStateFlow(LanguageUiState(highlighted = deviceLanguage))
    val state: StateFlow<LanguageUiState> = stateMutable.asStateFlow()

    /** Stores the language and marks the first run complete so the gate opens. */
    fun select(language: Language) {
        viewModelScope.launch {
            settings.setLanguage(language.code)
            settings.setFirstRunCompleted(true)
            RefreshWorkScheduler.enqueueImmediate(context)
        }
    }
}
