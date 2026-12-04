package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.cache.CacheStamp
import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.results.ClosureKeys
import gg.aquatic.testimpact.results.DigestWriter
import gg.aquatic.testimpact.results.KeyInputs
import gg.aquatic.testimpact.results.KeyRefusal
import gg.aquatic.testimpact.results.LibraryDigest
import gg.aquatic.testimpact.results.NondeterminismPolicy
import gg.aquatic.testimpact.results.ResourceDigest
import gg.aquatic.testimpact.results.Taint
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.select.TestTaskInput
import gg.aquatic.testimpact.select.internal.GlobalClasses
import gg.aquatic.testimpact.select.internal.TestCandidates
import java.io.File
import java.nio.file.Path
import java.util.HexFormat

/** Builds the keys of the test classes of one task for [ResultCacheLookup]. */
internal object ResultCacheKeys {

    /**
     * @param onPath the files the test JVM runs against, in class path order.
     * @param toolchain the Java toolchain of the task; empty when unknown, which leaves the task without keys.
     * @param gradleVersion the running Gradle version.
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
        gradleVersion: String,
    ): ResultCacheLookup.Keys {
        if (toolchain.isEmpty()) return ResultCacheLookup.Keys.Unavailable("the Java toolchain of the task is unknown")
        if (ResultCacheRequest.UNREADABLE_ARGUMENTS in request.jvmArgs) {
            return ResultCacheLookup.Keys.Unavailable("the JVM arguments cannot be read")
        }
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
        val seedGraph = SeedGraph.of(scanned.inputs, rules)
        val fixtures = fixtureClasses(input, graph)
            ?: return ResultCacheLookup.Keys.Unavailable("the class graph is incomplete")
        val policy = NondeterminismPolicy(tests.graph.classes.toHashSet(), request.trust, fixtures)
        val closure = ClosureKeys.of(merged, seedGraph, contents(tests, others), policy)
        val globals = globalDigest(input, merged, closure)
            ?: return ResultCacheLookup.Keys.Unavailable("a class that acts on every test cannot be keyed")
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
            gradleVersion,
            globals,
        )
        val cacheable = TestCandidates.find(merged, tests.graph.classes).names
        val topLevel = tests.graph.classes.filter { merged.owner(it) == it }.distinct().sorted()
        return ResultCacheLookup.Keys.Available(
            cacheable,
            topLevel,
            { name -> closure.key(name)?.let(inputs::keyFor) },
            closure::refusal,
            { name -> taints(name, closure, seedGraph, policy) },
        )
    }

    /** The classes of the fixture roots, or null when they cannot be scanned completely: no trust is then lifted by guessing. */
    private fun fixtureClasses(input: TestTaskInput, graph: (List<Path>) -> ClassGraphResult): Set<String>? {
        if (input.fixtureRoots.isEmpty()) return emptySet()
        val fixtures = input.otherRoots.filter { normal(it) in input.fixtureRoots }
        val scan = graph(fixtures) as? ClassGraphResult.Known ?: return null
        if (scan.unreadable.isNotEmpty()) return null
        return scan.graph.classes.toHashSet()
    }

    /** The classes that keep [name] from having a key, one per reason, with the calls the policy refuses. */
    private fun taints(name: String, closure: ClosureKeys, seeds: SeedGraph, policy: NondeterminismPolicy): List<Taint> {
        val found = ArrayList<Taint>(2)
        closure.witness(name, KeyRefusal.NONDETERMINISTIC)?.let { source ->
            val refused = policy.refused(source, seeds.nondeterministicGroups(source))
            found.add(Taint(source, KeyRefusal.NONDETERMINISTIC, seeds.nondeterministicCalls(source).filter { it.group and refused != 0 }))
        }
        closure.witness(name, KeyRefusal.DYNAMIC)?.let { found.add(Taint(it, KeyRefusal.DYNAMIC)) }
        return found
    }

    /**
     * One digest of the closure keys of the classes that act on every test, or null when one of them has no key. A
     * class outside the scanned roots is a library class, covered by the library digest.
     */
    private fun globalDigest(input: TestTaskInput, graph: DependencyGraph, closure: ClosureKeys): String? {
        val writer = DigestWriter()
        for (name in GlobalClasses.of(input, graph).sorted()) {
            if (graph.facts(name) == null) continue
            for (member in listOf(name) + graph.ownedBy(name)) {
                val key = closure.key(member) ?: return null
                writer.text(member).bytes(key.toBytes())
            }
        }
        return HexFormat.of().formatHex(writer.finish())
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
