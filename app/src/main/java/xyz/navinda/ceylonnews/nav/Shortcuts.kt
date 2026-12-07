package xyz.navinda.ceylonnews.nav

/**
 * The tab a launcher shortcut asks for, read off the shortcut data URI's host
 * (static shortcut intents cannot carry extras). Unknown and missing values
 * land on Home, so a shortcut never opens an empty shell.
 */
fun tabForShortcut(data: android.net.Uri?): TopLevelRoute = tabForShortcut(data?.host)

/** The tab a shortcut value names. */
fun tabForShortcut(value: String?): TopLevelRoute = when (value) {
    "search" -> TopLevelRoute.Search
    "saved" -> TopLevelRoute.Saved
    "new-stories" -> TopLevelRoute.Home
    else -> TopLevelRoute.Home
}
