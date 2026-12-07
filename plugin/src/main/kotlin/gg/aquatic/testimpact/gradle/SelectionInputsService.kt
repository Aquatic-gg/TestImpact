package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeDetector
import gg.aquatic.testimpact.change.DetectionInput
import gg.aquatic.testimpact.change.internal.GitFailure
import gg.aquatic.testimpact.change.internal.GitRead
import gg.aquatic.testimpact.change.internal.GitRunner
import gg.aquatic.testimpact.fallback.BuildReach
import gg.aquatic.testimpact.fallback.DependencyDiff
import gg.aquatic.testimpact.fallback.LogicScript
import gg.aquatic.testimpact.fallback.LogicSources
import gg.aquatic.testimpact.fallback.ScriptDiff
import gg.aquatic.testimpact.gradle.internal.BuildLogicReader
import gg.aquatic.testimpact.gradle.internal.CanonicalPath
import gg.aquatic.testimpact.gradle.internal.GitCommonDir
import gg.aquatic.testimpact.gradle.internal.PluginDescriptors
import gg.aquatic.testimpact.incremental.BaselineFile
import gg.aquatic.testimpact.incremental.ContentHash
import gg.aquatic.testimpact.incremental.GreenRunListener
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.results.ClassOutcomeListener
import gg.aquatic.testimpact.results.LibraryDigest
import gg.aquatic.testimpact.results.RepositoryId
import gg.aquatic.testimpact.results.ResultOffer
import gg.aquatic.testimpact.results.ResultStore
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedScanner
import org.gradle.api.logging.Logging
import org.gradle.api.provider.MapProperty
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.Optional
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Shares what several Test tasks of one build ask for again and again: the git state of a repository and the seed
 * facts of each root. Each answer is computed once per distinct request, however many tasks ask at the same time; the
 * git state is read once per repository and base ref, and every project derives its own changes from it.
 */
internal abstract class SelectionInputsService : BuildService<SelectionInputsService.Parameters>, AutoCloseable {
    internal interface Parameters : BuildServiceParameters {
        /**
         * Project path to absolute project directory of every project of the build, set once at configuration. Absent
         * when the layout cannot be read safely (isolated projects), empty when nobody set it.
         */
        val layout: MapProperty<String, String>
    }

    /** The repository of a project directory, a seam for tests. */
    internal var topLevelOf: (Path) -> Path? = { dir ->
        ChangeDetector.topLevel(DetectionInput(dir, null, emptyList(), emptyList(), emptyList(), emptyList()))
    }

    /** The git state of a repository against a base ref, a seam for tests. */
    internal var gitReadOf: (Path, String?) -> GitRead = { top, baseRef ->
        ChangeDetector.readGit(DetectionInput(top, baseRef, emptyList(), emptyList(), emptyList(), emptyList()))
    }

    /** The id of the repository around a directory, null when there is none; a seam for tests. */
    internal var repoIdOf: (Path) -> String? = { dir -> GitCommonDir.find(dir)?.let(GitCommonDir::repoId) }

    /** The commit `HEAD` names when the work tree at the path has no change, untracked files included; else null. A seam for tests. */
    internal var cleanHeadOf: (Path) -> String? = { top ->
        ChangeDetector.cleanHead(top, DetectionInput(top, null, emptyList(), emptyList(), emptyList(), emptyList()))
    }

    private val topLevels = OncePerKey<Path, Path> { dir -> topLevelOf(dir) ?: dir }

    private val repoIds = OncePerKey<Path, String> { dir -> repoIdOf(dir).orEmpty() }

    private val gitReads = OncePerKey<Pair<Path, String?>, GitRead> { key -> gitReadOf(key.first, key.second) }

    private val detections = OncePerKey<DetectionInput, ChangeDetection> { input ->
        val top = topLevels.get(input.projectDir)
        ChangeDetector.derive(gitReads.get(top to input.baseRef), input)
    }

    private val rootScans = OncePerKey<Triple<String, Boolean, Boolean>, SeedResult> { (root, isClassRoot, nestedJars) ->
        val path = Path.of(root)
        if (isClassRoot) {
            SeedScanner.scan(listOf(path), emptyList(), nestedJars = nestedJars)
        } else {
            SeedScanner.scan(emptyList(), listOf(path))
        }
    }

    private val scans = OncePerKey<Triple<List<String>, List<String>, Boolean>, SeedResult> { (classes, resources, nestedJars) ->
        SeedScanner.merge(
            classes.map { rootScans.get(Triple(it, true, nestedJars)) } + resources.map { rootScans.get(Triple(it, false, false)) },
        )
    }

    private val rootEntries = OncePerKey<String, SeedResult> { root ->
        SeedScanner.scan(listOf(Path.of(root)), emptyList(), entriesOnly = true)
    }

    private val entryScans = OncePerKey<List<String>, SeedResult> { roots ->
        SeedScanner.merge(roots.map { rootEntries.get(it) })
    }

    private val hashers = OncePerKey<Path, ContentHash> { top -> ContentHash(top) }

    private val contents = OncePerKey<Pair<Path, String>, String> { (top, path) -> hashers.get(top).of(path) }

    private val logic = OncePerKey<Pair<Path, String>, LogicSources> { (top, rootDir) -> BuildLogicReader.read(top, rootDir) }

    private val descriptors = OncePerKey<Pair<List<String>, List<String>>, Map<String, Set<String>>> { (locations, roots) ->
        PluginDescriptors.read(locations.map(Path::of), roots.map(Path::of))
    }

    private val scripts = OncePerKey<Triple<Pair<Path, String>, String?, String>, LogicScript> { (where, baseRef, path) ->
        LogicScript.of(path, baseScript(where.first, baseRef, path), logic.get(where).texts?.get(path), logic.get(where))
    }

    private val logicNamed = OncePerKey<Triple<Path, String, String>, Boolean> { (top, rootDir, path) ->
        BuildReach.namedByLogic(logic.get(top to rootDir), path)
    }

    private val projectLayout: Map<String, Path>? by lazy {
        try {
            parameters.layout.orNull?.mapValues { CanonicalPath.of(Path.of(it.value)) }
        } catch (e: InvalidPathException) {
            Logging.getLogger(SelectionInputsService::class.java).info("TestImpact: the project layout is not readable ({})", e.message)
            null
        }
    }

    private val scriptDiffs = OncePerKey<Triple<Path, String, String>, ScriptDiff> { (top, mergeBase, path) ->
        readScriptDiff(top, mergeBase, path)
    }

    private val selected: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val warned: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val candidates = ConcurrentHashMap<Path, SnapshotCandidate>()

    private val watches = ConcurrentHashMap<Path, GreenRunListener>()

    /** Names this build in the result store: one count per build however many tasks record. */
    private val runId: String = UUID.randomUUID().toString()

    private val repositoryIds = OncePerKey<Path, Optional<String>> { top -> Optional.ofNullable(RepositoryId.of(top)) }

    private val resultStores = ConcurrentHashMap<Pair<Path, String>, ResultStore>()

    private val resultOffers = ConcurrentHashMap<String, ResultOffer>()

    private val resultWatches = ConcurrentHashMap<String, ClassOutcomeListener>()

    /**
     * Keeps the keys the selection of the Test task [taskKey] offers to its run; null drops an earlier offer.
     * [taskKey] is the build-tree path of the task, such as `:incl:test`.
     */
    fun offerResults(taskKey: String, offer: ResultOffer?) {
        if (offer == null) resultOffers.remove(taskKey) else resultOffers[taskKey] = offer
    }

    /** The offer of this build for [taskKey], null when the selection made none. */
    fun resultOffer(taskKey: String): ResultOffer? = resultOffers[taskKey]

    /** Keeps the listener that watches the run of [taskKey]. */
    fun watchResults(taskKey: String, listener: ClassOutcomeListener) {
        resultWatches[taskKey] = listener
    }

    /** The listener of the run of [taskKey] in this build, null when none started. */
    fun watchedResults(taskKey: String): ClassOutcomeListener? = resultWatches[taskKey]

    /** Remembers library digests across the tasks of the build. */
    internal val libraryDigests = LibraryDigest()

    /**
     * The result store of the repository around [projectDir] under [gradleUserHome], shared by every task of the build;
     * null when the repository has no stable id (a shallow clone, no commit). Its problems are logged once per build.
     */
    fun resultStore(gradleUserHome: Path, projectDir: Path): ResultStore? {
        val repoId = repositoryIds.get(topLevel(projectDir)).orElse(null) ?: return null
        val root = normal(gradleUserHome).resolve(RESULT_STORE_DIRECTORY)
        return resultStores.computeIfAbsent(root to repoId) {
            val logger = Logging.getLogger(SelectionInputsService::class.java)
            ResultStore(root, repoId, runId, warn = { logger.lifecycle("TestImpact: result cache: {}", it) })
                .also(ResultStore::housekeep)
        }
    }

    /** The top level of the repository around [dir], or [dir] itself when there is none. */
    fun topLevel(dir: Path): Path = topLevels.get(normal(dir))

    /** The id of the repository around [dir], read once per build; null when [dir] is in none. */
    fun repoId(dir: Path): String? = repoIds.get(normal(dir)).takeIf { it.isNotEmpty() }

    /** The [ContentHash] of [path] below [top], read once per build: a later read is for the end-of-run check, not here. */
    fun contentHash(top: Path, path: String): String = contents.get(normal(top) to path)

    /**
     * The text of a build script in the worktree, null when it is missing, over [MAX_SCRIPT_BYTES], not valid text or
     * cannot be read; a caller that gets null must assume the worst.
     */
    fun scriptContent(top: Path, path: String): String? = worktreeBytes(top, path)?.let(::decode)

    /**
     * The text of a build script at the merge base against [baseRef], read with the git state the change detection
     * shares; null when the file was not there, was not read, is over [MAX_SCRIPT_BYTES] or is not valid text.
     */
    fun baseScript(top: Path, baseRef: String?, path: String): String? {
        val read = gitReads.get(top to baseRef) as? GitRead.Ok ?: return null
        return read.before[path]?.takeIf { it.size <= MAX_SCRIPT_BYTES }?.let(::decode)
    }

    /**
     * What the changed build-logic file [path] is, judged once per build for every Test task that asks: the plugin ids
     * it can have and whether its text lets it reach beyond the applying projects, see [LogicScript].
     */
    fun logicScript(top: Path, rootDir: String, baseRef: String?, path: String): LogicScript =
        scripts.get(Triple(normal(top) to rootDir, baseRef, path))

    /** The implementation class to plugin ids map of the plugin descriptors, read once per build, see [PluginDescriptors]. */
    fun pluginDescriptors(locations: List<Path>, logicRoots: List<Path>): Map<String, Set<String>> =
        descriptors.get(keys(locations) to keys(logicRoots))

    private fun decode(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /**
     * The build logic of the build rooted at [rootDir] (repo-relative) in the worktree, read once per build. Never
     * throws: sources that could not be read in full come without texts.
     */
    fun logicSources(top: Path, rootDir: String): LogicSources = logic.get(normal(top) to rootDir)

    /** Whether the build logic of the build names the data file [path], see [BuildReach.namedByLogic]. */
    fun namedByLogic(top: Path, rootDir: String, path: String): Boolean =
        logicNamed.get(Triple(normal(top), rootDir, path))

    /**
     * Project path to canonical project directory of every project of the build; null when the layout is not known
     * (isolated projects, nothing set), in which case a caller must assume the worst.
     */
    fun projectDirs(): Map<String, Path>? = projectLayout?.takeIf { it.isNotEmpty() }

    /**
     * The build script at [path] as the merge base [mergeBase] and the work tree of [top] hold it, with the hunks of
     * `git diff -U0` between them. Read once per build; never throws, a part git cannot give is null.
     */
    fun scriptDiff(top: Path, mergeBase: String, path: String): ScriptDiff = scriptDiffs.get(Triple(normal(top), mergeBase, path))

    private fun readScriptDiff(top: Path, mergeBase: String, path: String): ScriptDiff {
        if (!BaselineFile.isCommit(mergeBase)) return ScriptDiff(null, null, null)
        val head = worktreeBytes(top, path)
        return try {
            val runner = GitRunner()
            val base = runner.run(top, listOf("cat-file", "blob", "$mergeBase:$path"))
                .takeIf { it.exitCode == 0 && it.stdout.size <= MAX_SCRIPT_BYTES }?.stdout
            val diff = runner.run(top, listOf("diff", "--no-ext-diff", "--no-renames", "--no-color", "-U0", mergeBase, "--", path))
                .takeIf { it.exitCode == 0 && it.stdout.size <= MAX_DIFF_BYTES }
            ScriptDiff(base, head, diff?.let { DependencyDiff.parseHunks(String(it.stdout, Charsets.UTF_8)) })
        } catch (e: GitFailure) {
            Logging.getLogger(SelectionInputsService::class.java).info("TestImpact: {} could not be compared with the merge base ({})", path, e.message)
            ScriptDiff(null, head, null)
        }
    }

    private fun worktreeBytes(top: Path, path: String): ByteArray? = try {
        val root = normal(top)
        val file = root.resolve(path).normalize()
        if (file.startsWith(root) && Files.isRegularFile(file) && Files.size(file) <= MAX_SCRIPT_BYTES) Files.readAllBytes(file) else null
    } catch (_: IOException) {
        null
    } catch (_: InvalidPathException) {
        null
    }

    /** Keeps the tree a selection measured for the run that writes [snapshotFile]; null drops an earlier one. */
    fun offerCandidate(snapshotFile: Path, candidate: SnapshotCandidate?) {
        val key = normal(snapshotFile)
        if (candidate == null) candidates.remove(key) else candidates[key] = candidate
    }

    /** The tree the selection of this build measured for [snapshotFile], null when it offered none. */
    fun candidate(snapshotFile: Path): SnapshotCandidate? = candidates[normal(snapshotFile)]

    /** Keeps the listener that watches the run which may write [snapshotFile]. */
    fun watch(snapshotFile: Path, listener: GreenRunListener) {
        watches[normal(snapshotFile)] = listener
    }

    /** The listener of the run of this build that may write [snapshotFile], null when none started. */
    fun watched(snapshotFile: Path): GreenRunListener? = watches[normal(snapshotFile)]

    /** Records that the selection task of the Test task [taskKey] (its build-tree path, `:incl:test`) ran in this build. */
    fun markSelected(taskKey: String) {
        selected.add(taskKey)
    }

    /** False when the selection task of the Test task [taskKey] did not run in this build, for example under `-x`. */
    fun hasSelected(taskKey: String): Boolean = taskKey in selected

    /** True the first time [key] is asked in this build, false after: a warning that must appear once per build. */
    fun warnOnce(key: String): Boolean = warned.add(key)

    internal val memoizedDetections: Int get() = detections.size

    internal val memoizedScans: Int get() = scans.size

    internal val memoizedRootScans: Int get() = rootScans.size

    internal val memoizedGitReads: Int get() = gitReads.size

    fun changes(input: DetectionInput): ChangeDetection = detections.get(
        input.copy(
            projectDir = normal(input.projectDir),
            sourceRoots = input.sourceRoots.map(::normal).distinct(),
            ownSourceRoots = input.ownSourceRoots.map(::normal).distinct(),
            resourceRoots = input.resourceRoots.map(::normal).distinct(),
            classOutputDirs = input.classOutputDirs.map(::normal).distinct(),
            buildLogicRoots = input.buildLogicRoots.map(::normal).distinct(),
            settingsDir = input.settingsDir?.let(::normal),
        ),
    )

    /** [nestedJars] reads the Waves implementation entry of a class root as a path only; the smoke reach scans it itself. */
    fun seeds(classRoots: List<Path>, resourceRoots: List<Path>, nestedJars: Boolean = false): SeedResult =
        scans.get(Triple(keys(classRoots), keys(resourceRoots), nestedJars))

    /** The resource paths of the class roots without reading a file; the cheap way to ask whether a path is an entry. */
    fun entries(classRoots: List<Path>): SeedResult = entryScans.get(keys(classRoots))

    override fun close() {
        entryScans.clear()
        rootEntries.clear()
        detections.clear()
        gitReads.clear()
        topLevels.clear()
        repoIds.clear()
        scans.clear()
        rootScans.clear()
        selected.clear()
        warned.clear()
        contents.clear()
        hashers.clear()
        logicNamed.clear()
        scripts.clear()
        descriptors.clear()
        logic.clear()
        scriptDiffs.clear()
        candidates.clear()
        watches.clear()
        repositoryIds.clear()
        resultStores.clear()
        resultOffers.clear()
        resultWatches.clear()
    }

    private fun keys(roots: List<Path>): List<String> = roots.map { normal(it).toString() }.distinct().sorted()

    private fun normal(path: Path): Path = path.toAbsolutePath().normalize()

    private companion object {
        const val MAX_SCRIPT_BYTES = 512 * 1024
        const val MAX_DIFF_BYTES = 4 * 1024 * 1024
        const val RESULT_STORE_DIRECTORY = "caches/testimpact/results/v1"
    }
}
