package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Daily archive budget for one publisher. The counter is shared by every
 * language and every entry point, so two languages of the same publisher
 * cannot double the request allowance.
 */
@Entity(tableName = "source_quota")
data class SourceQuotaEntity(
    @PrimaryKey
    @ColumnInfo(name = "source_id")
    val sourceId: String,
    @ColumnInfo(name = "day")
    val day: Int,
    @ColumnInfo(name = "attempts")
    val attempts: Int
)
