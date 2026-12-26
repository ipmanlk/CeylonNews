package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import kotlin.system.exitProcess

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
  tools/sources/run.sh diff             list pipelines whose output changed

Saved pages live in SOURCES_CORPUS (default <checkout>/corpus); only the
address, checksum and digest files under corpus/index/ are committed."""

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

            "diff" -> DiffCommand(sources, root, out).run()

            else -> usage("unknown command $command")
        }
    }

    private fun pagesDirectory(root: File): File {
        val shared = System.getenv("SOURCES_CORPUS")?.trim().orEmpty()
        return if (shared.isEmpty()) root.resolve("corpus") else File(shared).absoluteFile
    }

    private fun usage(message: String? = null): Nothing {
        if (message != null) System.err.println(message)
        System.err.println(USAGE)
        exitProcess(2)
    }
}

suspend fun main(args: Array<String>) {
    exitProcess(if (SourceTools.execute(args)) 0 else 1)
}
