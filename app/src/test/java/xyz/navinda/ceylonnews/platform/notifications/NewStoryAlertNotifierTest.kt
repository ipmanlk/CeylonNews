package xyz.navinda.ceylonnews.platform.notifications

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.alerts.AlertBatch
import xyz.navinda.ceylonnews.data.alerts.AlertStory
import xyz.navinda.ceylonnews.data.alerts.StoryAlerts
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.settings.CatalogReader
import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.ScreenPresence
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.platform.AppForegroundTracker

/**
 * The alert policy: only when alerts are on, the app is closed, permission is held and
 * the user's interval has passed. A pass that cannot post leaves the stories for later.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NewStoryAlertNotifierTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private lateinit var settingsFile: File
    private lateinit var settings: SettingsRepository
    private val catalog = object : CatalogReader {
        override val state = MutableStateFlow<CatalogState?>(
            CatalogState(
                version = 1,
                packagedVersion = 1,
                downloadedVersion = null,
                highestSeen = 1,
                policy = BundlePolicy(minRefreshMinutes = 30, prefetch = false, historyPerDay = 0),
                updateUrls = emptyList(),
                pipelines = emptyList(),
                recommended = RecommendedSources.None
            )
        )

        override suspend fun load(): CatalogState = checkNotNull(state.value)
    }
    private val alerts = FakeAlerts()
    private lateinit var notifier: NewStoryAlertNotifier
    private var startedActivity: ActivityController<Activity>? = null

    @Before
    fun setUp() {
        AppForegroundTracker.install(context)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ScreenPresence.clear()
        settingsFile = File.createTempFile("cn-alerts", ".preferences_pb").apply { delete() }
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        )
        notifier = NewStoryAlertNotifier(
            context = context,
            alerts = alerts,
            settings = settings,
            catalog = catalog,
            foreground = AppForegroundTracker(),
            clock = Clock { NOW }
        )
    }

    @After
    fun tearDown() {
        startedActivity?.let { activity ->
            activity.pause().stop().destroy()
            startedActivity = null
        }
        ScreenPresence.clear()
        settingsFile.delete()
    }

    @Test
    fun `disabled alerts leave the stories unclaimed and post nothing`() = runTest {
        alerts.batch = batch("one")

        notifier.notify("en")

        assertEquals(0, activeNotifications())
        assertNull(alerts.claimed)
        assertEquals(0L, settings.current().lastAlertAt)
    }

    @Test
    fun `a visible app claims the stories without posting`() = runTest {
        startActivity()
        settings.setNewStoryAlerts(true)
        val offered = batch("one")
        alerts.batch = offered

        notifier.notify("en")

        assertEquals(0, activeNotifications())
        assertEquals(offered, alerts.claimed)
        assertEquals(0L, settings.current().lastAlertAt)
    }

    @Test
    fun `a feed kept in the background does not stop the alert`() = runTest {
        ScreenPresence.feedOpened()
        settings.setNewStoryAlerts(true)
        val offered = batch("one")
        alerts.batch = offered

        notifier.notify("en")

        assertEquals(1, activeNotifications())
        assertEquals(offered, alerts.claimed)
        assertEquals(NOW, settings.current().lastAlertAt)
    }

    @Test
    fun `the user interval holds the stories back`() = runTest {
        settings.setNewStoryAlerts(true)
        settings.recordAlert(NOW - 10 * 60_000L)
        alerts.batch = batch("one")

        notifier.notify("en")

        assertEquals(0, activeNotifications())
        assertNull(alerts.claimed)
    }

    @Test
    fun `permission denial leaves the stories unclaimed`() = runTest {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        settings.setNewStoryAlerts(true)
        alerts.batch = batch("one")

        notifier.notify("en")

        assertEquals(0, activeNotifications())
        assertNull(alerts.claimed)
        assertEquals(0L, settings.current().lastAlertAt)
    }

    @Test
    fun `a ready pass claims the batch and records the time`() = runTest {
        settings.setNewStoryAlerts(true)
        val offered = batch("newest", "older")
        alerts.batch = offered

        notifier.notify("en")

        assertEquals(1, activeNotifications())
        assertEquals(offered, alerts.claimed)
        assertEquals(NOW, settings.current().lastAlertAt)
    }

    @Test
    fun `only the last day of stories is offered`() = runTest {
        alerts.batch = batch("one")

        notifier.notify("en")

        assertEquals(NOW - 24L * 60 * 60 * 1000, alerts.lastCutoff)
    }

    @Test
    fun `turning alerts on claims every waiting story without posting`() = runTest {
        val offered = batch("newest", "older")
        alerts.batch = offered

        notifier.claimPending("en")

        assertEquals(offered, alerts.claimed)
        assertEquals(0L, alerts.lastCutoff)
        assertEquals(0, activeNotifications())
        assertEquals(0L, settings.current().lastAlertAt)
    }

    @Test
    fun `turning alerts off removes the posted notification`() = runTest {
        settings.setNewStoryAlerts(true)
        alerts.batch = batch("one")

        notifier.notify("en")
        assertEquals(1, activeNotifications())

        notifier.cancel()
        assertEquals(0, activeNotifications())
    }

    @Test
    fun `a post after one is recorded does not post a stale batch again`() = runTest {
        settings.setNewStoryAlerts(true)
        alerts.batch = batch("one")

        notifier.notify("en")
        assertEquals(1, activeNotifications())

        notifier.notify("en")
        assertEquals(1, activeNotifications())
        assertEquals(NOW, settings.current().lastAlertAt)
    }

    @Test
    fun `the notification opens the stored story by id`() = runTest {
        settings.setNewStoryAlerts(true)
        alerts.batch = batch("newest")

        notifier.notify("en")

        val posted = context.getSystemService(NotificationManager::class.java)
            .activeNotifications
            .single()
            .notification
        assertEquals(
            "ceylonnews://article/newest",
            shadowOf(posted.contentIntent).savedIntent.dataString
        )
    }

    private fun startActivity(): ActivityController<Activity> =
        Robolectric.buildActivity(Activity::class.java).setup().also { startedActivity = it }

    private fun activeNotifications(): Int = context
        .getSystemService(NotificationManager::class.java)
        .activeNotifications
        .size

    private fun story(id: String) = AlertStory(
        articleId = id,
        title = "Story $id",
        sourceName = "Source",
        pipelineId = "pipe/en",
        sortAt = NOW - 100
    )

    private fun batch(vararg ids: String): AlertBatch {
        val stories = ids.map(::story)
        return AlertBatch(
            stories = stories,
            count = stories.size,
            marks = stories.associate { it.pipelineId to it.sortAt }
        )
    }

    private class FakeAlerts : StoryAlerts {
        var batch = AlertBatch()
        var claimed: AlertBatch? = null
        var lastCutoff: Long? = null

        override suspend fun pending(
            language: String,
            sourceIds: List<String>?,
            cutoff: Long,
            limit: Int
        ): AlertBatch {
            lastCutoff = cutoff
            return batch
        }

        override suspend fun claim(batch: AlertBatch) {
            claimed = batch
            this.batch = AlertBatch()
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
