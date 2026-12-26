package xyz.navinda.ceylonnews.data.catalog

/** What asked for a catalog update check. */
enum class CatalogUpdateTrigger {
    APP_OPEN,
    BACKGROUND,
    ON_DEMAND,
    RECIPE_FAILURE;

    companion object {
        fun parse(value: String?): CatalogUpdateTrigger? =
            entries.firstOrNull { it.name == value }
    }
}

/** The minimum spacing between checks for each automatic trigger. */
object CatalogUpdateTiming {
    const val APP_OPEN_INTERVAL_MILLIS: Long = 3 * 60 * 60 * 1000L
    const val APP_OPEN_FAILURE_RETRY_MILLIS: Long = 15 * 60 * 1000L
    const val BACKGROUND_INTERVAL_MILLIS: Long = 12 * 60 * 60 * 1000L
    const val RECIPE_FAILURE_INTERVAL_MILLIS: Long = 6 * 60 * 60 * 1000L

    fun intervalMillis(trigger: CatalogUpdateTrigger): Long = when (trigger) {
        CatalogUpdateTrigger.APP_OPEN -> APP_OPEN_INTERVAL_MILLIS
        CatalogUpdateTrigger.BACKGROUND -> BACKGROUND_INTERVAL_MILLIS
        CatalogUpdateTrigger.ON_DEMAND -> 0L
        CatalogUpdateTrigger.RECIPE_FAILURE -> RECIPE_FAILURE_INTERVAL_MILLIS
    }

    /** Whether [trigger] may check at [nowMillis], given its last check and success times. */
    fun isDue(
        trigger: CatalogUpdateTrigger,
        nowMillis: Long,
        lastCheckedAt: Long?,
        lastSuccessAt: Long? = null
    ): Boolean {
        if (trigger == CatalogUpdateTrigger.ON_DEMAND) return true
        if (lastCheckedAt != null && lastCheckedAt > nowMillis) return true
        if (lastSuccessAt != null && lastSuccessAt > nowMillis) return true
        return when (trigger) {
            CatalogUpdateTrigger.APP_OPEN ->
                appOpenDue(nowMillis, lastCheckedAt, lastSuccessAt)

            CatalogUpdateTrigger.BACKGROUND, CatalogUpdateTrigger.RECIPE_FAILURE ->
                lastCheckedAt == null ||
                    nowMillis - lastCheckedAt >= intervalMillis(trigger)

            CatalogUpdateTrigger.ON_DEMAND -> true
        }
    }

    private fun appOpenDue(
        nowMillis: Long,
        lastCheckedAt: Long?,
        lastSuccessAt: Long?
    ): Boolean {
        if (lastCheckedAt != null &&
            nowMillis - lastCheckedAt < APP_OPEN_FAILURE_RETRY_MILLIS
        ) {
            return false
        }
        if (lastSuccessAt != null &&
            nowMillis - lastSuccessAt < APP_OPEN_INTERVAL_MILLIS
        ) {
            return false
        }
        return true
    }
}
