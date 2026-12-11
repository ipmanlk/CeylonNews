package xyz.navinda.ceylonnews.data.repository

/** Per-pass limits applied before requesting article bodies. */
internal data class RefreshBudget(
    val maxBodies: Int,
    val maxBytes: Long,
    val maxBrowserPages: Int,
    val maxBrowserBytes: Long
) {
    var usedBodies: Int = 0
        private set
    var usedBytes: Long = 0
        private set
    var usedBrowserPages: Int = 0
        private set
    var usedBrowserBytes: Long = 0
        private set

    /** Checked and recorded under one lock because source refreshes run in parallel. */
    @Synchronized
    fun canStart(browser: Boolean): Boolean = usedBodies < maxBodies &&
        usedBytes < maxBytes && (
            !browser ||
                (usedBrowserPages < maxBrowserPages && usedBrowserBytes < maxBrowserBytes)
            )

    @Synchronized
    fun record(bytes: Long, browser: Boolean) {
        usedBodies++
        usedBytes += bytes
        if (browser) {
            usedBrowserPages++
            usedBrowserBytes += bytes
        }
    }
}
