package xyz.navinda.ceylonnews.platform.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.MainActivity
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.alerts.AlertBatch
import xyz.navinda.ceylonnews.data.alerts.AlertStory
import xyz.navinda.ceylonnews.data.alerts.StoryAlerts
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SourceSettingsCatalog
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.nav.SHORTCUT_SCHEME
import xyz.navinda.ceylonnews.platform.AppForegroundTracker

/** What an alert pass does with the stories waiting to be announced. */
internal enum class AlertAction {
    /** The app is open, so the stories are marked without posting anything. */
    CLAIM_ONLY,

    POST,
    LEAVE
}

/**
 * Decides an alert pass from the reader's setting, the app's visibility, permission to
 * post and the alert interval. A pass that cannot post leaves the stories unclaimed so
 * a later pass can announce them.
 */
internal fun alertAction(
    alertsEnabled: Boolean,
    appOpen: Boolean,
    canPost: Boolean,
    intervalElapsed: Boolean,
    hasCandidates: Boolean
): AlertAction = when {
    !alertsEnabled -> AlertAction.LEAVE
    appOpen -> AlertAction.CLAIM_ONLY
    !canPost -> AlertAction.LEAVE
    !intervalElapsed -> AlertAction.LEAVE
    !hasCandidates -> AlertAction.LEAVE
    else -> AlertAction.POST
}

/**
 * Posts the stories a refresh announced. Only `announce = 1` stories are offered, the
 * batch is claimed before it is posted, and a story is claimed at most once, so a
 * process death between showing and recording cannot announce it twice.
 */
@Singleton
class NewStoryAlertNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val alerts: StoryAlerts,
    private val settings: SettingsRepository,
    private val catalog: SourceSettingsCatalog? = null,
    private val foreground: AppForegroundTracker,
    private val clock: Clock
) {
    suspend fun notify(language: String) {
        val current = settings.current()
        val recommended = (catalog?.state?.value ?: catalog?.load())?.recommended
            ?: xyz.navinda.ceylonnews.data.settings.RecommendedSources.None
        val now = clock.nowMillis()
        val cutoff = now - ALERT_WINDOW_MILLIS
        val batch = alerts.pending(
            language = language,
            sourceIds = current.sourcesFor(language, recommended)?.toList(),
            cutoff = cutoff,
            limit = MAX_STORIES
        )
        val intervalElapsed = current.alertIntervalMinutes <= 0 ||
            current.lastAlertAt <= 0 ||
            now - current.lastAlertAt >= current.alertIntervalMinutes * MILLIS_PER_MINUTE
        // Only a visible app is silent. A feed handle kept in the background must still
        // let the alert post, or a phone left on the home screen would claim it silently.
        val appOpen = foreground.isForeground
        val ready = canPost()
        when (
            alertAction(
                alertsEnabled = current.newStoryAlerts,
                appOpen = appOpen,
                canPost = ready,
                intervalElapsed = intervalElapsed,
                hasCandidates = !batch.isEmpty
            )
        ) {
            AlertAction.CLAIM_ONLY -> alerts.claim(batch)

            AlertAction.POST -> {
                alerts.claim(batch)
                if (post(batch, now)) settings.recordAlert(now)
            }

            AlertAction.LEAVE -> Unit
        }
    }

    /**
     * Marks every story still waiting as announced without posting. Turning alerts on
     * and leaving the foreground both use this, so stories that arrived while alerts were
     * off, or that the reader already saw on screen, are never announced in a heap later.
     */
    suspend fun claimPending(language: String) {
        val current = settings.current()
        val recommended = (catalog?.state?.value ?: catalog?.load())?.recommended
            ?: xyz.navinda.ceylonnews.data.settings.RecommendedSources.None
        alerts.claim(
            alerts.pending(
                language = language,
                sourceIds = current.sourcesFor(language, recommended)?.toList(),
                cutoff = 0,
                limit = MAX_STORIES
            )
        )
    }

    /** Removes the posted notification, for turning new-story alerts off. */
    fun cancel() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notification_channel_description)
                setShowBadge(true)
            }
        )
    }

    private fun canPost(): Boolean {
        ensureChannel()
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val channel = context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(CHANNEL_ID)
            ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun post(batch: AlertBatch, now: Long): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val newest = batch.stories.firstOrNull() ?: return false
        val title = context.resources.getQuantityString(
            R.plurals.notification_new_stories_title,
            batch.count,
            batch.count
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                data = alertIntentUri(newest).toUri()
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val style = NotificationCompat.InboxStyle()
        style.setBigContentTitle(title)
        batch.stories.take(3).forEach { story ->
            style.addLine(story.title.take(MAX_LINE_LENGTH))
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notification_new_stories_text))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setNumber(batch.count)
            .setWhen(now)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setStyle(style)
        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
            true
        }.getOrDefault(false)
    }

    private companion object {
        const val CHANNEL_ID = "new_stories"
        const val NOTIFICATION_ID = 4101
        const val MAX_STORIES = 20
        const val MAX_LINE_LENGTH = 100
        const val MILLIS_PER_MINUTE = 60_000L
        const val ALERT_WINDOW_MILLIS = 24L * 60 * 60 * 1000
    }
}

/** The story a notification opens, for the tests that check the stored id travels. */
internal fun alertIntentUri(story: AlertStory): String =
    "$SHORTCUT_SCHEME://article/${story.articleId}"
