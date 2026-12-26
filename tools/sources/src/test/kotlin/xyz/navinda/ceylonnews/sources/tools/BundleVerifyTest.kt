package xyz.navinda.ceylonnews.sources.tools

import java.nio.file.Files
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.sources.BundleBuild
import xyz.navinda.ceylonnews.sources.SourcesTool

class BundleVerifyTest {
    private val publishedAt = "2026-12-26T06:00:00Z"
    private val key = TestReleaseKey()

    @Test
    fun `the release bundle command accepts an exact signature with a pinned spare key`() {
        val directory = Files.createTempDirectory("bundle-verify").toFile()
        val built = BundleBuild(TestSources.withPublishers("newswire"))
            .build(1, key.keyId, publishedAt)
        val bytes = built.text.toByteArray(Charsets.UTF_8)
        val bundle = directory.resolve("bundle.json").apply { writeBytes(bytes) }
        val signature = directory.resolve("bundle.sig").apply { writeBytes(key.sign(bytes)) }

        SourcesTool.main(
            arrayOf(
                "verify-bundle",
                bundle.path,
                signature.path,
                key.keyId,
                key.trustedKeys.getValue(key.keyId)
            )
        )
    }

    @Test
    fun `a changed bundle byte is refused by the release signature check`() {
        val directory = Files.createTempDirectory("bundle-verify-bad").toFile()
        val built = BundleBuild(TestSources.withPublishers("newswire"))
            .build(1, key.keyId, publishedAt)
        val bytes = built.text.toByteArray(Charsets.UTF_8)
        val signatureBytes = key.sign(bytes)
        bytes[bytes.size / 2] = if (bytes[bytes.size / 2] == '0'.code.toByte()) {
            '1'.code.toByte()
        } else {
            '0'.code.toByte()
        }
        val bundle = directory.resolve("bundle.json").apply { writeBytes(bytes) }
        val signature = directory.resolve("bundle.sig").apply { writeBytes(signatureBytes) }

        val error = assertThrows(IllegalArgumentException::class.java) {
            SourcesTool.main(
                arrayOf(
                    "verify-bundle",
                    bundle.path,
                    signature.path,
                    key.keyId,
                    key.trustedKeys.getValue(key.keyId)
                )
            )
        }
        assertTrue(error.message.orEmpty(), "does not match" in error.message.orEmpty())
    }
}
