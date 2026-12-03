package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.cache.CacheStamp
import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.DetectionInput
import gg.aquatic.testimpact.change.internal.NestedBuilds
import gg.aquatic.testimpact.change.internal.RepoPaths
import gg.aquatic.testimpact.escalation.EscalationWiring
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.fallback.BuildReach
import gg.aquatic.testimpact.fallback.BuildScriptReach
import gg.aquatic.testimpact.fallback.FallbackCapture
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.fallback.ScriptNaming
import gg.aquatic.testimpact.fallback.TaskReach
import gg.aquatic.testimpact.fallback.TaskRoots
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
import org.gradle.api.Task
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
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
import java.util.concurrent.atomic.AtomicReference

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
    /** Per source set, the project directories its runtime class path reads or inherits from, each resolved lazily. */
    private val moduleDirectories: Provider<List<SetProjects>>,
    /** Where the projects of the build lie, null under isolated projects or when they could not be listed. */
    private val places: ProjectPlaces?,
    /** The path of the task's project. */
    private val projectPath: String,
    /** The build files of the task's project and of every project above it, the root included. */
    private val scriptFiles: List<File>,
    /**
     * The directories of the projects whose tasks the Test task depends on and of the projects above those, absent
     * when the task dependencies were not walked.
     */
    private val dependedProjects: Provider<List<File>>,
    private val resourceRoots: FileCollection,
    private val fallback: FallbackCapture,
    /** The snapshot of the last green run of the task; read only when `incremental` is on. */
    val snapshotFile: File,
    private val stateFile: File,
) {

    val taskPath: String get() = capture.taskPath

    /**
     * The class directories of one source set and the project directories its runtime class path reads or inherits
     * from, absent when they could not be resolved. A configuration cache value: the provider is stored resolved.
     */
    internal class SetProjects(val classesDirs: Set<File>, val projectDirs: Provider<List<File>>)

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
        val reach = reachOf(settings, inputs, input.testRoots + input.otherRoots, resources, onPath)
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
        val seeds = Seeds.from(withoutUnreached(detection, reach))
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
                val narrowSeeds = Seeds.from(withoutUnreached(detection.copy(files = delta), reach))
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
     * What the change rules may narrow for this task: a module build script judged per task, and the documentation and
     * data files of a source tree, each unless the setting keeps its rule broad. A script outside the repository, or
     * one that the build reads as a nested build, never narrows. Build scripts are read from the worktree, each once.
     */
    private fun reachOf(
        settings: SelectionSettings,
        inputs: SelectionInputsService,
        classRoots: List<Path>,
        resources: List<Path>,
        onPath: Set<File>,
    ): TaskReach {
        val top = inputs.topLevel(projectDir.toPath())
        val paths = RepoPaths(top)
        val texts = HashMap<String, ScriptText>()
        val ownScripts = scriptFiles.map { paths.relativize(it.toPath()) }
        val textOf = { script: String ->
            texts.getOrPut(script) {
                if (Files.isRegularFile(top.resolve(script))) {
                    ScriptText(inputs.scriptContent(top, settings.baseRef, script, false), exists = true)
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
        val dataFiles = !settings.isBroad(FullRunRule.UNKNOWN_FILE_TYPE)
        // A data file is named by a script above it or of the task's project, by a script one of those applies, or by
        // the build logic, which may run for any project; build logic that cannot be read names everything.
        val dataNamed = { path: String ->
            anyScript((ownScripts + ScriptNaming.scriptsAbove(path)).distinct()) { script, text ->
                val scriptDir = script.substringBeforeLast('/', "")
                ScriptNaming.names(path, scriptDir, text) ||
                    (rootDir != null && BuildReach.appliesUnknown(inputs.logicSources(top, rootDir), rootDir, scriptDir, text))
            } || rootDir == null || inputs.namedByLogic(top, rootDir, path)
        }
        if (settings.isBroad(FullRunRule.BUILD_LOGIC)) {
            return TaskReach(dataFiles, dataNamed) { _, _ -> BuildScriptReach.Reach.NOT_A_MODULE_SCRIPT }
        }
        val projectRel = paths.relativize(projectDir.toPath())
        if (rootDir == null || projectRel == null) {
            return TaskReach(dataFiles, dataNamed) { _, _ -> BuildScriptReach.Reach.NOT_A_MODULE_SCRIPT }
        }
        // Asked of the whole build, once per build: a script anywhere that gets hold of another project can carry a
        // module change to this task. Without the places the roots below are unknown and keep the full run.
        val relativize = { file: File -> paths.relativize(file.toPath()) }
        val reachesBeyond = {
            places != null && inputs.reachesBeyond(top, rootDir, places.buildFiles.map(relativize), places.modules(relativize))
        }
        // The project scripts at or below a changed module, judged as strictly as the changed file itself; without
        // the places they are unknown.
        val below = { directory: String ->
            val scripts = places?.scriptsBelow(directory, relativize) ?: listOf(null)
            scripts.map { script -> script?.let(textOf)?.let { if (it.exists) it.content else "" } }
        }
        // Only a file in the directory of a project of this build is a module script; without the places none is.
        val projectDirs by lazy { places?.modules(relativize)?.toSet() }
        // The class paths behind the project directories are resolved only once a module script asks for its reach.
        val task = TaskRoots(rootDir, projectRel, reachesBeyond) {
            val projects = projectRoots(places?.above(projectPath), modulesOnPath(moduleDirectories.get(), onPath), dependedProjects.orNull)
            projects?.let { (sourceRoots.files.map(File::toPath) + resources + classRoots + it.map(File::toPath)).mapNotNull(paths::relativize) }
        }
        return TaskReach(dataFiles, dataNamed) { path, base ->
            if (NestedBuilds.containing(top, rootDir, listOf(path)).isNotEmpty()) {
                BuildScriptReach.Reach.NOT_A_MODULE_SCRIPT
            } else {
                BuildScriptReach.reaches(path, inputs.scriptContent(top, settings.baseRef, path, base), task, projectDirs, below)
            }
        }
    }

    private fun withoutUnreached(detection: ChangeDetection, reach: TaskReach): ChangeDetection =
        if (detection is ChangeDetection.Known) {
            detection.copy(files = detection.files.filterNot { FallbackRules.unreached(it, reach) })
        } else {
            detection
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
            val places = ProjectPlaces.of(project)
            val modules = project.providers.provider {
                sourceSets?.map { set ->
                    val directories = project.providers.provider { places?.let { moduleDirectories(project, set, it) } }
                    SetProjects(set.output.classesDirs.files, directories)
                }.orEmpty()
            }
            return SelectionRun(
                capture,
                project.projectDir,
                project.layout.settingsDirectory.asFile,
                objects.fileCollection().from(Callable { sourceSets?.flatMap(::sources).orEmpty() }),
                own,
                modules,
                places,
                project.path,
                generateSequence(project) { it.parent }.map { it.buildFile }.toList(),
                dependedProjects(project, test, places),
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

        /**
         * The project directories of the source sets whose class output the task runs against, see
         * [moduleDirectories]; absent when one of them could not be resolved.
         */
        internal fun modulesOnPath(sets: List<SetProjects>, onPath: Set<File>): List<File>? {
            val directories = LinkedHashSet<File>()
            for (set in sets) {
                if (set.classesDirs.none { it in onPath }) continue
                directories += set.projectDirs.orNull ?: return null
            }
            return directories.toList()
        }

        /**
         * The project directories a module script can reach the task from: the projects above the task's own, those on
         * its class path and those whose tasks it depends on. Absent when any of the three is unknown (no project places
         * under isolated projects, an unresolved class path, a task graph that was not walked), as a missing one would
         * hide the projects behind it: the task then keeps the full run.
         */
        internal fun projectRoots(above: List<File>?, modules: List<File>?, depended: List<File>?): List<File>? =
            if (above == null || modules == null || depended == null) null else above + modules + depended

        /**
         * The directories of the projects of this build that the runtime class path of [set] resolves, also those with
         * no source or class output of their own (a platform, an aggregator of `api` dependencies), and of every project
         * above each of those, short of the root: a child inherits the extra properties and the `gradle.properties` of
         * its parents without naming them, wherever its directory lies. Absent when the resolution fails, also for a
         * project of an included build: the caller then keeps the full run. Read at execution only for a source set on
         * the task's path and only when a module script is in the diff; with the configuration cache, once when the
         * entry is stored. No file is read: a listing that a task produces must not be read before that task ran. The
         * projects are placed through [places], so no other project is asked at execution time.
         */
        private fun moduleDirectories(project: Project, set: SourceSet, places: ProjectPlaces): List<File>? {
            try {
                val configuration = project.configurations.findByName(set.runtimeClasspathConfigurationName) ?: return emptyList()
                if (!configuration.isCanBeResolved) return emptyList()
                val result = configuration.incoming.resolutionResult
                val own = (result.root.id as? ProjectComponentIdentifier)?.build?.buildPath ?: return null
                val directories = LinkedHashSet<File>()
                for (component in result.allComponents) {
                    val id = component.id as? ProjectComponentIdentifier ?: continue
                    if (id.build.buildPath != own) return null
                    directories += places.directory(id.projectPath) ?: return null
                    directories += places.above(id.projectPath)
                }
                return directories.toList()
            } catch (e: Exception) {
                project.logger.info("testImpact: the runtime class path of ${project.path} could not be resolved, build scripts run in full", e)
                return null
            }
        }

        /**
         * The directories of the projects of this build owning a task that [test] depends on, directly or through
         * other tasks (`dependsOn(":b:distZip")`, the producer of an input), and of the projects above those: what
         * such a task makes reaches the tests outside the class path. The task dependencies are walked once the task
         * graph is ready, which is still configuration time with or without the configuration cache; nothing asks a
         * task or a project at execution time. Absent when the graph was ready before this was asked for, when the
         * walk fails, and under isolated projects, which forbid it ([places] is null): the caller then keeps the full
         * run.
         */
        private fun dependedProjects(project: Project, test: Test, places: ProjectPlaces?): Provider<List<File>> {
            val walked = AtomicReference<List<File>?>()
            if (places != null) {
                try {
                    project.gradle.taskGraph.whenReady { walked.set(dependedDirectories(project, test, places)) }
                } catch (e: Exception) {
                    project.logger.info("testImpact: the task graph of ${test.path} cannot be watched, build scripts run in full", e)
                }
            }
            return project.providers.provider { walked.get() }
        }

        /**
         * Only the task dependencies are walked, never a file collection, so no listing is read before the task that
         * writes it ran. A task is placed by its path, never through `Task.project`; a path this build does not hold
         * (an included build's task) adds nothing.
         */
        private fun dependedDirectories(project: Project, test: Test, places: ProjectPlaces): List<File>? {
            try {
                val seen = LinkedHashSet<Task>()
                val pending = ArrayDeque<Task>()
                pending.add(test)
                while (pending.isNotEmpty()) {
                    val task = pending.removeFirst()
                    for (dependency in task.taskDependencies.getDependencies(task)) {
                        if (seen.add(dependency)) pending.add(dependency)
                    }
                }
                val directories = LinkedHashSet<File>()
                for (task in seen) {
                    val owner = task.path.substringBeforeLast(':').ifEmpty { ":" }
                    directories += places.directory(owner) ?: continue
                    directories += places.above(owner)
                }
                return directories.toList()
            } catch (e: Exception) {
                project.logger.info("testImpact: the task dependencies of ${test.path} could not be resolved, build scripts run in full", e)
                return null
            }
        }

        private fun sources(sourceSet: SourceSet): Set<File> {
            val kotlin = (sourceSet as ExtensionAware).extensions.findByName(KOTLIN_SOURCES) as? SourceDirectorySet
            return sourceSet.allJava.sourceDirectories.files + kotlin?.sourceDirectories?.files.orEmpty()
        }

        private fun resources(sourceSet: SourceSet): Set<File> = sourceSet.resources.sourceDirectories.files
    }
}
