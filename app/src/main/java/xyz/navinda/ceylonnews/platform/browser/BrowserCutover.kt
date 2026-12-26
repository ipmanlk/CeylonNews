package xyz.navinda.ceylonnews.platform.browser

/**
 * The switch that hosts the recipe browser renderer in the Activity instead of the source
 * renderer session. While it is off the old session stays attached and the new renderer
 * creates no view.
 */
internal object BrowserCutover {
    const val ENABLED = false
}
