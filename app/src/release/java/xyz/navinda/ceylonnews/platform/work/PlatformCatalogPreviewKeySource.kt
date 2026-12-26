package xyz.navinda.ceylonnews.platform.work

import android.content.Context

/** The release variant never reads a preview key asset. */
internal object PlatformCatalogPreviewKeySource {
    fun create(context: Context): CatalogPreviewKeySource = ReleaseCatalogPreviewKeySource
}
