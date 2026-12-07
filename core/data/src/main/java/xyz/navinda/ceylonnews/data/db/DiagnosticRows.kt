package xyz.navinda.ceylonnews.data.db

import androidx.room3.ColumnInfo

data class DiagnosticCount(val name: String, @ColumnInfo(name = "total") val count: Int)

data class TimestampDiagnostic(
    @ColumnInfo(name = "source_id") val sourceId: String,
    val language: String,
    @ColumnInfo(name = "published_raw") val publishedRaw: String?,
    @ColumnInfo(name = "time_status") val timeStatus: String,
    @ColumnInfo(name = "time_source") val timeSource: String?
)

data class ExtractionDiagnosticCount(
    @ColumnInfo(name = "source_id") val sourceId: String,
    val language: String,
    @ColumnInfo(name = "outcome") val outcome: String,
    @ColumnInfo(name = "total") val count: Int
)
