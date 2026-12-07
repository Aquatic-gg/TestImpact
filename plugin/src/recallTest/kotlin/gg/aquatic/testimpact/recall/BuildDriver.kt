package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionFile
import gg.aquatic.testimpact.incremental.BaselineLaunch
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
 * The selecting build also clears `build/testimpact/escalation`: the red-run memory of a previous red mutant would owe the next
 * build a full run and skip the selection under test. The snapshots in `build/testimpact/incremental` are only read and written
 * back through [snapshots] and [restoreSnapshots], so a scenario starts from the files it prepared and never from one an earlier
 * mutant's green run promoted. `build/testimpact/history` is kept, because the one [prime] build, a green
 * `auto` run of the unmutated tree without the build cache, records it as a real user's earlier run would, and without it every
 * task would run on the first-run fallback.
 */
internal class BuildDriver(
    private val root: Path,
    private val testKitDir: Path,
    private val cacheDir: Path,
    private val external: Boolean = false,
    private val distribution: URI? = null,
    private val injectedPlugin: List<File> = emptyList(),
    private val testTimeoutMinutes: Int = 10,
    private val buildBudgetMinutes: Int = 30,
) : BuildRuns {
    private val projectDirectories: Path = testKitDir.resolve("recall-projects.txt")
    private val initScript: Path = writeInitScript(cacheDir)
    private var lastNotes: List<String> = emptyList()

    override fun full(): FullRun {
        clear(RESULTS)
        val execution = execute("off")
        return fullRun(execution)
    }

    private fun fullRun(execution: Execution): FullRun {
        val results = readResults()
        return FullRun(
            compiled = !execution.compileFailed,
            results = results,
            inconclusive = tasksWithoutVerdict(execution.failedTestTasks, results).isNotEmpty() || execution.overBudget ||
                execution.unownedFailures.isNotEmpty(),
            notes = execution.unownedFailures,
        )
    }

    override fun prime(): FullRun {
        clear(RESULTS)
        clear(SELECTION)
        clear(ESCALATION)
        return fullRun(execute("auto", buildCache = false))
    }

    override fun selecting(): SelectedRun = selecting(incremental = false)

    override fun selecting(incremental: Boolean): SelectedRun = selecting(incremental, buildCache = true)

    override fun cached(trust: List<String>): SelectedRun =
        withoutHistory { selecting(incremental = false, buildCache = false, resultCache = true, trust = trust) }

    /** Runs [block] with the run history of every build directory moved aside, and puts it back: a first run must not cost the next build its history. */
    private fun <T> withoutHistory(block: () -> T): T {
        val moved = buildDirectories().mapNotNull { build ->
            val history = build.resolve(HISTORY)
            if (Files.isDirectory(history)) history to history.resolveSibling(HISTORY_ASIDE) else null
        }
        for ((history, aside) in moved) {
            Workspace.deleteTree(aside)
            Files.move(history, aside)
        }
        try {
            return block()
        } finally {
            for ((history, aside) in moved) {
                Workspace.deleteTree(history)
                Files.move(aside, history)
            }
        }
    }

    private fun selecting(
        incremental: Boolean,
        buildCache: Boolean,
        resultCache: Boolean = false,
        trust: List<String> = emptyList(),
    ): SelectedRun {
        clear(RESULTS)
        clear(SELECTION)
        clear(ESCALATION)
        val execution = execute("auto", buildCache = buildCache, incremental = incremental, resultCache = resultCache, trust = trust)
        lastNotes = execution.notes
        val results = readResults()
        val problems = mutableListOf<String>()
        problems += execution.unownedFailures
        problems += execution.unreadableIncremental.map { "unreadable incremental line of $it" }
        val records = readRecords(problems, execution.incremental)
        for ((key, record) in records) {
            val listed = record.listed ?: continue
            val extra = (results[key]?.executed ?: emptySet()) - listed
            if (extra.isNotEmpty()) problems += "$key ran ${extra.size} class(es) its selection file does not list"
        }
        for (task in tasksWithoutVerdict(execution.failedTestTasks, results)) {
            val why = execution.reasons[task]?.let { ": $it" }.orEmpty()
            val record = records[task]?.let { ", ${it.describe()}" }.orEmpty()
            problems += "$task failed without a failing test$why$record"
        }
        return SelectedRun(results, records, problems)
    }

    override fun lastNotes(): List<String> = lastNotes

    override fun recording(): SelectedRun {
        clear(HISTORY)
        return selecting(incremental = true, buildCache = false)
    }

    override fun forWorktree(root: Path): BuildRuns =
        BuildDriver(root, testKitDir, cacheDir, external, distribution, injectedPlugin, testTimeoutMinutes, buildBudgetMinutes)

    override fun inKit(root: Path, testKitDir: Path): BuildRuns =
        BuildDriver(root, testKitDir, testKitDir.resolve("cache"), external, distribution, injectedPlugin, testTimeoutMinutes, buildBudgetMinutes)

    override fun forget() {
        clear(HISTORY)
        clear(SNAPSHOTS)
    }

    override fun snapshots(): Map<String, ByteArray> {
        val found = sortedMapOf<String, ByteArray>()
        for (build in buildDirectories()) {
            val directory = build.resolve(SNAPSHOTS)
            if (!Files.isDirectory(directory)) continue
            val files = Files.list(directory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(SNAPSHOT_SUFFIX) }.toList()
            }
            for (file in files) found[root.relativize(file).toString().replace('\\', '/')] = Files.readAllBytes(file)
        }
        return found
    }

    override fun restoreSnapshots(snapshots: Map<String, ByteArray>) {
        clear(SNAPSHOTS)
        for ((relative, bytes) in snapshots) {
            val target = snapshotTarget(root, relative)
            Files.createDirectories(target.parent)
            Files.write(target, bytes)
        }
    }

    private class Execution(
        val failedTestTasks: List<String>,
        val compileFailed: Boolean,
        val overBudget: Boolean,
        val reasons: Map<String, String>,
        val incremental: Map<String, IncrementalLine> = emptyMap(),
        val unreadableIncremental: List<String> = emptyList(),
        val notes: List<String> = emptyList(),
        val unownedFailures: List<String> = emptyList(),
    )

    /** The paired run keeps rules broad in every build, the baseline publication too: the baseline is valid only for the settings that recorded it. */
    private fun broadRulesArguments(): List<String> =
        System.getenv("TESTIMPACT_RECALL_BROAD_RULES")?.takeIf { it.isNotBlank() }?.let { listOf("-Pcorpus.broadRules=$it") }.orEmpty()

    private fun execute(
        mode: String,
        buildCache: Boolean = true,
        incremental: Boolean = false,
        resultCache: Boolean = false,
        trust: List<String> = emptyList(),
    ): Execution {
        val arguments = buildList {
            addAll(listOf("test", "--continue", if (buildCache) "--build-cache" else "--no-build-cache", "--console=plain"))
            if (incremental) add("--info")
            addAll(broadRulesArguments())
            add("-PtestImpact=$mode")
            if (incremental) add("-PtestImpact.incremental=true")
            if (resultCache) add("-PtestImpact.resultCache=true")
            if (resultCache && trust.isNotEmpty()) add("-PtestImpact.resultCacheTrust=${trust.joinToString(",")}")
            addAll(listOf("--init-script", initScript.toString()))
        }
        val runner = gradleRunner(root, arguments)
        val started = System.nanoTime()
        var buildFailed = false
        val result: BuildResult = try {
            runner.build()
        } catch (e: UnexpectedBuildFailure) {
            buildFailed = true
            e.buildResult
        }
        val minutes = (System.nanoTime() - started) / NANOS_PER_MINUTE
        val failedTasks = result.tasks.filter { it.outcome == TaskOutcome.FAILED }.map { it.path }
        val compileFailed = failedTasks.any { it.substringAfterLast(':').startsWith("compile") }
        val failedTests = failedTasks.filter { it.substringAfterLast(':').contains("test", ignoreCase = true) }
        val directories = readProjectDirectories()
        val reasons = failureReasons(result.output).mapKeys { resultKey(it.key, directories) }
        val unreadable = mutableListOf<String>()
        val lines = IncrementalLine.fromConsole(result.output, unreadable).mapKeys { resultKey(it.key, directories) }
        return Execution(
            failedTests.map { resultKey(it, directories) }, compileFailed, minutes >= buildBudgetMinutes, reasons, lines, unreadable,
            notesOf(result, directories), unownedFailures(result.output, failedTasks, buildFailed),
        )
    }

    private fun gradleRunner(dir: Path, arguments: List<String>): GradleRunner {
        val runner = GradleRunner.create()
            .withProjectDir(dir.toFile())
            .withTestKitDir(testKitDir.toFile())
            .withArguments(arguments)
        if (external) distribution?.let { runner.withGradleDistribution(it) } else runner.withPluginClasspath()
        return runner
    }

    private fun notesOf(result: BuildResult, directories: Map<String, String>): List<String> {
        val outcomes = result.tasks.filter { it.path.substringAfterLast(':').contains("test", ignoreCase = true) }
            .map { "${resultKey(it.path, directories)} ${it.outcome}" }
        return outcomes + SNAPSHOT_NOTE.findAll(result.output).map { it.value.trim() }.toList()
    }

    /**
     * The nested build of the baseline runner: the scratch checkout is built like any other, in this TestKit directory, so the
     * baseline lands in its Gradle user home. A failed build's notes start with Gradle's explanations, so the fault names its cause.
     */
    override fun launcher(): BaselineLaunch = BaselineLaunch { dir, arguments ->
        val runner = gradleRunner(dir, arguments + broadRulesArguments() + listOf("--info", "--init-script", initScript.toString()))
        val (result, exit) = try {
            runner.build() to 0
        } catch (e: UnexpectedBuildFailure) {
            e.buildResult to 1
        }
        val directories = readProjectDirectories()
        val failures = if (exit == 0) emptyList() else failureNotes(result.output, directories)
        lastNotes = failures + notesOf(result, directories)
        exit
    }

    private fun readProjectDirectories(): Map<String, String> =
        if (Files.isRegularFile(projectDirectories)) parseProjectDirectories(Files.readString(projectDirectories)) else emptyMap()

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

    private fun readRecords(problems: MutableList<String>, incremental: Map<String, IncrementalLine>): Map<String, SelectionRecord> {
        val records = linkedMapOf<String, SelectionRecord>()
        for (build in buildDirectories()) {
            val directory = build.resolve(SELECTION)
            if (!Files.isDirectory(directory)) continue
            val files = Files.list(directory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".sel") }.sorted().toList()
            }
            for (file in files) {
                val key = "${moduleOf(build)}:${file.fileName.toString().removeSuffix(".sel")}"
                record(file, key, problems)?.let { records[key] = it.copy(incremental = incremental[key]) }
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
            fullDetail = detail?.fullDetail,
            affected = detail?.selected?.map { it.className.substringBefore('$') }?.toSet(),
            reused = detail?.cached.orEmpty().associate {
                it.className.substringBefore('$') to "run ${it.runId} at ${it.at}, ${it.runs} runs"
            },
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
            |gradle.projectsLoaded { g ->
            |    if (g.parent == null) {
            |        def base = g.rootProject.projectDir.toPath()
            |        new File('${quote(projectDirectories.toAbsolutePath().toString())}').text = g.rootProject.allprojects.collect { p ->
            |            (p.path == ':' ? '' : p.path) + '=' + base.relativize(p.projectDir.toPath()).toString().replace('\\', '/')
            |        }.join('\n')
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
        private const val ESCALATION = "testimpact/escalation"
        private const val HISTORY = "testimpact/history"
        private const val HISTORY_ASIDE = "history.aside"
        private const val SNAPSHOTS = "testimpact/incremental"
        private const val SNAPSHOT_SUFFIX = ".snapshot"
        private const val NANOS_PER_MINUTE = 60_000_000_000L
        private const val MAX_REASON = 200
        private val SNAPSHOT_NOTE = Regex("(?m)^.*TestImpact \\S+: (?:no snapshot recorded|snapshot recorded|the snapshot could not).*$")
        private val SKIPPED = setOf(".git", ".gradle", "node_modules", "src", ".idea")

        /** Where the snapshot [relative] to [root] goes: a `.snapshot` file in `testimpact/incremental` of a build directory of the project. */
        fun snapshotTarget(root: Path, relative: String): Path {
            val base = root.normalize()
            val target = base.resolve(relative).normalize()
            val directory = target.parent
            val inBuild = directory != null && directory.endsWith(Path.of("testimpact", "incremental")) &&
                directory.nameCount >= 3 && directory.getName(directory.nameCount - 3).toString() == "build"
            require(target.startsWith(base) && inBuild && target.fileName.toString().endsWith(SNAPSHOT_SUFFIX)) {
                "Not a snapshot file of the project: $relative"
            }
            return target
        }

        /**
         * The key a task's reports carry in the results map: module directory and task name, from a Gradle path like `:a:b:test`.
         * A project whose directory differs from its path (a custom `projectDir`) is found in [directories], path to directory.
         */
        fun resultKey(taskPath: String, directories: Map<String, String> = emptyMap()): String {
            val project = taskPath.substringBeforeLast(':')
            val directory = directories[project] ?: project.removePrefix(":").replace(':', '/')
            return directory + ":" + taskPath.substringAfterLast(':')
        }

        /** Parses the `path=directory` lines the init script writes; the root project has an empty path and directory. */
        fun parseProjectDirectories(text: String): Map<String, String> = text.lineSequence()
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }

        /**
         * Failed test tasks that reported no failing test class, whatever the other tasks did: a timeout or crash leaves no
         * report, and its failures would silently drop out of the full run.
         */
        fun tasksWithoutVerdict(failedTestTasks: List<String>, results: Map<String, TestResults>): List<String> =
            failedTestTasks.filter { results[it]?.failing.isNullOrEmpty() }

        private val FAILED_TASK = Regex("^Execution failed for task '([^']+)'\\.\\s*$")
        private const val WHAT_WENT_WRONG = "* What went wrong:"
        private const val MAX_FAILURE_LINES = 6

        /**
         * Gradle's explanation of each failure of [output] that no task owns, such as configuration cache problems or a broken
         * build script, its lines joined by ` | `: such a build fails although every task finished green.
         */
        fun buildFailures(output: String): List<String> {
            val lines = output.lines()
            val failures = mutableListOf<String>()
            for ((index, line) in lines.withIndex()) {
                if (line.trim() != WHAT_WENT_WRONG) continue
                val section = lines.subList(index + 1, lines.size).asSequence()
                    .takeWhile { !it.startsWith("* ") && !it.startsWith("BUILD FAILED") && !it.startsWith("=====") }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("See https://") }
                    .take(MAX_FAILURE_LINES)
                    .toList()
                val first = section.firstOrNull() ?: continue
                if (FAILED_TASK.matches(first)) continue
                failures += section.joinToString(" | ") { it.take(MAX_REASON) }
            }
            return failures
        }

        /**
         * The harness faults of a build whose failure no task owns: Gradle's explanations, or the end of [output] when the build
         * failed with no failed task and no explanation. Failing tests and compile failures are task-owned and give none.
         */
        fun unownedFailures(output: String, failedTasks: List<String>, buildFailed: Boolean): List<String> {
            val explained = buildFailures(output).map { "build failed: $it" }
            if (explained.isNotEmpty() || !buildFailed || failedTasks.isNotEmpty()) return explained
            return failureNotes(output)
        }

        /** Why the build of [output] failed: each failed task's reason and each failure no task owns, else the last lines of the output. */
        fun failureNotes(output: String, directories: Map<String, String> = emptyMap()): List<String> {
            val explained = failureReasons(output).map { (task, reason) -> "${resultKey(task, directories)} failed: $reason" } +
                buildFailures(output).map { "build failed: $it" }
            if (explained.isNotEmpty()) return explained
            val tail = output.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(MAX_FAILURE_LINES)
            return listOf("build failed, output ends: " + tail.joinToString(" | ") { it.take(MAX_REASON) })
        }

        /** The first line of Gradle's explanation for each failed task of [output], keyed by task path. */
        fun failureReasons(output: String): Map<String, String> {
            val lines = output.lines()
            val reasons = linkedMapOf<String, String>()
            for ((index, line) in lines.withIndex()) {
                val task = FAILED_TASK.matchEntire(line.trimEnd())?.groupValues?.get(1) ?: continue
                val reason = lines.drop(index + 1).firstOrNull { it.isNotBlank() }?.trim()?.removePrefix("> ") ?: continue
                reasons.putIfAbsent(task, reason.take(MAX_REASON))
            }
            return reasons
        }

        /** The classpath of the plugin under test, as the `java-gradle-plugin` test metadata lists it. */
        fun pluginUnderTest(): List<File> {
            val stream = BuildDriver::class.java.classLoader.getResourceAsStream("plugin-under-test-metadata.properties")
                ?: return emptyList()
            val properties = stream.use { Properties().apply { load(it) } }
            return properties.getProperty("implementation-classpath").orEmpty()
                .split(File.pathSeparator).filter { it.isNotBlank() }.map(::File)
        }

        /** The Gradle distribution the project's wrapper names; a project without a usable wrapper cannot be measured. */
        fun requireWrapper(project: Path): URI = requireNotNull(wrapperDistribution(project)) {
            "The project has no Gradle wrapper (gradle/wrapper/gradle-wrapper.properties with a distributionUrl), so its own build cannot be reproduced"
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
