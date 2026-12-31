package xyz.navinda.ceylonnews.platform.browser

/** Detects repeated navigation to the same main-frame URL during a render. */
internal class MainFrameReloadTracker(
    private val repeatWindowMillis: Long = REPEAT_WINDOW_MILLIS,
    private val maxStarts: Int = MAX_SAME_URL_STARTS
) {
    private var currentUrl: String? = null
    private var firstStartAt = 0L
    private var startCount = 0

    fun isReloadStorm(url: String, nowMillis: Long): Boolean {
        if (url != currentUrl || nowMillis - firstStartAt !in 0L..repeatWindowMillis) {
            currentUrl = url
            firstStartAt = nowMillis
            startCount = 1
            return false
        }
        startCount++
        return startCount >= maxStarts
    }

    private companion object {
        const val REPEAT_WINDOW_MILLIS = 5_000L
        const val MAX_SAME_URL_STARTS = 3
    }
}
