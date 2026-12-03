package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.cache.CacheStamp
import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.DetectionInput
import gg.aquatic.testimpact.change.internal.RepoPaths
import gg.aquatic.testimpact.escalation.EscalationWiring
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.fallback.BuildReach
import gg.aquatic.testimpact.fallback.FallbackCapture
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.fallback.ScriptNaming
import gg.aquatic.testimpact.fallback.TaskReach
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TaskSelection
import gg.aquatic.testimpact.incremental.OutputFingerprint
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.incremental.SnapshotCandidates
import gg.aquatic.testimpact.incremental.SnapshotFile
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.Seeds
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.TestSelector
import gg.aquatic.testimpact.select.gradle.TestTaskCapture
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.file.SourceDirectorySet
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable

/**
 * The one decision path of a Test task, shared by its selection task and by `testImpactReport`, so the report never
 * answers differently from the build: change detection on the task's own source roots, the selection, then the
 * decision with `mode` and the wide-change rule. The fallback rules (an untrusted change set, a file the plugin cannot
 * map, a task without history) decide right after change detection and skip the selection. With `incremental` on, a
 * second selection over the files that differ from the snapshot of the last green run refines the first one, see
 * [IncrementalNarrowing]; the rules still judge the full diff.
 *
 * Captured at configuration time; it holds no project or task field, so it is a configuration cache value. The file
 * collections are resolved when the cache entry is stored.
 *
 * Threading: [run] reads git, class files and archives, so call it at execution time only.
 */
internal class SelectionRun private constructor(
    val capture: TestTaskCapture,
    private val projectDir: File,
    private val settingsDir: File,
    private val sourceRoots: FileCollection,
    /** Class directories to source roots per source set; the ones the task runs against are picked at execution. */
    private val ownSourceSets: Provider<List<Pair<Set<File>, Set<File>>>>,
    /** The build files of the task's project and of every project above it, the root included. */
    private val scriptFiles: List<File>,
    private val resourceRoots: FileCollection,
    private val fallback: FallbackCapture,
    /** The snapshot of the last green run of the task; read only when `incremental` is on. */
    val snapshotFile: File,
    private val stateFile: File,
) {

    val taskPath: String get() = capture.taskPath

    /** A build script read from the worktree: [content] null when it [exists] but could not be read. */
    private class ScriptText(val content: String?, val exists: Boolean)

    /**
     * Never throws an [Exception]: a failure becomes an `analysis-error` decision that carries it in
     * [SelectionOutcome.failure]. Errors are not caught.
     *
     * @param userTests whether the build restricts the run with `--tests`.
     * @param filterFingerprint the [FilterFingerprint] of the Test task; only an `incremental` run looks at it.
     */
    fun run(
        settings: SelectionSettings,
        mode: TestImpactMode,
        userTests: Boolean,
        classGraph: ClassGraphService,
        inputs: SelectionInputsService,
        filterFingerprint: String = "",
    ): SelectionOutcome {
        val started = System.nanoTime()
        return try {
            SelectionDecision.shortCircuit(taskPath, mode, userTests, millisSince(started))?.let { SelectionOutcome(it) }
                ?: analyse(settings, mode, classGraph, inputs, filterFingerprint, started)
        } catch (e: Exception) {
            val detail = TaskSelection.cap("${e.javaClass.name}: ${e.message}")
            SelectionOutcome(SelectionDecision.pluginError(taskPath, mode, detail, millisSince(started)), failure = e)
        }
    }

    private fun analyse(
        settings: SelectionSettings,
        mode: TestImpactMode,
        classGraph: ClassGraphService,
        inputs: SelectionInputsService,
        filterFingerprint: String,
        started: Long,
    ): SelectionOutcome {
        val resolved = capture.resolveWithPath()
        val input = resolved.input
        val resources = resourceRoots.files.map(File::toPath)
        val settingsRoot = settingsDir.toPath()
        val onPath = resolved.onPath
        val detection = inputs.changes(
            DetectionInput(
                projectDir = projectDir.toPath(),
                baseRef = settings.baseRef,
                sourceRoots = sourceRoots.files.map(File::toPath),
                ownSourceRoots = ownSources(ownSourceSets.get(), onPath).distinct().map(File::toPath),
                resourceRoots = resources,
                classOutputDirs = input.testRoots + input.otherRoots,
                buildLogicRoots = BUILD_LOGIC_DIRECTORIES.map(settingsRoot::resolve),
                conventionalRoots = true,
                settingsDir = settingsRoot,
            ),
        )
        val detectionMillis = millisSince(started)
        // The tree is hashed before any rule: a green full run verifies it just as well, and it is how a task gets its
        // first snapshot.
        val candidate = (detection as? ChangeDetection.Known)
            ?.takeIf { SelectionMode.INCREMENTAL in SelectionMode.of(mode, settings.incremental) }
            ?.let { candidate(it, settings, filterFingerprint, input.testRoots + input.otherRoots, inputs) }
        val reach = reachOf(settings, inputs)
        FallbackRules.beforeSelection(detection, fallback.facts(), reach)?.let { verdict ->
            val decision = SelectionDecision.fallback(taskPath, mode, verdict, detection, millisSince(started))
            return SelectionOutcome(
                decision,
                detection,
                detectionMillis = detectionMillis,
                changeRule = verdict.rule.takeIf { verdict.changeWide },
                candidate = candidate,
            )
        }
        val seeds = Seeds.from(detection)
        val select = { from: SeedSet ->
            TestSelector.select(
                input,
                from,
                classGraph::graph,
                settings.rules,
                inputs::entries,
            ) { roots -> inputs.seeds(roots, resources) }
        }
        val selection = select(seeds)
        val decide = { chosen: Selection ->
            SelectionDecision.decide(chosen, detection, settings, mode, false, millisSince(started))
        }
        val decision = decide(selection)
        if (candidate == null) {
            return SelectionOutcome(decision, detection, seeds, selection, detectionMillis)
        }
        val narrowed = IncrementalNarrowing.narrow(
            selection,
            decision,
            candidate,
            detection.files,
            SnapshotFile.readWithId(snapshotFile.toPath()),
            RedStateFile.read(stateFile.toPath()),
            { delta ->
                val narrowSeeds = Seeds.from(detection.copy(files = delta))
                narrowSeeds to select(narrowSeeds)
            },
            decide,
        )
        return SelectionOutcome(
            narrowed.decision.copy(analysisMillis = millisSince(started)),
            detection,
            narrowed.seeds ?: seeds,
            narrowed.selection ?: selection,
            detectionMillis,
            incremental = narrowed.outcome,
            candidate = candidate,
        )
    }

    private fun candidate(
        detection: ChangeDetection.Known,
        settings: SelectionSettings,
        filterFingerprint: String,
        classRoots: List<Path>,
        inputs: SelectionInputsService,
    ): SnapshotCandidate? {
        val top = inputs.topLevel(projectDir.toPath())
        val snapshot = OutputFingerprint(classRoots).use { output ->
            SnapshotCandidates.build(
                taskPath,
                detection,
                CacheStamp.current.pluginVersion,
                fallback.currentToolchain().orEmpty(),
                settings.settingsFingerprint(),
                filterFingerprint,
                { path -> inputs.contentHash(top, path) },
                output::of,
            )
        }
        return snapshot?.let { SnapshotCandidate(it, top) }
    }

    /**
     * What the change rules may narrow for this task: the documentation and data files of a source tree, unless the
     * setting keeps `unknown-file-type` broad. A changed build script is never narrowed. Build scripts are read from
     * the worktree, each once.
     */
    private fun reachOf(settings: SelectionSettings, inputs: SelectionInputsService): TaskReach {
        if (settings.isBroad(FullRunRule.UNKNOWN_FILE_TYPE)) return TaskReach.NONE
        val top = inputs.topLevel(projectDir.toPath())
        val paths = RepoPaths(top)
        val texts = HashMap<String, ScriptText>()
        val ownScripts = scriptFiles.map { paths.relativize(it.toPath()) }
        val textOf = { script: String ->
            texts.getOrPut(script) {
                if (Files.isRegularFile(top.resolve(script))) {
                    ScriptText(inputs.scriptContent(top, script), exists = true)
                } else {
                    ScriptText(null, exists = false)
                }
            }
        }
        // Whether one of the scripts holds what [test] looks for; a script outside the repository, or one that exists
        // but cannot be read, holds everything.
        val anyScript = { scripts: List<String?>, test: (script: String, text: String) -> Boolean ->
            scripts.any { script ->
                if (script == null) return@any true
                val text = textOf(script)
                text.exists && (text.content == null || test(script, text.content))
            }
        }
        val rootDir = paths.relativize(settingsDir.toPath())
        // A data file is named by a script above it or of the task's project, by a script one of those applies, or by
        // the build logic, which may run for any project; build logic that cannot be read names everything.
        val dataNamed = { path: String ->
            anyScript((ownScripts + ScriptNaming.scriptsAbove(path)).distinct()) { script, text ->
                val scriptDir = script.substringBeforeLast('/', "")
                ScriptNaming.names(path, scriptDir, text) ||
                    (rootDir != null && BuildReach.appliesUnknown(inputs.logicSources(top, rootDir), rootDir, scriptDir, text))
            } || rootDir == null || inputs.namedByLogic(top, rootDir, path)
        }
        return TaskReach(true, dataNamed)
    }

    private fun millisSince(started: Long): Long = (System.nanoTime() - started) / NANOS_PER_MILLI

    companion object {
        private const val KOTLIN_SOURCES = "kotlin"
        private const val NANOS_PER_MILLI = 1_000_000L
        private val BUILD_LOGIC_DIRECTORIES = listOf("buildSrc", "build-logic", "gradle")

        /**
         * Validates the settings of a run the same way for the build and the report.
         *
         * @throws InvalidUserDataException naming every invalid setting
         */
        fun settings(
            baseRef: String?,
            wideChangePercent: Int,
            wideChangeMinClasses: Int,
            dynamicPackages: Collection<String>,
            alwaysRun: Collection<String>,
            incremental: Boolean = false,
            broadRules: Collection<String> = emptyList(),
        ): SelectionSettings = try {
            SelectionSettings.of(
                baseRef, wideChangePercent, wideChangeMinClasses, dynamicPackages, alwaysRun, incremental, broadRules,
            )
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }

        fun of(project: Project, test: Test): SelectionRun {
            val capture = TestTaskCapture.of(test, project.providers, project.objects, project.gradle.gradleUserHomeDir)
            val sourceSets = project.extensions.findByType(SourceSetContainer::class.java)
            val objects = project.objects
            val own = project.providers.provider {
                sourceSets?.map { it.output.classesDirs.files to sources(it) }.orEmpty()
            }
            return SelectionRun(
                capture,
                project.projectDir,
                project.layout.settingsDirectory.asFile,
                objects.fileCollection().from(Callable { sourceSets?.flatMap(::sources).orEmpty() }),
                own,
                generateSequence(project) { it.parent }.map { it.buildFile }.toList(),
                objects.fileCollection().from(Callable { sourceSets?.flatMap(::resources).orEmpty() }),
                FallbackCapture.of(project, test),
                snapshotFile(project, test.name),
                EscalationWiring.stateFile(project, test.name).get().asFile,
            )
        }

        /** The snapshot file of the Test task named [testName] in the build directory of its project. */
        fun snapshotFile(project: Project, testName: String): File =
            project.layout.buildDirectory.file("testimpact/incremental/${FallbackCapture.fileName(testName)}.snapshot").get().asFile

        /** The source roots of the source sets (class directories to sources) whose class output the task runs against. */
        internal fun ownSources(sets: List<Pair<Set<File>, Set<File>>>, onPath: Set<File>): List<File> =
            sets.filter { (classes, _) -> classes.any { it in onPath } }.flatMap { it.second }

        private fun sources(sourceSet: SourceSet): Set<File> {
            val kotlin = (sourceSet as ExtensionAware).extensions.findByName(KOTLIN_SOURCES) as? SourceDirectorySet
            return sourceSet.allJava.sourceDirectories.files + kotlin?.sourceDirectories?.files.orEmpty()
        }

        private fun resources(sourceSet: SourceSet): Set<File> = sourceSet.resources.sourceDirectories.files
    }
}
