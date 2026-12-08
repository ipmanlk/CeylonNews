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
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.nav.SHORTCUT_SCHEME
import xyz.navinda.ceylonnews.platform.AppForegroundTracker

/** Posts one grouped new-story notification after a background refresh. */
@Singleton
class NewStoryNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val feedRepository: FeedRepository,
    private val settings: SettingsRepository,
    private val foreground: AppForegroundTracker,
    private val clock: Clock
) {
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_description)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun cancel() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    suspend fun notifyIfEnabled(language: String) {
        val current = settings.current()
        if (!current.newStoryAlerts) return
        val sourceIds = current.sourcesFor(language)?.toSet()
        val now = clock.nowMillis()
        if (foreground.isForeground) {
            settings.advanceNotificationCursor(now)
            return
        }
        if (!canPost()) return
        val interval = current.alertIntervalMinutes
        if (interval > 0 && current.lastAlertAt > 0 &&
            now - current.lastAlertAt < interval * MILLIS_PER_MINUTE
        ) {
            return
        }
        val stories = feedRepository.newFeedStories(
            language = language,
            sourceIds = sourceIds,
            after = current.notificationCursorAt,
            limit = MAX_STORIES
        )
        val count = feedRepository.newFeedStoryCount(
            language = language,
            sourceIds = sourceIds,
            after = current.notificationCursorAt
        )
        val newest = feedRepository.newestFeedFirstSeen(
            language = language,
            sourceIds = sourceIds,
            after = current.notificationCursorAt
        ) ?: return
        if (stories.isEmpty() || count == 0) return
        if (post(stories, count, now)) {
            settings.recordNotification(newest, now)
        }
    }

    private fun canPost(): Boolean {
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

    private fun post(stories: List<ArticleEntity>, count: Int, now: Long): Boolean {
        val title = context.resources.getQuantityString(
            R.plurals.notification_new_stories_title,
            count,
            count
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                data = "$SHORTCUT_SCHEME://new-stories".toUri()
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val style = NotificationCompat.InboxStyle()
        style.setBigContentTitle(title)
        stories.take(3).forEach { story ->
            style.addLine(story.title.take(MAX_LINE_LENGTH))
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notification_new_stories_text))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setNumber(count)
            .setWhen(now)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setStyle(style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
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
    }
}
