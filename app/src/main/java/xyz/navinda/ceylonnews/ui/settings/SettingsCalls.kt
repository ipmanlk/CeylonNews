package xyz.navinda.ceylonnews.ui.settings

import kotlin.coroutines.cancellation.CancellationException

/** Runs a suspending read, but never turns cancellation into an ordinary failure. */
internal suspend fun <T> guardedSettingsCall(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
