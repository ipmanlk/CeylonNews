package xyz.navinda.ceylonnews.data.network

import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.HealthDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourcesEnvelope

/** The read-only v2 surface the app uses. */
interface CeylonNewsApi {
    @GET("api/v2/articles")
    suspend fun feed(
        @Query("cursor") cursor: String? = null,
        @Query("page_size") pageSize: Int = 20,
        @Query("language") language: String? = null,
        @Query("source_ids") sourceIds: String? = null,
        @Query("since") since: String? = null,
        @Query("include_excerpt") includeExcerpt: Boolean = true,
        @Header("Cache-Control") cacheControl: String? = null
    ): ListEnvelope<ArticleDto>

    @GET("api/v2/articles/{id}")
    suspend fun article(
        @Path("id") id: String,
        @Query("include_content_text") includeContentText: Boolean = false,
        @Header("Cache-Control") cacheControl: String? = null
    ): ArticleDetailDto

    @GET("api/v2/articles/{id}/related")
    suspend fun related(
        @Path("id") id: String,
        @Query("limit") limit: Int = 6,
        @Query("language") language: String? = null,
        @Header("Cache-Control") cacheControl: String? = null
    ): ListEnvelope<ArticleDto>

    @GET("api/v2/articles/recent")
    suspend fun recent(
        @Query("source_id") sourceId: String? = null,
        @Query("language") language: String? = null,
        @Query("page_size") pageSize: Int = 20,
        @Header("Cache-Control") cacheControl: String? = null
    ): ListEnvelope<ArticleDto>

    @GET("api/v2/search")
    suspend fun search(
        @Query("q") query: String,
        @Query("cursor") cursor: String? = null,
        @Query("page_size") pageSize: Int = 20,
        @Query("language") language: String? = null,
        @Query("source_ids") sourceIds: String? = null,
        @Header("Cache-Control") cacheControl: String? = null
    ): ListEnvelope<ArticleDto>

    @GET("api/v2/sources")
    suspend fun sources(
        @Query("language") language: String? = null,
        @Header("Cache-Control") cacheControl: String? = null
    ): SourcesEnvelope

    @GET("api/v2/health")
    suspend fun health(): HealthDto
}
