package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import kotlin.system.exitProcess
import xyz.navinda.ceylonnews.ingest.config.SourceBundleTrustedKeys
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel

/**
 * The source fixing commands. Run through `tools/sources/run.sh`, which keeps the
 * classpath and the JVM limits in one place.
 */
internal object SourceTools {
    private const val USAGE = """Usage:
  tools/sources/run.sh try ID [URL]     run one recipe live and print every phase
  tools/sources/run.sh capture ID       save the pages a pipeline reads in corpus/
  tools/sources/run.sh test [ID]        compare saved pages with expected results
                                        pass ACCEPT=1 to replace the expected results
  tools/sources/run.sh read ID          print the saved articles' text, dates and images
  tools/sources/run.sh diff             list pipelines whose output changed
  tools/sources/run.sh walk ID [PAGES]  walk older pages and check order, dates,
                                        repeats, the end and every covers claim
  tools/sources/run.sh check [ID]       run latest, one history page and two articles
                                        for every pipeline that needs no browser
                                        pass --fresh to start the report again
  tools/sources/run.sh check --nightly  run today's check, compare with recent clean
                                        runs, alert after two bad nights and keep
                                        sixty daily reports
  tools/sources/run.sh robots [ID]      check every recipe address against robots.txt
  tools/sources/run.sh release          run the gates, sign a new version and write
                                        sources/dist/; pass --force, --dry-run,
                                        --reason="...", --url=https://...,
                                        --from=<earlier bundle.json>
  tools/sources/run.sh verify URL       download and check what a host offers, exactly
                                        as the app would; pass --local for a loopback
                                        test server over HTTP
  tools/sources/run.sh keygen PATH ID   make an ML-DSA-65 key pair; prints only the
                                        public key and writes the private key alone
  tools/sources/run.sh engine-level VERSION [LEVEL]
                                        record an app version's engine level (default 1)

Saved pages live in SOURCES_CORPUS (default <checkout>/corpus); only the
address, checksum and digest files under corpus/index/ are committed.
The check report is written one line at a time under SOURCES_CHECK_REPORT
(default <checkout>/corpus/check/report.jsonl), so a stop keeps finished lines."""

    suspend fun execute(args: Array<String>): Boolean {
        var root = File("").absoluteFile
        var index = 0
        if (args.isNotEmpty() && args[0] == "--root") {
            require(args.size >= 3) { USAGE }
            root = File(args[1]).absoluteFile
            index = 2
        }
        val command = args.getOrNull(index) ?: usage()
        val sources = root.resolve("sources")
        val corpus = Corpus(
            indexDirectory = root.resolve("corpus").resolve("index"),
            pagesDirectory = pagesDirectory(root)
        )
        val catalog = PipelineCatalog(sources)
        val out = System.out
        return when (command) {
            "try" -> {
                val id = args.getOrNull(index + 1) ?: usage("try needs a pipeline id")
                val url = args.getOrNull(index + 2)
                TryCommand(catalog, out).run(id, url)
            }

            "capture" -> {
                val id = args.getOrNull(index + 1) ?: usage("capture needs a pipeline id")
                CaptureCommand(catalog, corpus, out).run(id)
            }

            "test" -> {
                val rest = args.drop(index + 1)
                val accept = rest.any { it == "--accept" || it == "ACCEPT=1" }
                val id = rest.firstOrNull { !it.startsWith("-") && it != "ACCEPT=1" }
                TestCommand(catalog, corpus, out).run(
                    ids = id?.let(::listOf),
                    accept = accept
                )
            }

            "read" -> {
                val id = args.getOrNull(index + 1) ?: usage("read needs a pipeline id")
                ReadCommand(catalog, corpus, out).run(id)
            }

            "diff" -> DiffCommand(sources, root, out).run()

            "walk" -> {
                val id = args.getOrNull(index + 1) ?: usage("walk needs a pipeline id")
                val pagesText = args.getOrNull(index + 2)
                val pages = if (pagesText == null) {
                    3
                } else {
                    pagesText.toIntOrNull() ?: usage("PAGES must be a whole number")
                }
                WalkCommand(catalog, out).run(id, pages)
            }

            "check" -> {
                val rest = args.drop(index + 1)
                val nightly = rest.any { it == "--nightly" || it == "NIGHTLY=1" }
                if (nightly) {
                    val id = rest.firstOrNull { !it.startsWith("-") && it != "NIGHTLY=1" }
                    if (id != null) usage("nightly check covers every live pipeline; no id")
                    NightlyCommand(
                        catalog,
                        nightlyReports(root),
                        nightlyState(root),
                        out
                    ).run(client = ::liveClient)
                } else {
                    val fresh = rest.any { it == "--fresh" || it == "FRESH=1" }
                    val id = rest.firstOrNull { !it.startsWith("-") && it != "FRESH=1" }
                    CheckCommand(catalog, checkReport(root), out).run(
                        ids = id?.let(::listOf) ?: catalog.ids(),
                        fresh = fresh,
                        client = ::liveClient
                    )
                }
            }

            "robots" -> {
                val id = args.getOrNull(index + 1)
                RobotsCommand(catalog, corpus, out).run(id?.let(::listOf))
            }

            "release" -> {
                val rest = args.drop(index + 1)
                val reason = inlineOption(rest, "--reason")
                    ?: System.getenv("REASON")?.trim()?.takeIf { it.isNotEmpty() }
                ReleaseCommand(root, sources, catalog, corpus, out).run(
                    force = rest.any { it == "--force" },
                    reasonArgument = reason,
                    address = inlineOption(rest, "--url"),
                    dryRun = rest.any { it == "--dry-run" },
                    fromArgument = inlineOption(rest, "--from")
                )
            }

            "verify" -> {
                val address = args.getOrNull(index + 1) ?: usage("verify needs an address")
                val local = args.drop(index + 1).any { it == "--local" }
                val trustedKeys = SourceBundleTrustedKeys.keys(
                    System.getenv("SOURCE_BUNDLE_SPARE_KEY_ID"),
                    System.getenv("SOURCE_BUNDLE_SPARE_PUBLIC_KEY")
                )
                VerifyCommand(
                    sources = sources,
                    out = out,
                    client = verifyClient(local),
                    reader = BundleReader(trustedKeys),
                    allowLocal = local
                ).run(address)
            }

            "keygen" -> {
                val privatePath = args.getOrNull(index + 1)
                    ?: usage("keygen needs a path for the private key")
                val keyId = args.getOrNull(index + 2)
                    ?: usage("keygen needs a key id")
                KeygenCommand(out).run(privatePath, keyId)
            }

            "engine-level" -> {
                val version = args.getOrNull(index + 1)
                    ?: usage("engine-level needs an app version, for example 11.0.1")
                val levelText = args.getOrNull(index + 2)
                val level = if (levelText == null) {
                    EngineLevel.CURRENT
                } else {
                    levelText.toIntOrNull() ?: usage("LEVEL must be a whole number")
                }
                EngineLevels(sources.resolve("engine-levels.json")).record(version, level)
                out.println("App version ${version.trim()} uses engine level $level.")
                true
            }

            else -> usage("unknown command $command")
        }
    }

    private fun pagesDirectory(root: File): File {
        val shared = System.getenv("SOURCES_CORPUS")?.trim().orEmpty()
        return if (shared.isEmpty()) root.resolve("corpus") else File(shared).absoluteFile
    }

    private fun checkReport(root: File): File {
        val shared = System.getenv("SOURCES_CHECK_REPORT")?.trim().orEmpty()
        return if (shared.isEmpty()) {
            root.resolve("corpus").resolve("check").resolve("report.jsonl")
        } else {
            File(shared).absoluteFile
        }
    }

    private fun nightlyReports(root: File): File {
        val configured = System.getenv("SOURCES_NIGHTLY_DIR")?.trim().orEmpty()
        return if (configured.isEmpty()) {
            root.resolve("corpus").resolve("check").resolve("nightly")
        } else {
            File(configured).absoluteFile
        }
    }

    private fun nightlyState(root: File): File {
        val configured = System.getenv("SOURCES_NIGHTLY_STATE")?.trim().orEmpty()
        return if (configured.isEmpty()) {
            root.resolve("corpus").resolve("check").resolve("nightly-state.json")
        } else {
            File(configured).absoluteFile
        }
    }

    private fun inlineOption(args: List<String>, name: String): String? =
        args.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("$name=")
            ?.takeIf { it.isNotBlank() }

    private fun usage(message: String? = null): Nothing {
        if (message != null) System.err.println(message)
        System.err.println(USAGE)
        exitProcess(2)
    }
}

suspend fun main(args: Array<String>) {
    exitProcess(if (SourceTools.execute(args)) 0 else 1)
}
