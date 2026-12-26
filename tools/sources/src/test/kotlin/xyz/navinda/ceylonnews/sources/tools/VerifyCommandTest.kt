package xyz.navinda.ceylonnews.sources.tools

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader

class VerifyCommandTest {
    private val publishedAt = "2026-12-26T06:00:00Z"
    private val key = TestReleaseKey()

    @Test
    fun `a bundle and signature on a local server pass and are read in the app's order`() {
        val sources = TestSources.withPublishers("newswire")
        val digest = publish(sources, 1)
        val server = BundleServer(sources.resolve("dist"))
        val result = verify(sources, server.origin)

        assertTrue(result.text, result.ok)
        assertTrue(result.text, "PASS verify" in result.text)
        assertTrue(result.text, "Version 1" in result.text)
        assertEquals(
            listOf("/bundle.json", "/signatures/$digest.sig"),
            server.paths
        )
    }

    @Test
    fun `a changed byte fails before the publish log is compared`() {
        val sources = TestSources.withPublishers("newswire")
        val bundle = sources.resolve("dist/bundle.json")
        val digest = publish(sources, 1)
        val changed = bundle.readBytes().also { bytes ->
            bytes[bytes.lastIndex - 2] = if (bytes[bytes.lastIndex - 2] == '0'.code.toByte()) {
                '1'.code.toByte()
            } else {
                '0'.code.toByte()
            }
        }
        val signature = sources.resolve("dist/bundle.sig").readBytes()
        val server = BundleServer(
            root = sources.resolve("dist"),
            override = { path ->
                when {
                    path == "/bundle.json" -> changed
                    path.startsWith("/signatures/") -> signature
                    else -> null
                }
            }
        )

        val result = verify(sources, server.origin)

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "does not match the bundle bytes" in result.text)
        assertTrue(result.text, "sha256" in result.text)
        assertEquals("/bundle.json", server.paths.first())
        assertFalse(server.paths.contains("/signatures/$digest.sig"))
    }

    @Test
    fun `a missing signature fails and says what to upload`() {
        val sources = TestSources.withPublishers("newswire")
        publish(sources, 1)
        val server = BundleServer(sources.resolve("dist"), dropSignatures = true)

        val result = verify(sources, server.origin)

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "signature is missing" in result.text)
        assertTrue(result.text, "signatures folder" in result.text)
    }

    @Test
    fun `an older version fails and names the newest one`() {
        val sources = TestSources.withPublishers("newswire")
        val signer = TestBundleSigner(sources, key)
        val old = signer.sign(1, publishedAt, sources.resolve("dist"))
        assertTrue(old)
        val oldBytes = sources.resolve("dist/bundle.json").readBytes()
        val oldDigest = CorpusFiles.sha256(oldBytes)
        assertTrue(signer.sign(2, publishedAt, sources.resolve("dist")))
        val newDigest = CorpusFiles.sha256(sources.resolve("dist/bundle.json").readBytes())
        PublishLog(sources.resolve("published.json")).write(
            listOf(
                PublishEntry(1, oldDigest, publishedAt, "first release"),
                PublishEntry(2, newDigest, publishedAt, "second release")
            )
        )
        sources.resolve("dist/bundle.json").writeBytes(oldBytes)
        sources.resolve("dist/bundle.sig").writeBytes(key.sign(oldBytes))
        sources.resolve("dist/signatures/$oldDigest.sig").writeBytes(key.sign(oldBytes))
        val server = BundleServer(sources.resolve("dist"))

        val result = verify(sources, server.origin)

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "newest published version is 2" in result.text)
    }

    @Test
    fun `a bundle outside the publish log fails`() {
        val sources = TestSources.withPublishers("newswire")
        publish(sources, 1)
        val server = BundleServer(sources.resolve("dist"))

        val result = verify(sources, server.origin, log = emptyList())

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "not in sources/published.json" in result.text)
    }

    @Test
    fun `a checksum that disagrees with the log fails`() {
        val sources = TestSources.withPublishers("newswire")
        publish(sources, 1)
        val server = BundleServer(sources.resolve("dist"))
        val wrong = "0".repeat(64)

        val result = verify(
            sources,
            server.origin,
            log = listOf(PublishEntry(1, wrong, publishedAt, "test release"))
        )

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "publish log records" in result.text)
        assertTrue(result.text, "upload sources/dist/bundle.json unchanged" in result.text)
    }

    @Test
    fun `a host redirect fails because the app never follows it`() {
        val sources = TestSources.withPublishers("newswire")
        publish(sources, 1)
        val server = BundleServer(sources.resolve("dist"), redirectBundle = "/elsewhere")

        val result = verify(sources, server.origin)

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "redirect" in result.text)
        assertTrue(result.text, "never follows redirects" in result.text)
    }

    @Test
    fun `long caching passes with a warning`() {
        val sources = TestSources.withPublishers("newswire")
        publish(sources, 1)
        val server = BundleServer(
            root = sources.resolve("dist"),
            cacheControl = "public, max-age=86400"
        )

        val result = verify(sources, server.origin)

        assertTrue(result.text, result.ok)
        assertTrue(result.text, "warning:" in result.text)
        assertTrue(result.text, "1440 minute" in result.text)
    }

    @Test
    fun `a remote HTTP address is refused unless it is a local test`() {
        val sources = TestSources.withPublishers("newswire")
        publish(sources, 1)
        val result = verify(
            sources,
            "http://127.0.0.1:9/recipes",
            allowLocal = false
        )

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "HTTPS" in result.text)
    }

    private fun publish(sources: File, version: Int): String {
        val signer = TestBundleSigner(sources, key)
        assertTrue(signer.sign(version, publishedAt, sources.resolve("dist")))
        val bytes = sources.resolve("dist/bundle.json").readBytes()
        val digest = CorpusFiles.sha256(bytes)
        PublishLog(sources.resolve("published.json")).write(
            listOf(PublishEntry(version, digest, publishedAt, "test release"))
        )
        return digest
    }

    private fun verify(
        sources: File,
        address: String,
        allowLocal: Boolean = true,
        log: List<PublishEntry>? = null
    ): Result {
        if (log != null) PublishLog(sources.resolve("published.json")).write(log)
        val out = CapturedOutput()
        val ok = VerifyCommand(
            sources = sources,
            out = out.stream,
            client = verifyClient(allowLocal),
            reader = BundleReader(key.trustedKeys),
            allowLocal = allowLocal
        ).run(address)
        return Result(ok, out.text())
    }

    private data class Result(val ok: Boolean, val text: String)

    private class CapturedOutput {
        private val bytes = ByteArrayOutputStream()
        val stream = PrintStream(bytes, true, Charsets.UTF_8)

        fun text(): String = bytes.toString(Charsets.UTF_8)
    }

    /** A local server for the dist folder, with the faults a real host can have. */
    private class BundleServer(
        private val root: File,
        private val dropSignatures: Boolean = false,
        private val redirectBundle: String? = null,
        private val cacheControl: String? = null,
        private val override: ((String) -> ByteArray?)? = null
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val recorded = mutableListOf<String>()
        val paths: List<String> get() = synchronized(recorded) { recorded.toList() }
        val origin: String get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { exchange ->
                try {
                    answer(exchange)
                } catch (error: Exception) {
                    send(exchange, 500, "error: ${error.message}\n")
                }
            }
            server.executor = Executors.newCachedThreadPool()
            server.start()
        }

        private fun answer(exchange: HttpExchange) {
            val path = exchange.requestURI.path
            synchronized(recorded) { recorded += path }
            if (redirectBundle != null && path == "/bundle.json") {
                exchange.responseHeaders.add("Location", redirectBundle)
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
                return
            }
            if (dropSignatures && path.startsWith("/signatures/")) {
                send(exchange, 404, "not found\n")
                return
            }
            val custom = override?.invoke(path)
            val file = root.resolve(path.removePrefix("/"))
            val bytes = custom ?: if (file.isFile) file.readBytes() else null
            if (bytes == null) {
                send(exchange, 404, "not found\n")
                return
            }
            if (cacheControl != null && path == "/bundle.json") {
                exchange.responseHeaders.add("Cache-Control", cacheControl)
            }
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        private fun send(exchange: HttpExchange, code: Int, text: String) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/plain")
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        override fun close() {
            server.stop(0)
        }
    }
}
