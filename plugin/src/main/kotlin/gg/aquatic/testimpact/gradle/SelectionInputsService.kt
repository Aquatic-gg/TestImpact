package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeDetector
import gg.aquatic.testimpact.change.DetectionInput
import gg.aquatic.testimpact.change.internal.GitRead
import gg.aquatic.testimpact.fallback.BuildReach
import gg.aquatic.testimpact.fallback.LogicSources
import gg.aquatic.testimpact.gradle.internal.BuildLogicReader
import gg.aquatic.testimpact.incremental.ContentHash
import gg.aquatic.testimpact.incremental.GreenRunListener
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedScanner
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Shares what several Test tasks of one build ask for again and again: the git state of a repository and the seed
 * facts of each root. Each answer is computed once per distinct request, however many tasks ask at the same time; the
 * git state is read once per repository and base ref, and every project derives its own changes from it.
 */
internal abstract class SelectionInputsService : BuildService<BuildServiceParameters.None>, AutoCloseable {
    /** The repository of a project directory, a seam for tests. */
    internal var topLevelOf: (Path) -> Path? = { dir ->
        ChangeDetector.topLevel(DetectionInput(dir, null, emptyList(), emptyList(), emptyList(), emptyList()))
    }

    /** The git state of a repository against a base ref, a seam for tests. */
    internal var gitReadOf: (Path, String?) -> GitRead = { top, baseRef ->
        ChangeDetector.readGit(DetectionInput(top, baseRef, emptyList(), emptyList(), emptyList(), emptyList()))
    }

    private val topLevels = OncePerKey<Path, Path> { dir -> topLevelOf(dir) ?: dir }

    private val gitReads = OncePerKey<Pair<Path, String?>, GitRead> { key -> gitReadOf(key.first, key.second) }

    private val detections = OncePerKey<DetectionInput, ChangeDetection> { input ->
        val top = topLevels.get(input.projectDir)
        ChangeDetector.derive(gitReads.get(top to input.baseRef), input)
    }

    private val rootScans = OncePerKey<Pair<String, Boolean>, SeedResult> { (root, isClassRoot) ->
        val path = Path.of(root)
        if (isClassRoot) SeedScanner.scan(listOf(path), emptyList()) else SeedScanner.scan(emptyList(), listOf(path))
    }

    private val scans = OncePerKey<Pair<List<String>, List<String>>, SeedResult> { key ->
        SeedScanner.merge(key.first.map { rootScans.get(it to true) } + key.second.map { rootScans.get(it to false) })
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

    private val beyond = OncePerKey<BuildKey, Boolean> { (top, rootDir, scripts, modules) ->
        BuildReach.reachesBeyond(logic.get(top to rootDir), rootDir, scripts, modules) { script ->
            if (isFile(top, script)) scriptContent(top, null, script, false) else ""
        }
    }

    private val logicNamed = OncePerKey<Triple<Path, String, String>, Boolean> { (top, rootDir, path) ->
        BuildReach.namedByLogic(logic.get(top to rootDir), path)
    }

    private val selected: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val warned: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val candidates = ConcurrentHashMap<Path, SnapshotCandidate>()

    private val watches = ConcurrentHashMap<Path, GreenRunListener>()

    /** The top level of the repository around [dir], or [dir] itself when there is none. */
    fun topLevel(dir: Path): Path = topLevels.get(normal(dir))

    /** The [ContentHash] of [path] below [top], read once per build: a later read is for the end-of-run check, not here. */
    fun contentHash(top: Path, path: String): String = contents.get(normal(top) to path)

    /**
     * The text of a build script at the merge base ([base]) or in the worktree, null when it is missing, over
     * [MAX_SCRIPT_BYTES], not valid text or cannot be read; a caller that gets null must assume the worst.
     */
    fun scriptContent(top: Path, baseRef: String?, path: String, base: Boolean): String? {
        val bytes = if (base) baseBytes(top, baseRef, path) else worktreeBytes(top, path)
        if (bytes == null || bytes.size > MAX_SCRIPT_BYTES) return null
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    /**
     * The build logic of the build rooted at [rootDir] (repo-relative) in the worktree, read once per build. Never
     * throws: sources that could not be read in full come without texts.
     */
    fun logicSources(top: Path, rootDir: String): LogicSources = logic.get(normal(top) to rootDir)

    /**
     * Whether a project script of [scripts] (repo-relative, null for one outside the repository), the build logic or
     * a settings script of the build may get hold of another project, or of a file in one of [modules] (the
     * repo-relative directories of the projects other than the root), see [BuildReach.reachesBeyond]; decided once
     * per build from the worktree. A script that cannot be read counts.
     */
    fun reachesBeyond(top: Path, rootDir: String, scripts: List<String?>, modules: List<String>): Boolean =
        beyond.get(BuildKey(normal(top), rootDir, scripts, modules))

    private data class BuildKey(val top: Path, val rootDir: String, val scripts: List<String?>, val modules: List<String>)

    /** Whether the build logic of the build names the data file [path], see [BuildReach.namedByLogic]. */
    fun namedByLogic(top: Path, rootDir: String, path: String): Boolean =
        logicNamed.get(Triple(normal(top), rootDir, path))

    private fun isFile(top: Path, path: String): Boolean = try {
        Files.isRegularFile(top.resolve(path))
    } catch (_: InvalidPathException) {
        true
    }

    private fun baseBytes(top: Path, baseRef: String?, path: String): ByteArray? =
        (gitReads.get(normal(top) to baseRef) as? GitRead.Ok)?.before?.get(path)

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

    /** Records that the selection task of a Test task ran in this build. */
    fun markSelected(taskPath: String) {
        selected.add(taskPath)
    }

    /** False when the selection task of a Test task did not run in this build, for example under `-x`. */
    fun hasSelected(taskPath: String): Boolean = taskPath in selected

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

    fun seeds(classRoots: List<Path>, resourceRoots: List<Path>): SeedResult =
        scans.get(keys(classRoots) to keys(resourceRoots))

    /** The resource paths of the class roots without reading a file; the cheap way to ask whether a path is an entry. */
    fun entries(classRoots: List<Path>): SeedResult = entryScans.get(keys(classRoots))

    override fun close() {
        entryScans.clear()
        rootEntries.clear()
        detections.clear()
        gitReads.clear()
        topLevels.clear()
        scans.clear()
        rootScans.clear()
        selected.clear()
        warned.clear()
        contents.clear()
        hashers.clear()
        logicNamed.clear()
        beyond.clear()
        logic.clear()
        candidates.clear()
        watches.clear()
    }

    private fun keys(roots: List<Path>): List<String> = roots.map { normal(it).toString() }.distinct().sorted()

    private fun normal(path: Path): Path = path.toAbsolutePath().normalize()

    private companion object {
        const val MAX_SCRIPT_BYTES = 512 * 1024
    }
}
