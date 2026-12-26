package xyz.navinda.ceylonnews.data.catalog

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import xyz.navinda.ceylonnews.data.time.Clock

internal class MutableClock(var nowMillis: Long) : Clock {
    override fun nowMillis(): Long = nowMillis
}

/** A local update address that serves one signed bundle with optional validator handling. */
internal class AddressServer : Closeable {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile
    var bundleBytes: ByteArray? = null

    @Volatile
    var signatureBytes: ByteArray? = null

    @Volatile
    var etag: String? = null

    @Volatile
    var delayMillis: Long = 0

    @Volatile
    var bundleResponse: ((RecordedRequest) -> MockResponse)? = null

    @Volatile
    var signatureResponse: ((RecordedRequest) -> MockResponse)? = null

    var address: String = ""
        private set

    fun start(): AddressServer {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return respond(request)
            }
        }
        server.start()
        address = "http://127.0.0.1:${server.port}"
        return this
    }

    fun deliver(bundle: SignedBundle, etag: String? = null) {
        bundleBytes = bundle.bytes
        signatureBytes = bundle.signature
        this.etag = etag
    }

    private fun respond(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        if (path == "/bundle.json") {
            val override = bundleResponse
            if (override != null) return override(request)
            val bytes = bundleBytes ?: return notFound()
            val tag = etag
            if (tag != null && request.headers["If-None-Match"] == tag) {
                return builder().code(304).addHeader("ETag", tag).build()
            }
            val response = builder()
                .apply { if (tag != null) addHeader("ETag", tag) }
                .body(Buffer().write(bytes))
                .build()
            return response
        }
        if (path.startsWith("/signatures/")) {
            val override = signatureResponse
            if (override != null) return override(request)
            val bytes = signatureBytes ?: return notFound()
            return builder().body(Buffer().write(bytes)).build()
        }
        return notFound()
    }

    private fun builder(): MockResponse.Builder {
        val delay = delayMillis
        return MockResponse.Builder().apply {
            if (delay > 0) bodyDelay(delay, TimeUnit.MILLISECONDS)
        }
    }

    private fun notFound(): MockResponse = MockResponse.Builder().code(404).build()

    fun bundleRequests(): List<RecordedRequest> =
        requests.filter { it.url.encodedPath == "/bundle.json" }

    fun signatureRequests(): List<RecordedRequest> =
        requests.filter { it.url.encodedPath.startsWith("/signatures/") }

    override fun close() {
        server.close()
    }
}

/** A closed local port that refuses connections quickly. */
internal fun closedAddress(): String {
    val server = AddressServer().start()
    val address = server.address
    server.close()
    return address
}
