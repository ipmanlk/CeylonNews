package xyz.navinda.ceylonnews.platform.work

/**
 * The one switch that moves background work from the old repository jobs to the
 * recipe-driven refresh, prefetch and cleanup jobs. While it is off the old jobs stay
 * in charge and the new workers do nothing.
 */
internal object BackgroundWorkCutover {
    const val ENABLED = false
}

/** The jobs the app schedules while the new background path is in use. */
internal enum class BackgroundJob(val workName: String) {
    REFRESH("background-refresh"),
    REFRESH_NOW("background-refresh-now"),
    PREFETCH("background-prefetch"),
    CLEANUP("background-cleanup")
}

/**
 * What the device and the reader's settings allow right now. The workers read this
 * once per run and apply the same rules the constraints describe, so a job that was
 * scheduled earlier still checks before it works.
 */
internal data class BackgroundConditions(
    val networkReady: Boolean = true,
    val metered: Boolean = false,
    val dataSaverOn: Boolean = false,
    val batteryLow: Boolean = false,
    val storageLow: Boolean = false,
    val allowMobileData: Boolean = true,
    val preloadArticles: Boolean = true
)

/**
 * Which job may run under these conditions. Refresh keeps the mobile-data setting;
 * prefetch keeps the unmetered, battery, storage, Data Saver and preload rules;
 * catalog checking only needs a connection; cleanup always runs when no screen is
 * open so it can free space.
 */
internal object BackgroundJobRules {
    const val RETRY_BACKOFF_MINUTES = 15L
    const val REFRESH_MIN_INTERVAL_MINUTES = 30
    const val REFRESH_MAX_INTERVAL_MINUTES = 180
    const val CATALOG_INTERVAL_HOURS = 12L
    const val CLEANUP_INTERVAL_HOURS = 24L

    fun shouldRun(job: BackgroundJob, conditions: BackgroundConditions): Boolean = when (job) {
        BackgroundJob.REFRESH,
        BackgroundJob.REFRESH_NOW ->
            conditions.networkReady && (conditions.allowMobileData || !conditions.metered)

        BackgroundJob.PREFETCH ->
            conditions.networkReady &&
                conditions.preloadArticles &&
                !conditions.metered &&
                !conditions.dataSaverOn &&
                !conditions.batteryLow &&
                !conditions.storageLow

        BackgroundJob.CLEANUP -> true
    }

    fun refreshIntervalMinutes(userSetting: Int): Int =
        userSetting.coerceIn(REFRESH_MIN_INTERVAL_MINUTES, REFRESH_MAX_INTERVAL_MINUTES)

    /** The worker gate: the cutover switch must be on and the conditions must allow the job. */
    fun mayRun(
        job: BackgroundJob,
        conditions: BackgroundConditions,
        enabled: Boolean = BackgroundWorkCutover.ENABLED
    ): Boolean = enabled && shouldRun(job, conditions)
}
