package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.cache.CacheStamp
import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.results.ClosureKeys
import gg.aquatic.testimpact.results.KeyInputs
import gg.aquatic.testimpact.results.LibraryDigest
import gg.aquatic.testimpact.results.ResourceDigest
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.select.TestTaskInput
import gg.aquatic.testimpact.select.internal.TestCandidates
import java.io.File
import java.nio.file.Path

/** Builds the keys of the test classes of one task for [ResultCacheLookup]. */
internal object ResultCacheKeys {

    /**
     * @param onPath the files the test JVM runs against, in class path order.
     * @param toolchain the Java toolchain of the task, empty when unknown.
     * @param graph scans class roots, a seam for the build's shared service.
     * @param seeds scans class roots and resource roots for seed facts.
     */
    fun of(
        input: TestTaskInput,
        onPath: Set<File>,
        resourceRoots: List<Path>,
        rules: SeedRules,
        request: ResultCacheRequest,
        toolchain: String,
        filterFingerprint: String,
        graph: (List<Path>) -> ClassGraphResult,
        seeds: (List<Path>, List<Path>) -> SeedResult,
        libraries: LibraryDigest,
    ): ResultCacheLookup.Keys {
        val tests = graph(input.testRoots)
        val others = graph(input.otherRoots)
        if (tests !is ClassGraphResult.Known || others !is ClassGraphResult.Known) {
            return ResultCacheLookup.Keys.Unavailable("the class graph is incomplete")
        }
        if (tests.unreadable.isNotEmpty() || others.unreadable.isNotEmpty()) {
            return ResultCacheLookup.Keys.Unavailable("some classes could not be read")
        }
        val roots = input.testRoots + input.otherRoots
        val scanned = seeds(roots, resourceRoots)
        if (scanned !is SeedResult.Known || scanned.unreadable.isNotEmpty()) {
            return ResultCacheLookup.Keys.Unavailable("the seed facts are incomplete")
        }
        val projectRoots = roots.map(::normal).filter { it !in input.externalRoots }.distinct()
        val libraryDigests = onPath.map { normal(it.toPath()) }.filter { it !in projectRoots }.distinct().map {
            libraries.of(it) ?: return ResultCacheLookup.Keys.Unavailable("a class path entry cannot be digested")
        }
        val resources = ResourceDigest.of(projectRoots)
            ?: return ResultCacheLookup.Keys.Unavailable("the resources cannot be digested")

        val readable = (tests.graph.classes.mapNotNull(tests.graph::facts) + others.graph.classes.mapNotNull(others.graph::facts))
        val merged = DependencyGraph.of(readable)
        val closure = ClosureKeys.of(merged, SeedGraph.of(scanned.inputs, rules), contents(tests, others))
        val inputs = KeyInputs(
            CacheStamp.current.pluginVersion,
            input.taskPath,
            toolchain,
            System.getProperty("os.name").orEmpty(),
            System.getProperty("os.arch").orEmpty(),
            filterFingerprint,
            request.jvmArgs,
            request.environment,
            request.workingDir,
            libraryDigests,
            resources,
        )
        val cacheable = TestCandidates.find(merged, tests.graph.classes).names
        val topLevel = tests.graph.classes.filter { merged.owner(it) == it }.distinct().sorted()
        return ResultCacheLookup.Keys.Available(
            cacheable,
            topLevel,
            { name -> closure.key(name)?.let(inputs::keyFor) },
            closure::refusal,
        )
    }

    /** A class found in both scans with different content has no key: which one runs depends on the class path order. */
    private fun contents(tests: ClassGraphResult.Known, others: ClassGraphResult.Known): Map<String, ContentKey> {
        val merged = HashMap(others.contents)
        for ((name, key) in tests.contents) {
            val other = merged.putIfAbsent(name, key)
            if (other != null && other != key) merged.remove(name)
        }
        return merged
    }

    private fun normal(path: Path): Path = path.toAbsolutePath().normalize()
}
