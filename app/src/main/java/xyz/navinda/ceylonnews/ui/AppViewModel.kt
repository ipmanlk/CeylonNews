package xyz.navinda.ceylonnews.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.NetworkMonitor

/** The theme, the content text rules and the first-run decision the whole app starts from. */
data class AppUiState(
    val loaded: Boolean = false,
    val theme: ThemeChoice = ThemeChoice.System,
    val showLanguage: Boolean = false,
    val customFont: Boolean = false,
    val contentLanguage: String? = null
)

@HiltViewModel
class AppViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val state: StateFlow<AppUiState> = settings.settings
        .map { userSettings ->
            AppUiState(
                loaded = true,
                theme = userSettings.theme,
                showLanguage = !userSettings.firstRunCompleted,
                customFont = userSettings.customFont,
                contentLanguage = userSettings.language
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppUiState())
}

/** Connectivity for the global offline banner. */
@HiltViewModel
class ConnectivityViewModel @Inject constructor(networkMonitor: NetworkMonitor) : ViewModel() {
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
}
