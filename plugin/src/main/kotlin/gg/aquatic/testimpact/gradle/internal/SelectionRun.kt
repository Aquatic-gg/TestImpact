package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.cache.CacheStamp
import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.DetectionInput
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.internal.RepoPaths
import gg.aquatic.testimpact.escalation.EscalationWiring
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.fallback.BuildReach
import gg.aquatic.testimpact.fallback.DependencyDiff
import gg.aquatic.testimpact.fallback.FallbackCapture
import gg.aquatic.testimpact.fallback.FallbackFacts
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.fallback.InputNaming
import gg.aquatic.testimpact.fallback.LogicEscape
import gg.aquatic.testimpact.fallback.LogicReach
import gg.aquatic.testimpact.fallback.LogicScript
import gg.aquatic.testimpact.fallback.LogicVerdict
import gg.aquatic.testimpact.fallback.ModuleReach
import gg.aquatic.testimpact.fallback.RunRecord
import gg.aquatic.testimpact.fallback.ScriptNaming
import gg.aquatic.testimpact.fallback.ScriptReach
import gg.aquatic.testimpact.fallback.TaskReach
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TaskSelection
import gg.aquatic.testimpact.incremental.BaselineChoice
import gg.aquatic.testimpact.incremental.BaselineDecision
import gg.aquatic.testimpact.incremental.BaselineFile
import gg.aquatic.testimpact.incremental.BaselineKey
import gg.aquatic.testimpact.incremental.BaselineRead
import gg.aquatic.testimpact.incremental.BaselinePrecedence
import gg.aquatic.testimpact.incremental.BaselineRef
import gg.aquatic.testimpact.incremental.BaselineStore
import gg.aquatic.testimpact.incremental.OutputFingerprint
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.incremental.SnapshotCandidates
import gg.aquatic.testimpact.incremental.SnapshotFile
import gg.aquatic.testimpact.incremental.TreeSnapshot
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.Seeds
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.TestSelector
import gg.aquatic.testimpact.select.TestTaskInput
import gg.aquatic.testimpact.select.gradle.TestTaskCapture
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Project
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.file.FileCollection
import org.gradle.api.file.SourceDirectorySet
import org.gradle.api.logging.Logging
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import org.gradle.util.GradleVersion
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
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
    /** The store of baselines in the Gradle user home; read only when `incremental` is on and this checkout has no green run. */
    private val baselineDir: File,
    private val buildTreePath: String,
    private val gradleUserHome: File,
    private val projectPath: String,
    /** The plugins each project of the build applied, see [AppliedPlugins]; absent when the model cannot be trusted. */
    private val applied: Provider<Map<String, Pair<String, List<String>>>>,
    /** The input files and system property values of the task, which name a data file the test reads. */
    private val testInputs: TestInputCapture,
) {

    val taskPath: String get() = capture.taskPath

    // Not a lazy delegate: the configuration cache would serialize it and so read the inputs while the entry is stored.
    @Transient
    private var inputsRead: TestInputCapture.Captured? = null

    private fun testInputsRead(): TestInputCapture.Captured = inputsRead ?: testInputs.read().also { inputsRead = it }

    /** The build-tree identity of the Test task, the key of the in-build hand-off to its run ([TaskKey]). */
    val taskKey: String get() = TaskKey.of(buildTreePath, taskPath.substringAfterLast(':'))

    /** A build script read from the worktree: [content] null when it [exists] but could not be read. */
    private class ScriptText(val content: String?, val exists: Boolean)

    /**
     * Never throws an [Exception]: a failure becomes an `analysis-error` decision that carries it in
     * [SelectionOutcome.failure]. Errors are not caught.
     *
     * @param userTests whether the build restricts the run with `--tests`.
     * @param filterFingerprint the [FilterFingerprint] of the Test task; only an `incremental` or a `resultCache` run
     * looks at it.
     * @param resultCache how the Test task runs its tests; null leaves the result cache out even when the setting is on.
     */
    fun run(
        settings: SelectionSettings,
        mode: TestImpactMode,
        userTests: Boolean,
        classGraph: ClassGraphService,
        inputs: SelectionInputsService,
        filterFingerprint: String = "",
        resultCache: ResultCacheRequest? = null,
    ): SelectionOutcome {
        val started = System.nanoTime()
        return try {
            SelectionDecision.shortCircuit(taskPath, mode, userTests, millisSince(started))?.let { SelectionOutcome(it) }
                ?: analyse(settings, mode, classGraph, inputs, filterFingerprint, resultCache, started)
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
        request: ResultCacheRequest?,
        started: Long,
    ): SelectionOutcome {
        val resolved = capture.resolveWithPath()
        val input = resolved.input
        val resources = resourceRoots.files.map(File::toPath)
        val reuse = { outcome: SelectionOutcome ->
            if (request == null || !settings.resultCache || mode != TestImpactMode.AUTO) {
                outcome
            } else {
                withResultCache(
                    outcome, settings, mode, request, filterFingerprint, resolved, resources, classGraph, inputs, started,
                )
            }
        }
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
        val red = RedStateFile.read(stateFile.toPath())
        val local = candidate?.let { SnapshotFile.readWithId(snapshotFile.toPath()) }
        val lookup = candidate?.let { baselineLookup(it, detection.files, fallback.facts(), local, red, inputs) }
        val reach = reachOf(settings, inputs, detection, input, resolved)
        FallbackRules.beforeSelection(detection, lookup?.facts ?: fallback.facts(), reach)?.let { verdict ->
            val decision = SelectionDecision.fallback(taskPath, mode, verdict, detection, millisSince(started))
            return reuse(
                SelectionOutcome(
                    decision,
                    detection,
                    detectionMillis = detectionMillis,
                    changeRule = verdict.rule.takeIf { verdict.changeWide },
                    candidate = candidate,
                ),
            )
        }
        val seeds = Seeds.from(withoutClearedScripts(detection, reach))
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
            return reuse(SelectionOutcome(decision, detection, seeds, selection, detectionMillis))
        }
        val narrowed = IncrementalNarrowing.narrow(
            selection,
            decision,
            candidate,
            detection.files,
            lookup?.snapshot ?: local,
            red,
            { delta ->
                val narrowSeeds = Seeds.from(withoutClearedScripts(detection.copy(files = delta), reach))
                narrowSeeds to select(narrowSeeds)
            },
            decide,
            lookup?.ref,
        )
        return reuse(
            SelectionOutcome(
                narrowed.decision.copy(analysisMillis = millisSince(started)),
                detection,
                narrowed.seeds ?: seeds,
                narrowed.selection ?: selection,
                detectionMillis,
                incremental = narrowed.outcome,
                candidate = candidate,
            ),
        )
    }

    /**
     * [detection] without the build-logic files and build scripts that [reach] clears for this task: the change rules let
     * them pass, so the seed mapping must not force the task for them again.
     */
    private fun withoutClearedScripts(detection: ChangeDetection, reach: TaskReach): ChangeDetection {
        if (detection !is ChangeDetection.Known) return detection
        val kept = detection.files.filterNot { file ->
            val sides = listOfNotNull(file.before, file.after)
            sides.isNotEmpty() && sides.all { it.kind == FileKind.BUILD_LOGIC && reach.cleared(it) }
        }
        return if (kept.size == detection.files.size) detection else detection.copy(files = kept)
    }

    /**
     * What the baseline of the merge base changes for a task without a green full run of its own here; null when the
     * history and the snapshot of this checkout stand, or there is no baseline to judge.
     *
     * @property facts the fallback facts with the history of the baseline, or the refusal note.
     * @property snapshot the baseline as the stored snapshot, set only when the local one cannot narrow this run.
     * @property ref the baseline for the report, set with [snapshot].
     */
    private class BaselineLookup(val facts: FallbackFacts, val snapshot: Pair<TreeSnapshot, String>?, val ref: BaselineRef?)

    private fun baselineLookup(
        candidate: SnapshotCandidate,
        files: List<ChangedFile>,
        own: FallbackFacts,
        local: Pair<TreeSnapshot, String>?,
        red: RedState,
        inputs: SelectionInputsService,
    ): BaselineLookup? {
        val tree = candidate.snapshot
        val localUsable = local != null && local.first.let {
            it.baseRef == tree.baseRef && it.baseCommit == tree.baseCommit && it.mergeBase == tree.mergeBase
        }
        val hasMarker = own.history != null
        if (!BaselinePrecedence.consults(hasMarker, localUsable)) return null
        val key = BaselineKey.of(candidate, settingsDir.toPath(), buildTreePath, inputs::repoId)
        val repoId = key.repoId
        val build = key.build
        val commit = tree.mergeBase
        val read = if (repoId == null || !BaselineFile.isCommit(commit)) {
            BaselineRead.Missing
        } else {
            BaselineStore.read(baselineDir.toPath(), repoId, build, taskPath, commit)
        }
        return when (val decision = BaselineChoice.choose(read, candidate, repoId, build, files, red, Instant.now())) {
            BaselineDecision.Absent -> null
            is BaselineDecision.Refused -> BaselineLookup(own.copy(baselineNote = BaselineChoice.note(commit, decision.reason)), null, null)
            is BaselineDecision.Accepted -> {
                val facts = if (BaselinePrecedence.suppliesMarker(hasMarker)) {
                    own.copy(history = RunRecord(decision.snapshot.toolchain.takeIf { it.isNotEmpty() }))
                } else {
                    own
                }
                if (BaselinePrecedence.suppliesSnapshot(localUsable)) {
                    BaselineLookup(facts, decision.snapshot to commit.take(SHORT_COMMIT), decision.ref)
                } else {
                    BaselineLookup(facts, null, null)
                }
            }
        }
    }

    /**
     * Leaves the classes the result cache can vouch for out of the decision. A refusal or a failure of the lookup
     * keeps the decision as it was; the outcome says which.
     */
    private fun withResultCache(
        outcome: SelectionOutcome,
        settings: SelectionSettings,
        mode: TestImpactMode,
        request: ResultCacheRequest,
        filterFingerprint: String,
        resolved: TestTaskCapture.Resolved,
        resources: List<Path>,
        classGraph: ClassGraphService,
        inputs: SelectionInputsService,
        started: Long,
    ): SelectionOutcome {
        val result = try {
            val store = inputs.resultStore(gradleUserHome.toPath(), projectDir.toPath())
                ?: return outcome.copy(resultCache = ResultCacheOutcome(0, "the repository has no stable identity"))
            val fired = outcome.detection?.let(FallbackRules::firedBy).orEmpty()
            ResultCacheLookup.apply(outcome.decision, mode, RedStateFile.read(stateFile.toPath()), store, fired) {
                ResultCacheKeys.of(
                    resolved.input,
                    resolved.onPath,
                    resources,
                    settings.rules,
                    request,
                    fallback.currentToolchain().orEmpty(),
                    filterFingerprint,
                    classGraph::graph,
                    inputs::seeds,
                    inputs.libraryDigests,
                    GradleVersion.current().version,
                )
            }
        } catch (e: Exception) {
            val detail = TaskSelection.cap("the lookup failed: ${e.javaClass.name}: ${e.message}")
            return outcome.copy(resultCache = ResultCacheOutcome(0, detail))
        }
        val decision = if (result.decision === outcome.decision) {
            outcome.decision
        } else {
            result.decision.copy(analysisMillis = millisSince(started))
        }
        return outcome.copy(decision = decision, resultCache = result.outcome, resultKeys = result.keys)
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
     * setting keeps `unknown-file-type` broad, and the build script of a module whose change is coordinate-only, unless
     * the setting keeps `build-logic` broad. A data file stays a full run when the Test inputs, a system property
     * value, an argument provider or an added environment variable of the task names it, or a build script does. Build
     * scripts are read from the worktree, each once. The convention-plugin verdict (whether the task applies a changed
     * plugin) is built in both cases, as long as one of the two is narrowed.
     */
    private fun reachOf(
        settings: SelectionSettings,
        inputs: SelectionInputsService,
        detection: ChangeDetection,
        input: TestTaskInput,
        resolved: TestTaskCapture.Resolved,
    ): TaskReach {
        val data = !settings.isBroad(FullRunRule.UNKNOWN_FILE_TYPE)
        val scripts = !settings.isBroad(FullRunRule.BUILD_LOGIC) && detection is ChangeDetection.Known
        if (!data && !scripts) return TaskReach.NONE
        val top = inputs.topLevel(projectDir.toPath())
        val paths = RepoPaths(top)
        val rootDir = paths.relativize(settingsDir.toPath())
        val buildLogic = buildLogicOf(settings, inputs, resolved, top, rootDir)
        val moduleScripts = if (scripts) moduleScripts(settings, inputs, detection as ChangeDetection.Known, input, top) else null
        if (!data) return TaskReach(false, buildLogic, scripts = moduleScripts)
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
        // A data file is named by an input of the Test task or the value of a property it sets, by a script above it or
        // of the task's project, by a script one of those applies, or by the build logic, which may run for any
        // project; build logic that cannot be read names everything. The inputs are read when the first data file asks.
        val inputNaming by lazy {
            val given = testInputsRead()
            given.unreadable?.let {
                Logging.getLogger(SelectionRun::class.java)
                    .info("TestImpact {}: the Test inputs could not be read ({}), every data file counts as named", taskPath, it)
            }
            InputNaming(top, given.inputFiles, given.propertyValues, given.workingDir, given.unreadable != null)
        }
        val dataNamed = { path: String ->
            inputNaming.names(path) || anyScript((ownScripts + ScriptNaming.scriptsAbove(path)).distinct()) { script, text ->
                val scriptDir = script.substringBeforeLast('/', "")
                ScriptNaming.names(path, scriptDir, text) ||
                    (rootDir != null && BuildReach.appliesUnknown(inputs.logicSources(top, rootDir), rootDir, scriptDir, text))
            } || rootDir == null || inputs.namedByLogic(top, rootDir, path)
        }
        return TaskReach(true, buildLogic, dataNamed, moduleScripts)
    }

    /**
     * What a changed precompiled script plugin means for this task, judged once per file; a file that is not one, a
     * change that [LogicEscape] flags (judged once per build, see [LogicScript]) and every failure to read the model are unresolved. Off when `build-logic` is broad.
     */
    private fun buildLogicOf(
        settings: SelectionSettings,
        inputs: SelectionInputsService,
        resolved: TestTaskCapture.Resolved,
        top: Path,
        rootDir: String?,
    ): (FileSnapshot) -> LogicVerdict {
        if (settings.isBroad(FullRunRule.BUILD_LOGIC) || rootDir == null) return { LogicVerdict.Unresolved("not judged") }
        val verdicts = HashMap<String, LogicVerdict>()
        return { side ->
            verdicts.getOrPut(side.path) {
                val verdict = try {
                    logicVerdict(side.path, settings, inputs, resolved, top, rootDir)
                } catch (e: RuntimeException) {
                    LogicVerdict.Unresolved("${e.javaClass.simpleName}: ${e.message}")
                }
                Logging.getLogger(SelectionRun::class.java).info("TestImpact build-logic change {} judged for {}: {}", side.path, projectPath, verdict)
                verdict
            }
        }
    }

    /**
     * Whether the changed build script of a module can still affect this task: its change must be dependency
     * coordinates only, see [DependencyDiff], and the model must show the task unreached, see [ModuleReach]. Each
     * script is judged once; the model of the task is read at the first script that needs it.
     */
    private fun moduleScripts(
        settings: SelectionSettings,
        inputs: SelectionInputsService,
        detection: ChangeDetection.Known,
        input: TestTaskInput,
        top: Path,
    ): (String) -> ScriptReach {
        val judged = HashMap<String, ScriptReach>()
        val model by lazy { capture.model() }
        val layout = inputs.projectDirs()
        val record = fallback.facts().history
        val roots = input.testRoots + input.otherRoots
        val named = { script: String ->
            when (val seeds = inputs.seeds(roots, resourceRoots.files.map(File::toPath))) {
                is SeedResult.Unknown -> true
                is SeedResult.Known -> SeedGraph.of(seeds.inputs, settings.rules).namesFile(script)
            }
        }
        return { script ->
            judged.getOrPut(script) {
                try {
                    judgeScript(script, inputs, detection, top, ModuleReach.Task(taskPath, record, model, layout) { named(script) })
                } catch (e: RuntimeException) {
                    ScriptReach.Full("$script: the reach of the script could not be judged (${e.javaClass.name})", perTask = false)
                }
            }
        }
    }

    private fun logicVerdict(
        path: String,
        settings: SelectionSettings,
        inputs: SelectionInputsService,
        resolved: TestTaskCapture.Resolved,
        top: Path,
        rootDir: String,
    ): LogicVerdict {
        val logic = inputs.logicSources(top, rootDir)
        val script = inputs.logicScript(top, rootDir, settings.baseRef, path)
        script.unresolved?.let { return LogicVerdict.Unresolved(it) }
        val ids = script.ids
        val snapshot = applied.orNull ?: return LogicVerdict.Unresolved("the plugins applied by the projects are not known (isolated projects, a failed recording, or a project not configured under configure-on-demand)")
        val given = testInputsRead()
        given.unreadable?.let { return LogicVerdict.Unresolved("the inputs of the Test task could not be read ($it)") }
        if (given.workingDir.isBlank()) return LogicVerdict.Unresolved("the working directory of the Test task is not known")
        val inputPaths = InputNaming.resolvedPaths(given.inputFiles, given.propertyValues, given.workingDir)
        val repository = top.toAbsolutePath().normalize()
        val home = gradleUserHome.toPath().toAbsolutePath().normalize()
        val descriptors = inputs.pluginDescriptors(
            PluginDescriptors.locations(snapshot.values.flatMap { it.second }).filter {
                val location = it.toAbsolutePath().normalize()
                location.startsWith(repository) && !LogicReach.inUserHome(location, repository, home)
            },
            logic.roots.map(top::resolve),
        )
        val pathEntries = resolved.onPath.map { it.absolutePath } +
            (resolved.input.testRoots + resolved.input.otherRoots).map { it.toAbsolutePath().normalize().toString() }
        return LogicReach.decide(
            ids, snapshot, descriptors, projectPath, pathEntries, inputPaths, repository, home,
        )
    }

    private fun judgeScript(
        script: String,
        inputs: SelectionInputsService,
        detection: ChangeDetection.Known,
        top: Path,
        task: ModuleReach.Task,
    ): ScriptReach {
        val name = script.substringAfterLast('/')
        val segments = script.split('/')
        if (name != "build.gradle" && name != "build.gradle.kts" || segments.size < 2 || segments.first() in BUILD_LOGIC_DIRECTORIES) {
            return ScriptReach.Full("", perTask = false)
        }
        val diff = inputs.scriptDiff(top, detection.mergeBase, script)
        val judgement = DependencyDiff.judge(diff.base, diff.head, diff.hunks, groovy = name == "build.gradle")
        if (judgement.verdict != DependencyDiff.Verdict.COORDINATES) {
            return ScriptReach.Full("$script: ${judgement.reason}", perTask = false)
        }
        val scriptDir = CanonicalPath.of(top.resolve(script).parent)
        return ModuleReach.judge(script, scriptDir, task)
    }

    private fun millisSince(started: Long): Long = (System.nanoTime() - started) / NANOS_PER_MILLI

    companion object {
        private const val KOTLIN_SOURCES = "kotlin"
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val SHORT_COMMIT = 12
        internal val BUILD_LOGIC_DIRECTORIES = listOf("buildSrc", "build-logic", "gradle")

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
            resultCache: Boolean = false,
        ): SelectionSettings = try {
            SelectionSettings.of(
                baseRef, wideChangePercent, wideChangeMinClasses, dynamicPackages, alwaysRun, incremental, broadRules,
                resultCache,
            )
        } catch (e: IllegalArgumentException) {
            throw InvalidUserDataException("testImpact: ${e.message}", e)
        }

        fun of(project: Project, test: Test, features: BuildFeatures? = null): SelectionRun {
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
                FallbackCapture.of(project, test, capture),
                snapshotFile(project, test.name),
                EscalationWiring.stateFile(project, test.name).get().asFile,
                baselineDirectory(project.gradle.gradleUserHomeDir),
                project.buildTreePath,
                project.gradle.gradleUserHomeDir,
                project.path,
                project.providers.provider { AppliedPlugins.snapshot(project.gradle, features) },
                TestInputCapture.of(project, test),
            )
        }

        /** The directory of the baselines below the Gradle user home [home]. */
        fun baselineDirectory(home: File): File = home.resolve("caches").resolve("testimpact").resolve("baseline")

        /** The snapshot file of the Test task named [testName] in the build directory of its project. */
        fun snapshotFile(project: Project, testName: String): File =
            project.layout.buildDirectory.file("testimpact/incremental/${FallbackCapture.fileName(testName)}.snapshot").get().asFile

        /** The source roots of the source sets (class directories to sources) whose class output the task runs against. */
        internal fun ownSources(sets: List<Pair<Set<File>, Set<File>>>, onPath: Set<File>): List<File> =
            sets.filter { (classes, _) -> classes.any { it in onPath } }.flatMap { it.second }

        internal fun sources(sourceSet: SourceSet): Set<File> {
            val kotlin = (sourceSet as ExtensionAware).extensions.findByName(KOTLIN_SOURCES) as? SourceDirectorySet
            return sourceSet.allJava.sourceDirectories.files + kotlin?.sourceDirectories?.files.orEmpty()
        }

        internal fun resources(sourceSet: SourceSet): Set<File> = sourceSet.resources.sourceDirectories.files
    }
}
