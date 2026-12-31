package xyz.navinda.ceylonnews.data.catalog

/** A point an interrupted install reaches, used by tests to stop between the steps. */
internal enum class CatalogStep {
    BUNDLE_WRITTEN,
    DOWNLOAD_RECORDED,
    ACTIVATION_STARTED,
    ACTIVATION_COMMITTED
}

internal fun interface CatalogStepListener {
    fun reached(step: CatalogStep)
}

internal val NoCatalogStep = CatalogStepListener { }
