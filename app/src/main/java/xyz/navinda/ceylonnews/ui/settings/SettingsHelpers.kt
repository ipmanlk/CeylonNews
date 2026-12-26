package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.CacheUsage
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.Languages
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

/** Opens a link through the platform seam and toasts when nothing can handle it. */
@Composable
internal fun rememberOpenLink(): (String) -> Unit {
    val platform = LocalPlatformActions.current
    val feedback = LocalFeedback.current
    val noBrowser = stringResource(R.string.toast_no_browser)
    return { url ->
        if (!platform.links.open(url)) {
            feedback.showToast(noBrowser)
        }
    }
}

@Composable
internal fun cacheValue(state: CacheSizeState): String = when (state) {
    CacheSizeState.Loading -> stringResource(R.string.settings_calculating)
    is CacheSizeState.Value -> Formatters.cacheSize(state.usage.reclaimableBytes)
    CacheSizeState.Unavailable -> stringResource(R.string.settings_not_available)
}

@Composable
internal fun cacheBucket(
    state: CacheSizeState,
    bytes: (CacheUsage) -> Long
): String = when (state) {
    CacheSizeState.Loading -> stringResource(R.string.settings_calculating)
    is CacheSizeState.Value -> Formatters.cacheSize(bytes(state.usage))
    CacheSizeState.Unavailable -> stringResource(R.string.settings_not_available)
}

/** A stored instant, or the "never" label when the app has none. */
@Composable
internal fun settingsTime(value: Long?): String =
    if (value == null) stringResource(R.string.settings_never) else Formatters.dateTime(value)

@Composable
internal fun languageName(code: String): String {
    val language = Language.fromCode(code).takeIf { it != Language.Unknown } ?: Language.En
    return Languages.endonym(language)
}
