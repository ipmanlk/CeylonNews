package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/** Temporary skip cache for articles that failed a content gate. */
@Entity(tableName = "rejected_urls", indices = [Index(value = ["expires_at"])])
data class RejectedUrlEntity(
    @androidx.room3.PrimaryKey
    @ColumnInfo(name = "normalized_url") val normalizedUrl: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "language") val language: String,
    @ColumnInfo(name = "reason") val reason: String,
    @ColumnInfo(name = "expires_at") val expiresAt: Long
)
