package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugPreviewKeyCommandTest {
    @Test
    fun `two generated preview key pairs differ and print only paths and id`() {
        val first = Files.createTempDirectory("preview-key-1").toFile()
        val second = Files.createTempDirectory("preview-key-2").toFile()
        val output = ByteArrayOutputStream()
        val command = DebugPreviewKeyCommand(PrintStream(output, true, Charsets.UTF_8))

        assertTrue(
            command.run(first.resolve("private.pem").path, first.resolve("public.pem").path, ID)
        )
        assertTrue(
            command.run(second.resolve("private.pem").path, second.resolve("public.pem").path, ID)
        )

        val publicFirst = first.resolve("public.pem").readText()
        val publicSecond = second.resolve("public.pem").readText()
        val privateFirst = first.resolve("private.pem").readBytes()
        val privateSecond = second.resolve("private.pem").readBytes()
        assertTrue(publicFirst.contains("BEGIN PUBLIC KEY"))
        assertTrue(publicFirst != publicSecond)
        assertFalse(privateFirst.contentEquals(privateSecond))
        val text = output.toString(Charsets.UTF_8)
        assertTrue(text, "Key id: $ID" in text)
        assertFalse(text, "BEGIN PRIVATE KEY" in text)
        assertFalse(text, "BEGIN PUBLIC KEY" in text)
    }

    @Test
    fun `an existing preview key pair is reused`() {
        val directory = Files.createTempDirectory("preview-key-reuse").toFile()
        val privatePath = directory.resolve("private.pem").path
        val publicPath = directory.resolve("public.pem").path
        val output = ByteArrayOutputStream()
        val command = DebugPreviewKeyCommand(PrintStream(output, true, Charsets.UTF_8))
        assertTrue(command.run(privatePath, publicPath, ID))
        val privateBefore = directory.resolve("private.pem").readBytes()
        val publicBefore = directory.resolve("public.pem").readText()

        assertTrue(command.run(privatePath, publicPath, ID))

        assertArrayEquals(privateBefore, directory.resolve("private.pem").readBytes())
        assertTrue(publicBefore == directory.resolve("public.pem").readText())
        assertTrue(output.toString(Charsets.UTF_8), "Reusing" in output.toString(Charsets.UTF_8))
    }

    @Test
    fun `a stale non Ed25519 preview key pair is replaced`() {
        val directory = Files.createTempDirectory("preview-key-stale").toFile()
        val privatePath = directory.resolve("private.pem").path
        val publicPath = directory.resolve("public.pem").path
        directory.resolve("private.pem").writeText("stale private key\n")
        directory.resolve("public.pem").writeText("stale public key\n")
        val output = ByteArrayOutputStream()

        val ok = DebugPreviewKeyCommand(PrintStream(output, true, Charsets.UTF_8))
            .run(privatePath, publicPath, ID)

        assertTrue(output.toString(Charsets.UTF_8), ok)
        assertTrue(directory.resolve("private.pem").readText().contains("BEGIN PRIVATE KEY"))
        assertTrue(directory.resolve("public.pem").readText().contains("BEGIN PUBLIC KEY"))
        assertFalse(output.toString(Charsets.UTF_8), "Reusing" in output.toString(Charsets.UTF_8))
    }

    @Test
    fun `an invalid preview key id is refused without writing files`() {
        val directory = Files.createTempDirectory("preview-key-invalid").toFile()
        val output = ByteArrayOutputStream()

        val ok = DebugPreviewKeyCommand(PrintStream(output, true, Charsets.UTF_8)).run(
            directory.resolve("private.pem").path,
            directory.resolve("public.pem").path,
            "not a key/id"
        )

        assertFalse(ok)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    private companion object {
        const val ID = "ceylonnews-debug-preview-ed25519-v1"
    }
}
