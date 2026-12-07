package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/** Durable refresh schedule and feed validators for one source language. */
@Entity(
    tableName = "source_state",
    primaryKeys = ["source_id", "language"],
    indices = [Index(value = ["next_due_at"])]
)
data class SourceStateEntity(
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "language") val language: String,
    @ColumnInfo(name = "etag") val etag: String? = null,
    @ColumnInfo(name = "last_modified") val lastModified: String? = null,
    @ColumnInfo(name = "next_due_at", defaultValue = "0") val nextDueAt: Long = 0,
    @ColumnInfo(name = "failure_count", defaultValue = "0") val failureCount: Int = 0,
    @ColumnInfo(name = "last_success_at") val lastSuccessAt: Long? = null,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "lease_owner") val leaseOwner: String? = null,
    @ColumnInfo(name = "lease_until") val leaseUntil: Long? = null,
    @ColumnInfo(name = "discovered_count", defaultValue = "0") val discoveredCount: Int = 0,
    @ColumnInfo(name = "accepted_count", defaultValue = "0") val acceptedCount: Int = 0,
    @ColumnInfo(name = "transfer_bytes", defaultValue = "0") val transferBytes: Long = 0,
    @ColumnInfo(name = "archive_type") val archiveType: String? = null,
    @ColumnInfo(name = "archive_config_hash") val archiveConfigHash: String? = null,
    @ColumnInfo(name = "depth_cursor_at") val depthCursorAt: Long? = null,
    @ColumnInfo(name = "depth_token") val depthToken: String? = null,
    @ColumnInfo(name = "depth_exhausted", defaultValue = "0") val depthExhausted: Boolean = false,
    @ColumnInfo(name = "archive_last_run_at") val archiveLastRunAt: Long? = null,
    @ColumnInfo(name = "archive_failures", defaultValue = "0") val archiveFailures: Int = 0,
    @ColumnInfo(name = "gap_state", defaultValue = "'none'") val gapState: String = "none",
    @ColumnInfo(name = "gap_reason") val gapReason: String? = null,
    @ColumnInfo(name = "gap_target_at") val gapTargetAt: Long? = null,
    @ColumnInfo(name = "gap_cursor_token") val gapCursorToken: String? = null,
    @ColumnInfo(name = "head_urls") val headUrls: String? = null,
    @ColumnInfo(name = "head_newest_at") val headNewestAt: Long? = null,
    @ColumnInfo(name = "archive_empty_pages", defaultValue = "0") val archiveEmptyPages: Int = 0,
    @ColumnInfo(name = "gap_stop_urls") val gapStopUrls: String? = null
)
