package xyz.navinda.ceylonnews.platform

import android.os.Build
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.createDefaultClient

/**
 * The client for images on screen. It introduces itself with the same name as the page
 * requests, so a publisher sees one app, and says which compact formats this phone reads,
 * so an image server can answer with a smaller file. Images may redirect to another host.
 */
internal fun imageClient(): OkHttpClient {
    val userAgent = HttpFetcher.DEFAULT_HEADERS.getValue("User-Agent")
    val formats = acceptedImageFormats(Build.VERSION.SDK_INT)
    return createDefaultClient().newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", userAgent)
                    .header("Accept", formats)
                    .build()
            )
        }
        .build()
}

internal fun acceptedImageFormats(sdk: Int): String =
    if (sdk >= Build.VERSION_CODES.S) {
        "image/avif,image/webp,image/*,*/*;q=0.8"
    } else {
        "image/webp,image/*,*/*;q=0.8"
    }
