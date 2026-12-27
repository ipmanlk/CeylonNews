package xyz.navinda.ceylonnews.testing

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import xyz.navinda.ceylonnews.data.store.ScreenPresence

/** Process-wide setup shared by every graph test. */
object GraphSetup {
    /** The longest a graph test may run; a deadlock fails at this limit instead of hanging. */
    const val TIME_LIMIT_MILLIS = 60_000L

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Starts from a closed app with WorkManager on the graph's worker factory and a connection. */
    fun start(graph: TestGraph) {
        ScreenPresence.clear()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setWorkerFactory(graph.workers()).build()
        )
        connect(online = true)
    }

    /** A validated Wi-Fi connection when [online], and no network at all otherwise. */
    fun connect(online: Boolean) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = if (online) {
            ShadowNetworkCapabilities.newInstance().also { wifi ->
                listOf(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET,
                    NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                    NetworkCapabilities.NET_CAPABILITY_NOT_METERED
                ).forEach { shadowOf(wifi).addCapability(it) }
            }
        } else {
            null
        }
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
    }
}

/**
 * Runs [block] on the real dispatchers, which the store and feeds use, under a time limit.
 * Parked calls are released by the test, so a stuck join fails at the limit.
 */
fun <T> bounded(block: suspend CoroutineScope.() -> T): T = runBlocking {
    withTimeout(GraphSetup.TIME_LIMIT_MILLIS) { block() }
}
