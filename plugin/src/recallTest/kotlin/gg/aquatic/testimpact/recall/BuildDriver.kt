package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionFile
import gg.aquatic.testimpact.gradle.internal.TaskSelectionCodec
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Properties
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.gradle.testkit.runner.UnexpectedBuildFailure

/**
 * Runs the two real Gradle builds of [BuildRuns] in [root] through TestKit. One TestKit directory is shared by every build of a
 * harness run, so the daemon stays warm, and a private local build cache lets unchanged modules restore their reports.
 * A corpus applies the plugin under test itself; an [external] project gets it from an init script and builds with the Gradle
 * of its own wrapper ([distribution]). Reports and selection files of the previous build are deleted first, so nothing stale is read.
 */
internal class BuildDriver(
    private val root: Path,
    private val testKitDir: Path,
    cacheDir: Path,
    private val external: Boolean = false,
    private val distribution: URI? = null,
    private val injectedPlugin: List<File> = emptyList(),
    private val testTimeoutMinutes: Int = 10,
    private val buildBudgetMinutes: Int = 30,
) : BuildRuns {
    private val initScript: Path = writeInitScript(cacheDir)

    override fun full(): FullRun {
        clear(RESULTS)
        val execution = execute("off")
        val results = readResults()
        val failing = results.values.any { it.failing.isNotEmpty() }
        return FullRun(
            compiled = !execution.compileFailed,
            results = results,
            inconclusive = (execution.failed && !failing) || execution.overBudget,
        )
    }

    override fun selecting(): SelectedRun {
        clear(RESULTS)
        clear(SELECTION)
        val execution = execute("auto")
        val results = readResults()
        val problems = mutableListOf<String>()
        val records = readRecords(problems)
        for ((key, record) in records) {
            val listed = record.listed ?: continue
            val extra = (results[key]?.executed ?: emptySet()) - listed
            if (extra.isNotEmpty()) problems += "$key ran ${extra.size} class(es) its selection file does not list"
        }
        if (execution.failed && results.values.none { it.failing.isNotEmpty() }) {
            problems += "the selecting build failed without a failing test"
        }
        return SelectedRun(results, records, problems)
    }

    private class Execution(val failed: Boolean, val compileFailed: Boolean, val overBudget: Boolean)

    private fun execute(mode: String): Execution {
        val arguments = listOf(
            "test", "--continue", "--build-cache", "--console=plain", "-PtestImpact=$mode", "--init-script", initScript.toString(),
        )
        val runner = GradleRunner.create()
            .withProjectDir(root.toFile())
            .withTestKitDir(testKitDir.toFile())
            .withArguments(arguments)
        if (external) distribution?.let { runner.withGradleDistribution(it) } else runner.withPluginClasspath()
        val started = System.nanoTime()
        var failed = false
        val result: BuildResult = try {
            runner.build()
        } catch (e: UnexpectedBuildFailure) {
            failed = true
            e.buildResult
        }
        val minutes = (System.nanoTime() - started) / NANOS_PER_MINUTE
        val compileFailed = result.tasks.any {
            it.outcome == TaskOutcome.FAILED && it.path.substringAfterLast(':').startsWith("compile")
        }
        return Execution(failed, compileFailed, minutes >= buildBudgetMinutes)
    }

    private fun buildDirectories(): List<Path> {
        val found = mutableListOf<Path>()
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult = when {
                dir == root -> FileVisitResult.CONTINUE
                dir.fileName.toString() in SKIPPED -> FileVisitResult.SKIP_SUBTREE
                dir.fileName.toString() == "build" -> {
                    found.add(dir)
                    FileVisitResult.SKIP_SUBTREE
                }
                else -> FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        return found
    }

    private fun moduleOf(buildDirectory: Path): String =
        root.relativize(buildDirectory.parent).toString().replace('\\', '/')

    private fun clear(directory: String) {
        for (build in buildDirectories()) {
            val target = build.resolve(directory)
            Workspace.deleteTree(target)
            check(!Files.exists(target)) { "Could not clear $target before the build" }
        }
    }

    private fun readResults(): Map<String, TestResults> {
        val results = linkedMapOf<String, TestResults>()
        for (build in buildDirectories()) {
            val reports = build.resolve(RESULTS)
            if (!Files.isDirectory(reports)) continue
            val tasks = Files.list(reports).use { stream -> stream.filter { Files.isDirectory(it) }.sorted().toList() }
            for (task in tasks) results["${moduleOf(build)}:${task.fileName}"] = TestResults.read(task)
        }
        return results
    }

    private fun readRecords(problems: MutableList<String>): Map<String, SelectionRecord> {
        val records = linkedMapOf<String, SelectionRecord>()
        for (build in buildDirectories()) {
            val directory = build.resolve(SELECTION)
            if (!Files.isDirectory(directory)) continue
            val files = Files.list(directory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".sel") }.sorted().toList()
            }
            for (file in files) {
                val key = "${moduleOf(build)}:${file.fileName.toString().removeSuffix(".sel")}"
                record(file, key, problems)?.let { records[key] = it }
            }
        }
        return records
    }

    private fun record(selection: Path, key: String, problems: MutableList<String>): SelectionRecord? {
        val listed = try {
            Result.success(SelectionFile.read(selection)?.map { it.substringBefore('$') }?.toSet())
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(e)
        }
        if (listed.isFailure) {
            problems += "$key has an unreadable selection file"
            return null
        }
        val text = selection.resolveSibling(selection.fileName.toString().removeSuffix(".sel") + ".txt")
        val detail = try {
            TaskSelectionCodec.read(text)
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: IOException) {
            null
        }
        return SelectionRecord(
            listed = listed.getOrNull(),
            outcome = detail?.outcome?.name,
            fullRule = detail?.fullRule,
            changed = detail?.changedFiles?.size,
            selected = detail?.selected?.size,
            candidates = detail?.candidateCount,
        )
    }

    private fun writeInitScript(cacheDir: Path): Path {
        Files.createDirectories(cacheDir)
        val classpath = injectedPlugin.joinToString(", ") { "'${quote(it.absolutePath)}'" }
        val plugin = if (external && injectedPlugin.isNotEmpty()) {
            "p.pluginManager.apply(gg.aquatic.testimpact.gradle.TestImpactPlugin)"
        } else {
            ""
        }
        val header = if (plugin.isEmpty()) "" else "initscript { dependencies { classpath files($classpath) } }\n"
        val script = """
            |import java.time.Duration
            |$header
            |gradle.settingsEvaluated { settings ->
            |    settings.buildCache {
            |        local {
            |            enabled = true
            |            directory = new File('${quote(cacheDir.toAbsolutePath().toString())}')
            |        }
            |    }
            |}
            |
            |def recallConfigure = { p ->
            |    $plugin
            |    p.tasks.withType(org.gradle.api.tasks.testing.Test).configureEach { t ->
            |        t.timeout.set(Duration.ofMinutes($testTimeoutMinutes))
            |    }
            |}
            |try {
            |    gradle.lifecycle.beforeProject(recallConfigure)
            |} catch (MissingPropertyException e) {
            |    gradle.beforeProject(recallConfigure)
            |}
            |
        """.trimMargin()
        val file = testKitDir.resolve("recall-init.gradle")
        Files.createDirectories(testKitDir)
        Files.writeString(file, script)
        return file
    }

    private fun quote(path: String): String = path.replace('\\', '/').replace("'", "\\'")

    companion object {
        private const val RESULTS = "test-results"
        private const val SELECTION = "testimpact/selection"
        private const val NANOS_PER_MINUTE = 60_000_000_000L
        private val SKIPPED = setOf(".git", ".gradle", "node_modules", "src", ".idea")

        /** The classpath of the plugin under test, as the `java-gradle-plugin` test metadata lists it. */
        fun pluginUnderTest(): List<File> {
            val stream = BuildDriver::class.java.classLoader.getResourceAsStream("plugin-under-test-metadata.properties")
                ?: return emptyList()
            val properties = stream.use { Properties().apply { load(it) } }
            return properties.getProperty("implementation-classpath").orEmpty()
                .split(File.pathSeparator).filter { it.isNotBlank() }.map(::File)
        }

        /** The Gradle distribution the project's wrapper names, or null when it has none. */
        fun wrapperDistribution(project: Path): URI? {
            val file = project.resolve("gradle/wrapper/gradle-wrapper.properties")
            if (!Files.isRegularFile(file)) return null
            val properties = Files.newBufferedReader(file).use { Properties().apply { load(it) } }
            return properties.getProperty("distributionUrl")?.trim()?.takeIf { it.isNotEmpty() }?.let(URI::create)
        }
    }
}
