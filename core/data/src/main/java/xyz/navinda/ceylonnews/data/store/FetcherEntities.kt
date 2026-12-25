package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/** A publisher host's pause and the number of history requests it took today. */
@Entity(tableName = "host_state")
data class HostStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "host")
    val host: String,
    @ColumnInfo(name = "paused_until")
    val pausedUntil: Long? = null,
    @ColumnInfo(name = "day")
    val day: Int? = null,
    @ColumnInfo(name = "history_requests")
    val historyRequests: Int = 0
)

/** The last robots.txt answer for a host, with when it started failing. */
@Entity(tableName = "robots")
data class RobotsEntity(
    @PrimaryKey
    @ColumnInfo(name = "host")
    val host: String,
    @ColumnInfo(name = "body")
    val body: String? = null,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long? = null,
    @ColumnInfo(name = "failing_since")
    val failingSince: Long? = null
)
