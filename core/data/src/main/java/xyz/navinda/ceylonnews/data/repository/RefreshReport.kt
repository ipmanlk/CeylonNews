package xyz.navinda.ceylonnews.data.repository

data class RefreshReport(
    val sourcesVisited: Int,
    val sourcesSkipped: Int,
    val discovered: Int,
    val summariesStored: Int,
    val bodiesStored: Int,
    val rejected: Int,
    val failures: List<String>
)

internal data class SourceRefreshResult(
    val skipped: Boolean = false,
    val discovered: Int = 0,
    val summariesStored: Int = 0,
    val bodiesStored: Int = 0,
    val rejected: Int = 0,
    val failure: String? = null
)
