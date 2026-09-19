import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.testing.Test

// The build pins Kotlin and KSP above the versions AGP 9 ships with. Adding them
// to the buildscript classpath is the supported way to upgrade built-in Kotlin.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
        classpath("com.google.devtools.ksp:symbol-processing-gradle-plugin:${libs.versions.ksp.get()}")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.spotless) apply false
}

// One formatting configuration for every module, so ktlint runs the same way in
// all of them. The maximum line length lives in the checked-in .editorconfig.
subprojects {
    pluginManager.withPlugin("com.diffplug.spotless") {
        extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
            kotlin {
                target("src/**/*.kt")
                ktlint().editorConfigOverride(
                    mapOf(
                        "ktlint_code_style" to "android_studio",
                        "max_line_length" to "100",
                    ),
                )
            }
            kotlinGradle {
                target("*.gradle.kts")
                ktlint()
            }
        }
    }
}

// Robolectric reads JDK internals that are closed by default on JDK 17+. Opening
// the modules is the supported way to let the JVM tests run on JDK 21.
subprojects {
    tasks.withType<Test>().configureEach {
        jvmArgs(
            "--add-opens=java.base/java.io=ALL-UNNAMED",
            "--add-opens=java.base/java.lang=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
            "--add-opens=java.base/java.text=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
            "--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED",
        )
    }
}

// The project-specific rules no off-the-shelf tool covers: comments describe the
// current code in plain language and never point at planning documents, tickets,
// decisions, dates or authors; no legacy web platforms; coroutine and null-safety
// hygiene; and the Kotlin file-length budget. Function-length and nesting budgets
// stay review checks.
// The scanner walks the repository root, because it checks the Android sources
// and the Go backend together. Test sources are scanned for the comment rules as
// well, so a planning or ticket reference cannot hide in a test; the whole-line
// hygiene rules and the length budget stay limited to production code, because a
// test may legitimately use lateinit and run long.
val scannerRoot: File = rootProject.projectDir.parentFile
val scannerFiles: ConfigurableFileCollection = files(
    fileTree(scannerRoot) {
        include("mobile/**/*.kt")
        include("mobile/**/*.kts")
        include("api/**/*.go")
        exclude("mobile/**/build/**")
    },
)
val scannerAllowlist: File = scannerRoot.resolve("mobile/tools/source-rules.allow")

val verifySourceRules by tasks.registering {
    group = "verification"
    description = "Scans Kotlin and Go sources for the project's source-level rules."
    inputs.files(scannerFiles)
    inputs.file(scannerAllowlist)

    // The scan reads only these. Pinning them to locals keeps the action free of
    // references to the build script itself, which the configuration cache
    // cannot serialize.
    val scanRoot: File = scannerRoot
    val sources: FileCollection = scannerFiles
    val allowlistFile: File = scannerAllowlist

    doLast {
        fun allowlistPaths(): List<String> {
            if (!allowlistFile.exists()) return emptyList()
            return allowlistFile.readLines()
                .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
                .map { it.substringBefore("#").trim() }
                .filter { it.isNotEmpty() }
        }

        val allowlist = allowlistPaths()
        val reasonsMissing = allowlistFile.takeIf { it.exists() }?.readLines()
            ?.filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            ?.filterNot { it.contains("#") } ?: emptyList()

        val violations = mutableListOf<String>()

        fun report(relative: String, line: Int, rule: String) {
            if (allowlist.any { relative.contains(it) }) return
            violations += "$relative:$line: $rule"
        }

        // Rules that apply to the comment text only.
        val bannedInComments = mapOf(
            "unfinished-work marker" to Regex("""\b(TODO|FIXME|XXX|HACK)\b"""),
            "ticket-shaped reference" to Regex("""(?:[A-Z][A-Z0-9]{1,9}-\d+|#\d{3,}|GH-\d+|JIRA|\bPR #)"""),
            "ownership or date marker" to Regex("""(@author|@since|Added by|Created by|\b(19|20)\d{2}-\d{2}-\d{2}\b)"""),
            "planning reference" to Regex("""\bPlan:|\b[A-Z]{1,2}\d{1,3}\b|\.md\b|§"""),
        )
        // Rules that apply to the whole line.
        val bannedOnLine = mapOf(
            "legacy platform reference" to Regex("""\b(WebView|android\.webkit|androidx\.webkit|localStorage|serviceWorker|Capacitor)\b"""),
            "coroutine hygiene" to Regex("""\b(GlobalScope|runBlocking|Thread\.sleep)\b"""),
            "not-null assertion" to Regex("""(?<![!=])!!"""),
            "lateinit" to Regex("""\blateinit\b"""),
            "destructive migration" to Regex("""fallbackToDestructiveMigration"""),
        )

        fun commentText(line: String): String {
            val marker = line.indexOf("//")
            if (marker >= 0) return line.substring(marker + 2)
            val trimmed = line.trimStart()
            return if (trimmed.startsWith("*")) trimmed.removePrefix("*") else ""
        }

        // Whole-line rules run on code only. String literals are stripped so a
        // pattern inside one is not read as a violation, and the trailing comment
        // is dropped so explaining a rule never breaks it.
        fun codeText(line: String): String {
            val withoutTripleQuotes = line.replace(Regex("\"\"\".*?\"\"\""), "\"\"\"\"\"\"")
            val withoutStrings = withoutTripleQuotes.replace(Regex("\"(?:\\\\.|[^\"\\\\])*\""), "\"\"")
            return withoutStrings.substringBefore("//")
        }

        sources.files.filter { it.isFile }.sortedBy { it.path }.forEach { file ->
            val relative = file.relativeTo(scanRoot).path
            val isTest = relative.contains("/src/test/") ||
                relative.contains("/src/androidTest/") ||
                relative.endsWith("_test.go")
            val lines = file.readLines()
            lines.forEachIndexed { index, line ->
                val comment = commentText(line)
                bannedInComments.forEach { (rule, regex) ->
                    if (regex.containsMatchIn(comment)) report(relative, index + 1, rule)
                }
                if (!isTest) {
                    val code = codeText(line)
                    bannedOnLine.forEach { (rule, regex) ->
                        if (regex.containsMatchIn(code)) report(relative, index + 1, rule)
                    }
                }
            }
            // The length budget applies to production Kotlin files; a test file
            // is allowed to grow with the cases it covers.
            if (!isTest && relative.endsWith(".kt") && lines.size > 400) {
                report(relative, lines.size, "file length budget exceeded (max 400)")
            }
        }

        reasonsMissing.forEach {
            violations += "mobile/tools/source-rules.allow: entry is missing a human-readable reason: $it"
        }

        if (violations.isNotEmpty()) {
            val message = buildString {
                appendLine("verifySourceRules found ${violations.size} violation(s):")
                violations.sorted().forEach { appendLine("  $it") }
            }
            throw GradleException(message)
        }
    }
}
