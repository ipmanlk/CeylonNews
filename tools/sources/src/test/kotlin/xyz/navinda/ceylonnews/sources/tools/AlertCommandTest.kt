package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertCommandTest {
    @Test
    fun `command words honor quotes without a shell`() {
        assertEquals(
            listOf("notify-send", "Ceylon News", "a b", "plain"),
            splitAlertCommand("notify-send 'Ceylon News' \"a b\" plain")
        )
        assertEquals(
            listOf("mail", "user@example.test", "-s"),
            splitAlertCommand("mail user@example.test -s")
        )
    }

    @Test
    fun `unclosed quotes and a trailing backslash are refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            splitAlertCommand("notify-send 'Ceylon News")
        }
        assertThrows(IllegalArgumentException::class.java) {
            splitAlertCommand("notify-send \"Ceylon")
        }
        assertThrows(IllegalArgumentException::class.java) {
            splitAlertCommand("notify-send foo\\")
        }
    }

    @Test
    fun `an unset command prints the message and is not counted as sent`() {
        val output = ByteArrayOutputStream()
        val out = PrintStream(output, true, StandardCharsets.UTF_8)
        val sent = AlertCommand(out, command = null).send(
            NightlyAlert(
                kind = NightlyAlertKind.PROBLEM,
                message = "Ceylon News nightly check: alpha/en - latest (main): no items. " +
                    "Run: make sources-try ID=alpha/en"
            )
        )
        assertFalse(sent)
        val text = output.toString(StandardCharsets.UTF_8)
        assertEquals(
            listOf(
                "Ceylon News nightly check: alpha/en - latest (main): no items. " +
                    "Run: make sources-try ID=alpha/en",
                "No alert was sent: SOURCES_ALERT_CMD is not set. Nothing is recorded as " +
                    "sent, so a later run with the variable set can still alert."
            ),
            text.lines().filter { it.isNotEmpty() }
        )
    }

    @Test
    fun `the message is one argument and is never run as shell code`() {
        val directory = Files.createTempDirectory("alert-test").toFile()
        val captured = File(directory, "message.txt")
        val marker = File(directory, "marker-should-not-exist")
        val script = File(directory, "capture.sh")
        script.writeText(
            "#!/bin/sh\n" +
                "printf '%s\\n%s\\n' \"\$#\" \"\$1\" > '${captured.absolutePath}'\n",
            Charsets.UTF_8
        )
        script.setExecutable(true)
        val output = ByteArrayOutputStream()
        val out = PrintStream(output, true, StandardCharsets.UTF_8)
        val message = "Ceylon News nightly check: alpha/en - latest (main): no items. " +
            "Run: make sources-try ID=alpha/en \$(touch ${marker.absolutePath}) 'quoted'"
        val sent = AlertCommand(out, command = "'${script.absolutePath}'").send(
            NightlyAlert(kind = NightlyAlertKind.PROBLEM, message = message)
        )
        assertTrue(output.toString(StandardCharsets.UTF_8), sent)
        assertFalse(marker.exists())
        val lines = captured.readLines(Charsets.UTF_8)
        assertEquals("1", lines[0])
        assertEquals(message, lines[1])
    }

    @Test
    fun `a non-zero exit reports failure so the alert is retried`() {
        val output = ByteArrayOutputStream()
        val out = PrintStream(output, true, StandardCharsets.UTF_8)
        val sent = AlertCommand(out, command = "/bin/sh -c 'exit 7'").send(
            NightlyAlert(kind = NightlyAlertKind.PROBLEM, message = "one line")
        )
        assertFalse(sent)
        val text = output.toString(StandardCharsets.UTF_8)
        assertTrue(text, text.contains("alert command failed with exit 7"))
    }
}
