package xyz.navinda.ceylonnews.data.network

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Exercises the real HTTP path against a local server, so URL and error handling are pinned. */
class CeylonNewsApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: CeylonNewsApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = CnApiClient.create(server.url("/").toString(), "CeylonNews/test (Android 36)", null)
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `feed builds the query and passes the cursor through unchanged`() = runTest {
        server.enqueue(jsonEnvelope())

        api.feed(cursor = "opaque-cursor", pageSize = 10, language = "si", sourceIds = "a,b")

        val request = server.takeRequest()
        assertEquals("/api/v2/articles", request.url.encodedPath)
        assertEquals("opaque-cursor", request.url.queryParameter("cursor"))
        assertEquals("10", request.url.queryParameter("page_size"))
        assertEquals("si", request.url.queryParameter("language"))
        assertEquals("a,b", request.url.queryParameter("source_ids"))
    }

    @Test
    fun `a refresh asks the server to revalidate`() = runTest {
        server.enqueue(jsonEnvelope())

        api.feed(cacheControl = "no-cache")

        assertEquals("no-cache", server.takeRequest().headers["Cache-Control"])
    }

    @Test
    fun `a problem body becomes a typed error with its code and request id`() = runTest {
        server.enqueue(
            MockResponse.Builder()
                .code(400)
                .addHeader("Content-Type", "application/problem+json")
                .addHeader("X-Request-Id", "header-rid")
                .body(
                    """
                    {"type":"https://cnapi.navinda.me/problems/invalid-parameter",
                     "title":"Invalid parameter","status":400,
                     "detail":"page_size must be between 1 and 100",
                     "instance":"/api/v2/articles",
                     "code":"invalid_page_size","request_id":"body-rid"}
                    """.trimIndent()
                )
                .build()
        )

        val error = ApiCall.safe { api.feed(pageSize = 500) }.exceptionOrNull()

        assertTrue(error is ApiError.Http)
        error as ApiError.Http
        assertEquals(400, error.status)
        assertEquals("invalid_page_size", error.code)
        assertEquals("body-rid", error.requestId)
    }

    @Test
    fun `a missing problem body still keeps the request id header`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(503).addHeader("X-Request-Id", "header-rid").build()
        )

        val error = ApiCall.safe { api.health() }.exceptionOrNull()

        assertTrue(error is ApiError.Http)
        assertEquals("header-rid", (error as ApiError.Http).requestId)
    }

    private fun jsonEnvelope() = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body("""{"items":[],"next_cursor":null,"has_more":false}""")
        .build()
}
