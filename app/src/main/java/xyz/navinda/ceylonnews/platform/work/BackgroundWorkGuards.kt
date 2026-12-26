package xyz.navinda.ceylonnews.platform.work

import kotlinx.coroutines.CancellationException

/**
 * Runs optional work after a job's main task, such as alerts and the widget update.
 * WorkManager stopping the job still cancels it; any other failure is ignored so a
 * notification cannot fail the refresh that produced it.
 */
internal suspend fun optionalBackgroundWork(block: suspend () -> Unit) {
    try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
}
