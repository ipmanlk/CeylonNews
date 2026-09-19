package xyz.navinda.ceylonnews.data.network

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** One JSON configuration for the app: lenient about fields we do not know. */
val CnJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

/**
 * Builds the v2 client. Requests reuse one disk cache so a revalidation can
 * answer from the cache, and every request identifies the app to the server.
 */
object CnApiClient {
    private const val CALL_TIMEOUT_SECONDS = 15L
    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 15L

    fun create(baseUrl: String, userAgent: String, cache: Cache?): CeylonNewsApi {
        val client = OkHttpClient.Builder()
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .cache(cache)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", userAgent)
                    .build()
                chain.proceed(request)
            }
            .build()

        val retrofit = Retrofit.Builder()
            .baseUrl(baseUrl.withTrailingSlash())
            .client(client)
            .addConverterFactory(CnJson.asConverterFactory("application/json".toMediaType()))
            .build()

        return retrofit.create(CeylonNewsApi::class.java)
    }

    private fun String.withTrailingSlash(): String = if (endsWith('/')) this else "$this/"
}
