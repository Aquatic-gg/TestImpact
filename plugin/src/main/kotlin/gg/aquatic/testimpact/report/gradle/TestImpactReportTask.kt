package gg.aquatic.testimpact.report.gradle

import gg.aquatic.testimpact.durations.DurationFile
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.FilterFingerprint
import gg.aquatic.testimpact.gradle.internal.ResultCacheRequest
import gg.aquatic.testimpact.gradle.internal.SelectionRun
import gg.aquatic.testimpact.gradle.internal.TestImpactMode
import gg.aquatic.testimpact.report.Explain
import gg.aquatic.testimpact.report.ForkSetting
import gg.aquatic.testimpact.report.PathScrubber
import gg.aquatic.testimpact.report.ReportBuilder
import gg.aquatic.testimpact.report.ReportJson
import gg.aquatic.testimpact.report.ReportText
import org.gradle.api.DefaultTask
import org.gradle.api.InvalidUserDataException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.api.tasks.options.Option
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Runs, for each Test task of its project, the same [SelectionRun] as the task's selection, with the same settings and
 * mode, then writes `report.json` and `report.txt`. It decides at execution time and never fails on an analysis
 * problem: that becomes a full-run rule in the report. Only an invalid setting or option, or a file that cannot be
 * written, fails the task.
 */
@UntrackedTask(because = "It reads the git working tree, which Gradle does not track.")
internal abstract class TestImpactReportTask : DefaultTask() {

    /** The decision paths of the project's Test tasks, built like the ones of their selection tasks. */
    @get:Internal
    abstract val runs: ListProperty<SelectionRun>

    /** The red memory file of each Test task, by task path; the report only reads them. */
    @get:Internal
    abstract val states: MapProperty<String, RegularFile>

    /** The duration file of each Test task, by task path; the report only reads them. */
    @get:Internal
    abstract val durationFiles: MapProperty<String, RegularFile>

    /** Whether the `order` setting is on. */
    @get:Input
    abstract val ordering: Property<Boolean>

    /** Whether the `autoForks` setting is on. */
    @get:Input
    abstract val autoForks: Property<Boolean>

    /** The `maxParallelForks` each Test task has, by task path, read when the report is wired. */
    @get:Input
    abstract val ownForks: MapProperty<String, Int>

    @get:Internal
    abstract val settingsDir: DirectoryProperty

    @get:Internal
    abstract val gradleUserHome: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val runtimeFiles: ConfigurableFileCollection

    @get:Internal
    abstract val classGraph: Property<ClassGraphService>

    @get:Internal
    abstract val selectionInputs: Property<SelectionInputsService>

    @get:Input
    abstract val dynamicPackages: SetProperty<String>

    @get:Input
    abstract val alwaysRun: SetProperty<String>

    @get:Input
    abstract val wideChangePercent: Property<Int>

    @get:Input
    abstract val wideChangeMinClasses: Property<Int>

    @get:Input
    abstract val broadRules: SetProperty<String>

    /** Name of the resolved [TestImpactMode] of the build. */
    @get:Input
    abstract val mode: Property<String>

    /** Whether the build restricts the run with `--tests`. */
    @get:Input
    abstract val userTests: Property<Boolean>

    /** Whether the Test tasks select against the last green run; unset when the setting is off. */
    @get:Input
    @get:Optional
    abstract val incremental: Property<Boolean>

    /**
     * The [FilterFingerprint] of each Test task by task path, the one its selection task passes; without it the report
     * would name the filter as the reason for every snapshot. Set exactly when [incremental] or [resultCache] is.
     */
    @get:Input
    abstract val filterFingerprints: MapProperty<String, String>

    /** Whether the Test tasks leave out classes that passed in earlier builds; unset when the setting is off. */
    @get:Input
    @get:Optional
    abstract val resultCache: Property<Boolean>

    /** How each Test task runs its tests, by task path, the one its selection task passes. Set exactly when [resultCache] is. */
    @get:Input
    abstract val resultCacheRequests: MapProperty<String, ResultCacheRequest>

    @get:Input
    @get:Optional
    @get:Option(option = "base", description = "Git ref to compare the working tree with, such as main.")
    abstract val baseRef: Property<String>

    @get:Input
    @get:Optional
    @get:Option(option = "explain", description = "Explain why a test class is selected, such as com.example.FooTest.")
    abstract val explain: Property<String>

    @get:OutputDirectory
    abstract val reportDir: DirectoryProperty

    @TaskAction
    fun report() {
        val explained = explain.orNull?.let { name -> invalid { Explain.validate(name) } }
        val settings = SelectionRun.settings(
            baseRef.orNull,
            wideChangePercent.get(),
            wideChangeMinClasses.get(),
            dynamicPackages.get(),
            alwaysRun.get(),
            incremental.getOrElse(false),
            broadRules.get(),
            resultCache.getOrElse(false),
        )
        val chosenMode = TestImpactMode.valueOf(mode.get())
        val graphs = classGraph.get()
        val service = selectionInputs.get()
        val fingerprints = filterFingerprints.get()
        val requests = resultCacheRequests.get()
        val outcomes = runs.get().map { run ->
            val filter = fingerprints[run.taskPath].orEmpty()
            run.run(settings, chosenMode, userTests.get(), graphs, service, filter, requests[run.taskPath]).also { outcome ->
                outcome.failure?.let { failure ->
                    logger.warn(
                        "testImpactReport {}: the selection failed, reported as a full run ({})",
                        run.taskPath, outcome.decision.fullDetail,
                    )
                    logger.info("testImpactReport {}: selection failure", run.taskPath, failure)
                }
            }
        }

        val settingsRoot = settingsDir.get().asFile.toPath()
        val scrubber = PathScrubber.of(
            settingsRoot,
            gradleUserHome.get().asFile.toPath(),
            System.getProperty("user.home")?.takeIf(String::isNotBlank)?.let { Path.of(it) },
            ignoreCase = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
        )
        val memory = states.get().mapValues { (_, file) -> RedStateFile.read(file.asFile.toPath()) }
        val recorded = durationFiles.get().mapValues { (_, file) -> DurationFile.read(file.asFile.toPath()) }
        val report = ReportBuilder.build(projectPath(), outcomes, scrubber, memory, recorded, ordering.getOrElse(false), settings.rules,
            ForkSetting(autoForks.getOrElse(false), ownForks.getOrElse(emptyMap()), Runtime.getRuntime().availableProcessors()),
        )

        val directory = reportDir.get().asFile.toPath()
        Files.createDirectories(directory)
        writeAtomically(directory.resolve(JSON_FILE), ReportJson.render(report))
        val text = directory.resolve(TEXT_FILE)
        writeAtomically(text, ReportText.render(report))
        logger.lifecycle("testImpactReport: ${report.project} written to ${shown(settingsRoot, text)}")

        if (explained != null) Explain.explain(report, explained).forEach { logger.lifecycle(it) }
    }

    private fun projectPath(): String = path.substringBeforeLast(':').ifEmpty { ":" }

    private fun <T> invalid(block: () -> T): T = try {
        block()
    } catch (e: IllegalArgumentException) {
        throw InvalidUserDataException(e.message.orEmpty(), e)
    }

    private fun shown(settings: Path, file: Path): String =
        (if (file.startsWith(settings)) settings.relativize(file) else file.fileName).toString().replace('\\', '/')

    @Throws(IOException::class)
    private fun writeAtomically(target: Path, content: String) {
        val temporary = target.resolveSibling(target.fileName.toString() + ".tmp")
        Files.write(temporary, content.toByteArray(StandardCharsets.UTF_8))
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        const val JSON_FILE = "report.json"
        const val TEXT_FILE = "report.txt"
    }
}
