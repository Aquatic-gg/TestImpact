package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.cache.CacheStamp
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.system.exitProcess

/**
 * Entry of the `recall` task. Without `--project` the bundled corpus is measured; with it, a clone of that project's HEAD, and
 * only the aggregate form of the report is printed so the numbers of a private project can be published.
 */
internal object RecallMain {
    private const val USAGE_ERROR = 2
    private const val RUN_ERROR = 1
    private const val CORPUS_PROPERTY = "testimpact.recallCorpus"

    @JvmStatic
    fun main(args: Array<String>) {
        exitProcess(run(args.toList(), System.out, System.err))
    }

    /** @return the process exit code: 0 done, 1 the run failed, 2 the arguments or the setup are invalid */
    fun run(args: List<String>, out: PrintStream, err: PrintStream): Int {
        val arguments = try {
            RecallArguments.parse(args)
        } catch (e: IllegalArgumentException) {
            err.println("recall: ${e.message}")
            return USAGE_ERROR
        }
        val work = Path.of("build", "tmp", "recall").toAbsolutePath()
        var kit: Path? = null
        try {
            Files.createDirectories(work)
            kit = Files.createTempDirectory(work, "kit-")
            return measure(arguments, work, kit, out)
        } catch (e: IllegalArgumentException) {
            err.println("recall: ${e.message}")
            return USAGE_ERROR
        } catch (e: IllegalStateException) {
            err.println("recall: ${e.message} (${e.javaClass.simpleName})")
            return RUN_ERROR
        } catch (e: IOException) {
            err.println("recall: ${e.message} (${e.javaClass.simpleName})")
            return RUN_ERROR
        } finally {
            kit?.let(Workspace::deleteTree)
        }
    }

    private fun measure(arguments: RecallArguments, work: Path, kit: Path, out: PrintStream): Int {
        val external = arguments.project != null
        val workspace = if (arguments.project != null) {
            Workspace.external(arguments.project, work, arguments.seed)
        } else {
            val corpus = System.getProperty(CORPUS_PROPERTY)?.let { Path.of(it) }
            require(corpus != null && Files.isDirectory(corpus)) { "The recall corpus is missing; set -D$CORPUS_PROPERTY" }
            Workspace.corpus(corpus, work, arguments.seed, corpusTokens())
        }
        workspace.use {
            val runs = BuildDriver(
                root = workspace.root,
                testKitDir = kit,
                cacheDir = kit.resolve("cache"),
                external = external,
                distribution = if (external) BuildDriver.requireWrapper(workspace.root) else null,
                injectedPlugin = if (external) BuildDriver.pluginUnderTest() else emptyList(),
            )
            val harness = RecallHarness(
                workspace.root, runs, arguments.seed, arguments.perKind, arguments.maxMutants,
                arguments.budgetMinutes?.let { Duration.ofMinutes(it.toLong()) },
                modes = HarnessModes.runnable,
            )
            val run = harness.run()
            val header = ReportHeader(
                seed = arguments.seed,
                perKind = arguments.perKind,
                treeSha = workspace.treeSha,
                pluginVersion = CacheStamp.current.pluginVersion,
                rerunCommand = rerunCommand(arguments),
                partial = run.partial,
            )
            val report = RecallReport(header, run.score, run.perMode)
            val mismatchNote = mismatchNote(run, aggregateOnly = external)
            Files.createDirectories(arguments.reportDir)
            if (!external) {
                Files.writeString(arguments.reportDir.resolve("recall.txt"), report.text() + mismatchNote(run, false))
                Files.writeString(arguments.reportDir.resolve("recall.json"), report.json())
            } else {
                Files.writeString(arguments.reportDir.resolve("recall-aggregate.txt"), report.text(true) + mismatchNote)
                Files.writeString(arguments.reportDir.resolve("recall-aggregate.json"), report.json(true))
            }
            out.print(report.text(aggregateOnly = external) + mismatchNote)
            out.println("measured ${run.measured} of ${run.planned} planned mutants")
            val gate = RecallGate.failures(run)
            if (gate.isNotEmpty()) {
                out.println("the recall gate failed (${gate.size}):")
                gate.forEach { out.println("  $it") }
                return RUN_ERROR
            }
        }
        return 0
    }

    private fun corpusTokens(): Map<String, String> = buildMap {
        System.getProperty("testimpact.kotlinVersion")?.let { put("KOTLIN_VERSION", it) }
        System.getProperty("testimpact.junitVersion")?.let { put("JUNIT_VERSION", it) }
    }

    private fun mismatchNote(run: RecallRun, aggregateOnly: Boolean): String = when {
        run.mismatches.isEmpty() -> "harness faults and filter mismatches: none\n"
        aggregateOnly -> "harness faults and filter mismatches: ${run.mismatches.size}\n"
        else -> "harness faults and filter mismatches (${run.mismatches.size}):\n" + run.mismatches.joinToString("") { "  $it\n" }
    }

    private fun rerunCommand(arguments: RecallArguments): String = buildString {
        append("./gradlew :plugin:recall -Precall.seed=${arguments.seed}")
        arguments.project?.let { append(" -Precall.project=$it") }
        arguments.perKind?.let { append(" -Precall.perKind=$it") }
        arguments.maxMutants?.let { append(" -Precall.maxMutants=$it") }
        arguments.budgetMinutes?.let { append(" -Precall.budgetMinutes=$it") }
    }
}
