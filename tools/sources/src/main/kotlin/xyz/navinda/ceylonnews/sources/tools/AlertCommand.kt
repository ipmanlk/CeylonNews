package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import java.util.concurrent.TimeUnit

internal const val ALERT_COMMAND_ENV = "SOURCES_ALERT_CMD"

/**
 * Sends one alert by running the configured command with the message as its final
 * argument. The command string is split into words without a shell, so text in the
 * message is always data and never shell code. Without a command nothing is sent, and
 * the result is false so the alert is not recorded as sent.
 */
internal class AlertCommand(
    private val out: PrintStream,
    private val command: String? = System.getenv(ALERT_COMMAND_ENV),
    private val timeoutSeconds: Long = 60
) {
    fun send(alert: NightlyAlert): Boolean {
        val text = singleLine(alert.message)
        out.println(text)
        val configured = command?.trim().orEmpty()
        if (configured.isEmpty()) {
            out.println(
                "No alert was sent: $ALERT_COMMAND_ENV is not set. Nothing is recorded " +
                    "as sent, so a later run with the variable set can still alert."
            )
            return false
        }
        val words = try {
            splitAlertCommand(configured)
        } catch (error: IllegalArgumentException) {
            out.println("alert command not run: ${error.message}")
            return false
        }
        if (words.isEmpty()) {
            out.println("alert command not run: the command is empty")
            return false
        }
        return try {
            val process = ProcessBuilder(words + text)
                .redirectErrorStream(true)
                .start()
            runCatching { process.outputStream.close() }
            val captured = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                        val buffer = CharArray(2048)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            synchronized(captured) {
                                captured.append(buffer, 0, read)
                            }
                        }
                    }
                }
            }
            reader.isDaemon = true
            reader.start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
                reader.join(1000)
                out.println(
                    "alert command timed out after ${timeoutSeconds}s and was stopped"
                )
                return false
            }
            reader.join(2000)
            val code = process.exitValue()
            if (code == 0) {
                true
            } else {
                val detail = synchronized(captured) { captured.toString().trim() }
                val suffix = if (detail.isEmpty()) "" else ": $detail"
                out.println("alert command failed with exit $code$suffix")
                false
            }
        } catch (error: Exception) {
            out.println(
                "alert command could not run: " +
                    (error.message ?: error.javaClass.simpleName)
            )
            false
        }
    }
}

/** Splits a command string on whitespace, honoring single and double quotes. */
internal fun splitAlertCommand(command: String): List<String> {
    val words = mutableListOf<String>()
    val current = StringBuilder()
    var single = false
    var double = false
    var escaped = false
    var started = false
    for (character in command) {
        when {
            escaped -> {
                current.append(character)
                escaped = false
                started = true
            }

            single -> {
                if (character == '\'') single = false else current.append(character)
            }

            double -> when (character) {
                '"' -> double = false
                '\\' -> escaped = true
                else -> current.append(character)
            }

            character == '\'' -> {
                single = true
                started = true
            }

            character == '"' -> {
                double = true
                started = true
            }

            character == '\\' -> {
                escaped = true
                started = true
            }

            character.isWhitespace() -> if (started) {
                words += current.toString()
                current.clear()
                started = false
            }

            else -> {
                current.append(character)
                started = true
            }
        }
    }
    if (escaped) throw IllegalArgumentException("alert command ends with a backslash")
    if (single || double) throw IllegalArgumentException("alert command has an unclosed quote")
    if (started) words += current.toString()
    return words
}

private fun singleLine(message: String): String =
    message.map { character ->
        if (character == '\r' || character == '\n' || character == '\t') ' ' else character
    }.joinToString("").trim()
