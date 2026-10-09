package xyz.navinda.ceylonnews.data.paging

import java.io.IOException
import xyz.navinda.ceylonnews.data.network.ApiError
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.HealthDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourcesEnvelope

/** A hand-written v2 API used by the paging tests, with no network involved. */
class FakeCeylonNewsApi : CeylonNewsApi {
    var response: ListEnvelope<ArticleDto> = ListEnvelope()
    var searchResponse: ListEnvelope<ArticleDto> = ListEnvelope()
    var sourcesResponse: SourcesEnvelope = SourcesEnvelope()
    var sourceFailure: IOException? = null
    var failure: ApiError? = null
    val requestedCursors = mutableListOf<String?>()
    val requestedCacheControls = mutableListOf<String?>()
    val requestedQueries = mutableListOf<String>()
    val requestedLanguages = mutableListOf<String?>()
    val requestedSourceIds = mutableListOf<List<String>>()
    val requestedSourceLanguages = mutableListOf<String?>()
    val requestedSourceCacheControls = mutableListOf<String?>()

    override suspend fun feed(
        cursor: String?,
        pageSize: Int,
        language: String?,
        sourceIds: String?,
        since: String?,
        includeExcerpt: Boolean,
        cacheControl: String?
    ): ListEnvelope<ArticleDto> {
        requestedCursors += cursor
        requestedCacheControls += cacheControl
        failure?.let { throw it }
        return response
    }

    override suspend fun article(
        id: String,
        includeContentText: Boolean,
        cacheControl: String?
    ): ArticleDetailDto = error("article is not used in these tests")

    override suspend fun related(
        id: String,
        limit: Int,
        language: String?,
        cacheControl: String?
    ): ListEnvelope<ArticleDto> = error("related is not used in these tests")

    override suspend fun recent(
        sourceId: String?,
        language: String?,
        pageSize: Int,
        cacheControl: String?
    ): ListEnvelope<ArticleDto> = error("recent is not used in these tests")

    override suspend fun search(
        query: String,
        cursor: String?,
        pageSize: Int,
        language: String?,
        sourceIds: String?,
        cacheControl: String?
    ): ListEnvelope<ArticleDto> {
        requestedQueries += query
        requestedCursors += cursor
        requestedLanguages += language
        requestedSourceIds += sourceIds?.split(",") ?: emptyList()
        return searchResponse
    }

    override suspend fun sources(
        language: String?,
        cacheControl: String?
    ): SourcesEnvelope {
        requestedSourceLanguages += language
        requestedSourceCacheControls += cacheControl
        sourceFailure?.let { throw it }
        return sourcesResponse
    }

    override suspend fun health(): HealthDto = error("health is not used in these tests")
}
