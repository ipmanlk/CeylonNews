package xyz.navinda.ceylonnews.platform.notifications

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.platform.AppForegroundTracker

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NewStoryNotifierTest {
    private lateinit var database: CnDatabase
    private lateinit var settingsFile: File
    private lateinit var settings: SettingsRepository
    private lateinit var notifier: NewStoryNotifier
    private var startedActivity: ActivityController<Activity>? = null

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        AppForegroundTracker.install(context)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        database = Room.inMemoryDatabaseBuilder(context, CnDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .build()
        settingsFile = File.createTempFile("cn-notification", ".preferences_pb").apply { delete() }
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        )
        notifier = createNotifier()
    }

    private fun createNotifier() = NewStoryNotifier(
        context = ApplicationProvider.getApplicationContext(),
        feedRepository = FeedRepository(database),
        settings = settings,
        foreground = AppForegroundTracker(),
        clock = Clock { NOW }
    )

    @After
    fun tearDown() {
        startedActivity?.let { activity ->
            activity.pause().stop().destroy()
            startedActivity = null
        }
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `disabled alerts post nothing and never create the channel`() = runTest {
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))

        notifier.notifyIfEnabled("en")

        assertEquals(0, activeNotifications())
        assertEquals(0L, settings.current().notificationCursorAt)
        assertNull(channel())
    }

    @Test
    fun `an enabled alert posts once and advances the cursor`() = runTest {
        notifier.ensureChannel()
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))
        settings.setNewStoryAlerts(true, NOW - 1_000)

        notifier.notifyIfEnabled("en")

        assertEquals(1, activeNotifications())
        assertEquals(NOW - 500, settings.current().notificationCursorAt)
        assertEquals(NOW, settings.current().lastAlertAt)
    }

    @Test
    fun `the alert interval suppresses a second alert`() = runTest {
        notifier.ensureChannel()
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))
        settings.setNewStoryAlerts(true, NOW - 10_000)
        settings.recordNotification(NOW - 10_000, NOW - 30 * 60_000)

        notifier.notifyIfEnabled("en")

        assertEquals(0, activeNotifications())
        assertEquals(NOW - 10_000, settings.current().notificationCursorAt)
    }

    @Test
    fun `every refresh delivers each batch`() = runTest {
        notifier.ensureChannel()
        settings.setNewStoryAlerts(true, NOW - 10_000)
        settings.setAlertIntervalMinutes(0)
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))

        notifier.notifyIfEnabled("en")

        assertEquals(NOW - 500, settings.current().notificationCursorAt)

        database.articleDao().upsertAll(listOf(article("two", NOW - 200)))

        notifier.notifyIfEnabled("en")

        assertEquals(NOW - 200, settings.current().notificationCursorAt)
    }

    @Test
    fun `permission denial posts nothing and leaves the cursor`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifier.ensureChannel()
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))
        settings.setNewStoryAlerts(true, NOW - 1_000)

        notifier.notifyIfEnabled("en")

        assertEquals(0, activeNotifications())
        assertEquals(NOW - 1_000, settings.current().notificationCursorAt)
    }

    @Test
    fun `a visible app advances the cursor without posting`() = runTest {
        notifier.ensureChannel()
        startActivity()
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))
        settings.setNewStoryAlerts(true, NOW - 1_000)

        notifier.notifyIfEnabled("en")

        assertEquals(0, activeNotifications())
        assertEquals(NOW, settings.current().notificationCursorAt)
        assertEquals(0L, settings.current().lastAlertAt)
    }

    @Test
    fun `a tracker created after the activity starts still stays quiet`() = runTest {
        startActivity()
        notifier = createNotifier()
        notifier.ensureChannel()
        database.articleDao().upsertAll(listOf(article("one", NOW - 500)))
        settings.setNewStoryAlerts(true, NOW - 1_000)

        notifier.notifyIfEnabled("en")

        assertEquals(0, activeNotifications())
        assertEquals(NOW, settings.current().notificationCursorAt)
        assertEquals(0L, settings.current().lastAlertAt)
    }

    @Test
    fun `archive rows do not notify`() = runTest {
        notifier.ensureChannel()
        database.articleDao().upsertAll(
            listOf(article("archive", NOW - 500).copy(discoveredVia = "archive"))
        )
        settings.setNewStoryAlerts(true, NOW - 1_000)

        notifier.notifyIfEnabled("en")

        assertEquals(0, activeNotifications())
        assertTrue(settings.current().notificationCursorAt < NOW)
    }

    @Test
    fun `only selected sources count`() = runTest {
        notifier.ensureChannel()
        database.articleDao().upsertAll(
            listOf(
                article("a", NOW - 500, sourceId = "a"),
                article("b", NOW - 400, sourceId = "b")
            )
        )
        settings.setSelectedSourceIds("en", listOf("a"))
        settings.setNewStoryAlerts(true, NOW - 1_000)

        notifier.notifyIfEnabled("en")

        assertEquals(NOW - 500, settings.current().notificationCursorAt)
    }

    private fun startActivity(): ActivityController<Activity> =
        Robolectric.buildActivity(Activity::class.java).setup().also { startedActivity = it }

    private fun channel() = ApplicationProvider.getApplicationContext<Application>()
        .getSystemService(NotificationManager::class.java)
        .getNotificationChannel("new_stories")

    private fun activeNotifications(): Int {
        val context = ApplicationProvider.getApplicationContext<Application>()
        return context.getSystemService(NotificationManager::class.java)
            .activeNotifications
            .size
    }

    private fun article(id: String, firstSeen: Long, sourceId: String = "source") = ArticleEntity(
        id = id,
        sourceId = sourceId,
        sourceName = "Source",
        title = "Story $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = firstSeen,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = firstSeen,
        sortAt = firstSeen,
        discoveredVia = "feed"
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
