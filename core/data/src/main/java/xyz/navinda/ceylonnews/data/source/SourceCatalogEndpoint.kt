package xyz.navinda.ceylonnews.data.source

/**
 * The hosted signed-catalog endpoint. Leave [BASE_URL] blank until the bundle
 * and its content-addressed signatures are published; the app then runs from
 * the bundle packaged in the APK and schedules no update work.
 */
object SourceCatalogEndpoint {
    const val BASE_URL: String = ""

    val enabled: Boolean get() = BASE_URL.isNotBlank()
}
