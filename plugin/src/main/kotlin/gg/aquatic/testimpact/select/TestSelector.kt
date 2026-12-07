package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassGraphScanner
import gg.aquatic.testimpact.graph.ClassFacts
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.SeedScanner
import gg.aquatic.testimpact.seed.internal.PackageNames
import gg.aquatic.testimpact.select.gradle.TestTaskCapture
import gg.aquatic.testimpact.select.internal.EngineCatalog
import gg.aquatic.testimpact.select.internal.GlobalClasses
import gg.aquatic.testimpact.select.internal.ReachResult
import gg.aquatic.testimpact.select.internal.ReverseReach
import gg.aquatic.testimpact.select.internal.TestCandidates
import java.nio.file.Path

/**
 * Chooses the test classes of one test task that a set of changes can affect. Pure and stateless: it reads class files
 * through [scan] and builds immutable graphs per call, so it holds no shared state and needs no dispatcher.
 *
 * Anything that cannot be decided soundly (unmapped change, unsupported framework or engine, a root that cannot be
 * scanned, any exception) is [Selection.Unknown], which the caller treats as "run everything". Errors are not caught.
 *
 * A single class file that cannot be read does not make the task unknown: it is listed in [Selection.Known.unreadable]
 * and, when something changed, counts as reached (its dependents are selected, reason
 * [SelectReason.UNREADABLE]), and a change in its package selects every candidate.
 */
internal object TestSelector {
    private const val MAX_PROBLEMS = 20
    private val DEFAULT_SEED_SCAN: (List<Path>) -> SeedResult = { SeedScanner.scan(it, emptyList()) }

    /**
     * @param input classpath roots, framework and engines of the task, already resolved.
     * @param seeds the changed classes; forced seeds make the result unknown without any file read.
     * @param scan reads the class files of a list of roots into a graph.
     */
    fun select(
        input: TestTaskInput,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult = { ClassGraphScanner.scan(it) },
    ): Selection = select(input, seeds, scan, SeedRules.NONE, DEFAULT_SEED_SCAN)

    /**
     * As above, also following the links bytecode does not show: [seedScan] reads the roots into seed facts, [rules]
     * adds the user's dynamic packages and the test classes that always run. An unreadable seed scan is
     * [SelectionUnknownReason.GRAPH_UNKNOWN].
     */
    fun select(
        input: TestTaskInput,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult,
        rules: SeedRules,
        seedScan: (List<Path>) -> SeedResult,
    ): Selection = select(input, seeds, scan, rules, seedScan, seedScan)

    /**
     * As above. When only files outside the known roots changed, [entryScan] (the entry paths of the roots, no file
     * read) decides whether any of them can be a copied resource before the seed facts are read.
     */
    fun select(
        input: TestTaskInput,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult,
        rules: SeedRules,
        entryScan: (List<Path>) -> SeedResult,
        seedScan: (List<Path>) -> SeedResult,
    ): Selection {
        seeds.forced?.let { return unknown(input, it.reason, it.detail) }
        unsupported(input)?.let { return it }
        return guarded(input, seeds, scan, rules, seedScan, entryScan, TestCandidates::find, roots = false)
    }

    /**
     * Walks from the changed classes to the given root classes instead of to the tests of a task: the same seed
     * mapping and links as [select], with [candidates] naming the roots (and no engine, global-extension or
     * `alwaysRun` rule, which only apply to tests). The roots of [input] are all in [TestTaskInput.otherRoots]. A
     * [Selection.Known] lists the roots that a change reaches, none for a change that cannot reach any of them.
     */
    fun reachRoots(
        input: TestTaskInput,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult,
        rules: SeedRules,
        entryScan: (List<Path>) -> SeedResult,
        seedScan: (List<Path>) -> SeedResult,
        candidates: (DependencyGraph, Collection<String>) -> TestCandidates,
    ): Selection {
        seeds.forced?.let { return unknown(input, it.reason, it.detail) }
        return guarded(input, seeds, scan, rules, seedScan, entryScan, candidates, roots = true)
    }

    private fun guarded(
        input: TestTaskInput,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult,
        rules: SeedRules,
        seedScan: (List<Path>) -> SeedResult,
        entryScan: (List<Path>) -> SeedResult,
        candidates: (DependencyGraph, Collection<String>) -> TestCandidates,
        roots: Boolean,
    ): Selection = try {
        analyse(input, seeds, scan, rules, seedScan, entryScan, candidates, roots)
    } catch (e: Exception) {
        unknown(input, SelectionUnknownReason.ANALYSIS_ERROR, "${e.javaClass.name}: ${e.message}")
    }

    /**
     * Selects for a captured task. Reading the classpath happens inside the same guard as the analysis, so a service
     * file or archive that cannot be read becomes [SelectionUnknownReason.ANALYSIS_ERROR] instead of failing the build.
     */
    fun select(
        capture: TestTaskCapture,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult = { ClassGraphScanner.scan(it) },
    ): Selection {
        seeds.forced?.let { return Selection.Unknown(capture.taskPath, it.reason, it.detail) }
        val input = try {
            capture.resolve()
        } catch (e: Exception) {
            return Selection.Unknown(
                capture.taskPath,
                SelectionUnknownReason.ANALYSIS_ERROR,
                "${e.javaClass.name}: ${e.message}",
            )
        }
        return select(input, seeds, scan)
    }

    private fun unsupported(input: TestTaskInput): Selection.Unknown? = when (input.framework) {
        TestFrameworkKind.TESTNG, TestFrameworkKind.OTHER ->
            unknown(input, SelectionUnknownReason.UNSUPPORTED_FRAMEWORK, input.framework.name)

        TestFrameworkKind.JUNIT4 -> null
        TestFrameworkKind.JUNIT_PLATFORM -> {
            val unknownEngines = input.engines.filterNot(EngineCatalog::isSupportedEngine)
            when {
                input.engines.isEmpty() -> unknown(
                    input,
                    SelectionUnknownReason.UNKNOWN_ENGINE,
                    "no JUnit Platform engine on the test runtime classpath",
                )

                unknownEngines.isNotEmpty() ->
                    unknown(input, SelectionUnknownReason.UNKNOWN_ENGINE, unknownEngines.sorted().joinToString(", "))

                else -> null
            }
        }
    }

    private fun analyse(
        input: TestTaskInput,
        seeds: SeedSet,
        scan: (List<Path>) -> ClassGraphResult,
        rules: SeedRules,
        seedScan: (List<Path>) -> SeedResult,
        entryScan: (List<Path>) -> SeedResult,
        findCandidates: (DependencyGraph, Collection<String>) -> TestCandidates,
        roots: Boolean,
    ): Selection {
        val tests = scan(input.testRoots)
        val others = scan(input.otherRoots)
        val problems = listOf(tests, others).flatMap { (it as? ClassGraphResult.Unknown)?.problems.orEmpty() }
        if (problems.isNotEmpty()) {
            return unknown(input, SelectionUnknownReason.GRAPH_UNKNOWN, describe(problems))
        }
        val testKnown = tests as ClassGraphResult.Known
        val testGraph = testKnown.graph
        val otherKnown = others as ClassGraphResult.Known
        val otherGraph = otherKnown.graph

        // The seed facts only add links to walk from a changed class, so with nothing changed, or only existing files that match no
        // entry of a root, they are not read at all.
        var seedUnreadable = emptyList<UnreadableClass>()
        val scanRoots = input.testRoots + input.otherRoots
        // A changed file of this build can only become an entry of the build's own outputs, never of an external module.
        var copied = emptyList<Seed>()
        if (seeds.others.isNotEmpty()) {
            when (val entries = entryScan(scanRoots.filter { it !in input.externalRoots })) {
                is SeedResult.Unknown -> return unknown(
                    input,
                    SelectionUnknownReason.GRAPH_UNKNOWN,
                    describe(entries.problems),
                )

                is SeedResult.Known -> copied = OtherResources.seeds(seeds.others, entries.inputs.resources)
            }
        }
        val needFacts = seeds.seeds.isNotEmpty() || copied.isNotEmpty() || seeds.data.isNotEmpty()
        val seedInputs = if (!needFacts) SeedInputs(emptyList(), emptyList()) else when (val scanned = seedScan(scanRoots)) {
            is SeedResult.Unknown -> return unknown(
                input,
                SelectionUnknownReason.GRAPH_UNKNOWN,
                describe(scanned.problems),
            )

            is SeedResult.Known -> {
                seedUnreadable = scanned.unreadable
                scanned.inputs
            }
        }

        // A name found by the class scan wins over the seed scan: same file, the graph message is the first one.
        val unreadableByName = HashMap<String, UnreadableClass>()
        for (item in seedUnreadable + otherKnown.unreadable + testKnown.unreadable) {
            unreadableByName[item.name] = item
        }
        val unreadable = unreadableByName.values.sortedWith(UnreadableClass.ORDER)

        val readable = testGraph.classes.mapNotNull(testGraph::facts) + otherGraph.classes.mapNotNull(otherGraph::facts)
        val known = readable.mapTo(HashSet()) { it.name }
        val graph = DependencyGraph.of(
            readable + unreadable.filter { it.name !in known }.map { ClassFacts.unreadable(it.name) },
        )

        val sources = graph.classes.mapNotNullTo(HashSet()) { graph.sourceOf(it) }
        val reachable = ArrayList<Seed>()
        for (seed in seeds.seeds) {
            if (seed.unverified) {
                // A relocated (shaded) copy keeps the file name but gains a package prefix.
                val related = seed.classes.any { graph.facts(it) != null } ||
                    seed.sourceKeys.any { key -> key in sources || sources.any { it.endsWith("/$key") } }
                if (!related) {
                    // A class the change removes is walked by name whatever module declared it: the base side is never
                    // checked against the classpath, so a kept sibling must not hide it (TIA-61).
                    if (seed.removed.isNotEmpty()) reachable.add(Seed(seed.origin, seed.removed, emptyList()))
                    continue
                }
                if (seed.classes.any { graph.facts(it) == null }) {
                    return unknown(
                        input,
                        SelectionUnknownReason.CHANGE_NOT_MAPPED,
                        "classes of ${seed.origin} could not be resolved",
                    )
                }
            }
            reachable.add(seed)
        }
        reachable.addAll(copied)

        val seedGraph = SeedGraph.of(seedInputs, rules)
        namedData(seeds.data, seedGraph)?.let { return unknown(input, SelectionUnknownReason.CHANGE_NOT_MAPPED, it) }
        unmappedResource(seeds.seeds + copied, seedInputs, graph, seedGraph)?.let {
            return unknown(input, SelectionUnknownReason.RESOURCE_NOT_MAPPED, it)
        }

        val candidates = findCandidates(graph, testGraph.classes + testKnown.unreadable.map { it.name })

        val candidateNames = candidates.names.toSet()
        val real = ReverseReach.reach(graph, reachable, candidateNames, seedGraph)
        // An unreadable class has unknown outgoing edges, so with a change in the task it counts as reached; it only
        // explains the tests no real change reaches.
        val stubs = if (reachable.isEmpty() || unreadable.isEmpty() || real.selected.size == candidates.names.size) {
            null
        } else {
            val stubSeeds = unreadable.map { Seed(it.location, listOf(it.name), emptyList()) }
            ReverseReach.reach(graph, stubSeeds, candidateNames, seedGraph)
        }
        val wholePackage = packageWide(reachable, unreadable) ?: foldedConstants(reachable, unreadable, graph)
        val covered = HashSet(real.selected)
        stubs?.let { covered.addAll(it.selected) }
        val global = if (!roots && wholePackage == null && covered.size < candidates.names.size) {
            val stubNames = if (stubs == null) emptyList() else unreadable.filter { it.name !in known }.map { it.name }
            reachedGlobal(input, graph, listOfNotNull(real, stubs), stubNames)
        } else {
            null
        }
        val always = if (roots) emptySet() else rules.alwaysRun(candidates.names).toSet()

        val selected = candidates.names.mapNotNull { name ->
            val recognised = candidates.isRecognised(name)
            val own = real.pathTo(name)
            val stub = if (own == null) stubs?.pathTo(name) else null
            when {
                own != null -> SelectedTest(name, own, SelectReason.REACHED, recognised)
                stub != null -> SelectedTest(name, stub, SelectReason.UNREADABLE, recognised)
                wholePackage != null -> SelectedTest(name, wholePackage, SelectReason.UNREADABLE, recognised)
                global != null -> SelectedTest(name, global, SelectReason.GLOBAL, recognised)
                name in always -> SelectedTest(
                    name,
                    ReachPath("alwaysRun", name, emptyList()),
                    SelectReason.ALWAYS_RUN,
                    candidates.isRecognised(name),
                )

                else -> null
            }
        }
        return Selection.Known(input.taskPath, selected, candidates.recognisedCount, candidates.names.size, unreadable)
    }

    /**
     * The detail of the first changed data file that a string of the task names, null when none is named: such a file
     * may be read by a test through its path, which the class graph does not follow, so the task runs in full.
     */
    private fun namedData(data: List<OtherChange>, graph: SeedGraph): String? {
        for (change in data) {
            if (change.paths.any(graph::namesFile)) return "data file ${change.origin} is named by a string of the task"
        }
        return null
    }

    /**
     * The detail of the first changed resource the graph cannot prove a reader for, null when every one can be walked.
     * A resource narrows only when its entry exists in a class root of the task (a source folder alone does not
     * count: processing may rename, move or exclude the file), its directory is the package of a scanned class
     * (root-level files, `META-INF`, `db`, `templates` and `static` are read by libraries under fixed names, which
     * bytecode does not show) and every reader is known, see [SeedGraph.isAttributed]: a class holds its full path
     * and no string of the task may name the file or its directory in another way; a loader of unknown name alone
     * does not count. A package directory does not rule out a library convention: a file named after a class beside
     * it (a mapper or mapping XML, a test context) is read for that class, which [SeedGraph.dependents] returns.
     */
    private fun unmappedResource(
        seeds: List<Seed>,
        inputs: SeedInputs,
        graph: DependencyGraph,
        seedGraph: SeedGraph,
    ): String? {
        if (seeds.none { it.resources.isNotEmpty() }) return null
        val entries = inputs.resources.filter { it.onClassRoot }.mapTo(HashSet()) { it.path.replace('\\', '/') }
        val packages = graph.classes.mapTo(HashSet()) { PackageNames.of(it) }
        for (seed in seeds) {
            for (raw in seed.resources) {
                val path = raw.replace('\\', '/').removePrefix("/")
                val directory = path.substringBeforeLast('/', "").replace('/', '.')
                val reason = when {
                    path !in entries -> "no entry on the task's roots"
                    directory.isEmpty() || directory !in packages -> "not in a package of a scanned class"
                    !seedGraph.isAttributed(SeedGraph.resourceNode(path)) -> "no known reader"
                    else -> null
                }
                if (reason != null) return "${seed.origin} ($reason)"
            }
        }
        return null
    }

    /**
     * An unreadable class may use a class of its own package through a constant or typealias that compiled into its
     * code and left no reference, and its outgoing links are not known, so the first changed class sharing a package
     * with an unreadable class selects every candidate.
     */
    private fun packageWide(seeds: List<Seed>, unreadable: List<UnreadableClass>): ReachPath? {
        if (unreadable.isEmpty()) return null
        for (seed in seeds) {
            val packages = seed.classes.mapTo(HashSet()) { it.substringBeforeLast('.', "") } +
                seed.sourceKeys.map { it.substringBeforeLast('/', "").replace('/', '.') }
            val hit = unreadable.firstOrNull { it.name.substringBeforeLast('.', "") in packages } ?: continue
            return ReachPath(seed.origin, hit.name, emptyList())
        }
        return null
    }

    /**
     * A compiler folds a constant into the classes that use it and leaves no reference, so an unreadable class (whose
     * code is not known) may use any constant of a changed class and re-export it. A changed class that owns a constant,
     * or whose facts are missing, together with an unreadable class therefore selects every candidate.
     */
    private fun foldedConstants(seeds: List<Seed>, unreadable: List<UnreadableClass>, graph: DependencyGraph): ReachPath? {
        val first = unreadable.firstOrNull() ?: return null
        val unreadableNames = unreadable.mapTo(HashSet()) { it.name }
        for (seed in seeds) {
            val classes = seed.classes.flatMap { listOf(it) + graph.ownedBy(graph.owner(it)) } +
                graph.classes.filter { name ->
                    val source = graph.sourceOf(name)
                    source != null && seed.sourceKeys.any { source == it || source.endsWith("/$it") }
                }
            val owns = seed.classes.any { it in unreadableNames || graph.facts(it) == null } ||
                classes.any { graph.facts(it)?.constantFields?.isNotEmpty() == true }
            if (owns) return ReachPath(seed.origin, first.name, emptyList())
        }
        return null
    }

    /**
     * [unreadableNames] are classes without facts: with a Kotest engine any of them may be a project configuration or
     * an auto-scanned class, which no supertype or annotation shows, so each counts as one.
     */
    private fun reachedGlobal(
        input: TestTaskInput,
        graph: DependencyGraph,
        reaches: List<ReachResult>,
        unreadableNames: List<String>,
    ): ReachPath? {
        val possible = if (input.engines.any(EngineCatalog::isKotestEngine)) unreadableNames else emptyList()
        for (name in (GlobalClasses.of(input, graph) + possible).sorted()) {
            for (member in listOf(name) + graph.ownedBy(name)) {
                for (reach in reaches) reach.pathToClass(member)?.let { return it }
            }
        }
        return null
    }

    private fun describe(problems: List<ClassProblem>): String {
        val shown = problems.take(MAX_PROBLEMS).joinToString("; ") { "${it.location}: ${it.message}" }
        val more = problems.size - MAX_PROBLEMS
        return if (more > 0) "$shown; and $more more" else shown
    }

    private fun unknown(input: TestTaskInput, reason: SelectionUnknownReason, detail: String) =
        Selection.Unknown(input.taskPath, reason, detail)
}
