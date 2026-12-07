package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.DataFiles
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.internal.PackageNames
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.select.Seed
import gg.aquatic.testimpact.select.Seeds
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import gg.aquatic.testimpact.select.TestFrameworkKind
import gg.aquatic.testimpact.select.TestSelector
import gg.aquatic.testimpact.select.TestTaskInput
import gg.aquatic.testimpact.select.internal.TestCandidates

/**
 * Decides whether the smoke run can be skipped for a change set: only when nothing the change touches can reach a
 * class the smoke server loads. Pure: it reads class files through the functions of the request and never writes.
 *
 * The first rung that applies wins; every rung but the last answers run, so anything unproven runs:
 * not configured, no base, analysis error, red memory, build input, resource, unknown file (a data file that no build
 * script names and no smoke set owns passes to the seeds), graph unknown, change not
 * mapped, resource not mapped, outside graph, harness changed, root missing, dynamic loading, reached, and only then unreached.
 */
internal object SmokeReach {
    private const val SHOWN = 5
    private const val TASK = ":smoke"
    private val BUILD_INPUT = setOf(FullRunRule.DEPENDENCY_CHANGE, FullRunRule.TOOLCHAIN_CHANGE, FullRunRule.BUILD_LOGIC)
    private val NOT_MAIN = setOf("test", "jmh")

    fun decide(request: SmokeRequest): SmokeDecision {
        if (request.universe.isEmpty()) return run(SmokeReason.NOT_CONFIGURED, "no smoke classpath is configured")
        val detection = request.detection
        if (detection is ChangeDetection.Unknown) return unknownChanges(detection)
        detection as ChangeDetection.Known
        redMemory(request.red)?.let { return it }
        changeFiles(detection, request)?.let { return it }
        if (request.nestedProblems.isNotEmpty()) return run(SmokeReason.GRAPH_UNKNOWN, shown(request.nestedProblems))

        val scanned = when (val result = request.scan(request.universe)) {
            is ClassGraphResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
            is ClassGraphResult.Known -> result
        }
        val graph = scanned.graph
        val unreadable = scanned.unreadable.mapTo(HashSet()) { it.name }
        val classes = graph.classes + unreadable
        val topLevel = classes.filter { graph.owner(it) == it }

        val seedResult by lazy { request.seedScan(request.universe) }
        val descriptors = request.descriptors(request.universe, request.nested)
        val plain = descriptors.entries.isEmpty() && descriptors.problems.isEmpty()
        val inputs: SeedInputs? = if (plain) null else when (val result = seedResult) {
            is SeedResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
            is SeedResult.Known -> result.inputs
        }
        // The test framework and the harness load every element that is no plugin jar, so every class of them is a root.
        // Without any descriptor entry every class of the classpath already is one.
        val harness = if (descriptors.entries.isEmpty() || descriptors.harness.isEmpty()) null else {
            when (val result = request.scan(descriptors.harness)) {
                is ClassGraphResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
                is ClassGraphResult.Known -> result
            }
        }
        val harnessClasses = harness?.let { known -> known.graph.classes + known.unreadable.map { it.name } }.orEmpty()
        val roots = SmokeRoots.resolve(classes, topLevel, descriptors, request.patterns, inputs?.resources.orEmpty(), harnessClasses)

        val input = TestTaskInput(TASK, emptyList(), request.universe, TestFrameworkKind.JUNIT4)
        val emptyGraph = ClassGraphResult.Known(DependencyGraph.of(emptyList()))
        val seedSet = Seeds.from(detection)
        val selection = when (
            val result = TestSelector.reachRoots(
                input,
                seedSet,
                { paths -> if (paths.isEmpty()) emptyGraph else scanned },
                request.rules,
                request.entryScan,
                { seedResult },
                { candidateGraph, _ ->
                    TestCandidates.of(roots.names.filter { candidateGraph.facts(it) != null }.map(candidateGraph::owner))
                },
            )
        ) {
            is Selection.Unknown -> return run(unknownReason(result.reason), result.detail)
            is Selection.Known -> result
        }
        val sources = graph.classes.mapNotNullTo(HashSet()) { graph.sourceOf(it) }
        val seeds = seedSet.seeds
        val inGraph = seeds.filter { related(it, graph, sources) }
        seeds.firstOrNull { mainLike(it.origin) && !startsWalk(it, graph, sources) }?.let {
            return run(SmokeReason.OUTSIDE_GRAPH, "${it.origin} declares no class of the smoke classpath")
        }
        // The walk starts at classes that were read, so a changed class it cannot start from must not pass as unreached.
        seeds.firstNotNullOfOrNull { seed -> seed.classes.firstOrNull { it in unreadable }?.let { seed.origin to it } }?.let { (origin, name) ->
            return run(SmokeReason.OUTSIDE_GRAPH, "$origin declares $name, a class file of the smoke classpath that cannot be read")
        }
        val held = classes.toHashSet()
        if (seeds.any { it.classes.isNotEmpty() }) {
            val named = when (val result = seedResult) {
                is SeedResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
                is SeedResult.Known -> result.inputs
            }
            AbsentClasses.named(seeds, graph, held, named)?.let { return run(SmokeReason.OUTSIDE_GRAPH, it) }
        }
        // The classpath is built from the changed tree, so it cannot show what used a class that is gone.
        gone(detection.files, held)?.let { return run(SmokeReason.OUTSIDE_GRAPH, it) }
        // One class of a source on the classpath does not vouch for the others: an output may be split over two jars.
        seeds.firstNotNullOfOrNull { seed -> split(seed, held)?.let { seed.origin to it } }?.let { (origin, name) ->
            return run(
                SmokeReason.OUTSIDE_GRAPH,
                "$origin declares $name, which the smoke classpath does not hold beside the other classes of the file",
            )
        }
        seeds.firstOrNull { !mainLike(it.origin) && it in inGraph }?.let {
            return run(SmokeReason.HARNESS_CHANGED, "${it.origin} is code of the smoke harness")
        }
        // A change of the harness is its own reason: the smoke run is the only check of it, whatever its source set is called.
        harness?.let { known -> harnessSeeds(seeds, known).firstOrNull() }?.let {
            return run(
                SmokeReason.HARNESS_CHANGED,
                "${it.origin} is code of the smoke harness: its classes sit in an element of the smoke classpath that is no plugin jar",
            )
        }
        seeds.firstOrNull { smokeSet(it.origin) }?.let {
            return run(SmokeReason.HARNESS_CHANGED, "${it.origin} is code of the smoke harness")
        }
        if (roots.problems.isNotEmpty()) return run(SmokeReason.ROOT_MISSING, shown(roots.problems))
        if (!roots.everything && inGraph.isNotEmpty()) {
            unrootedEntrypoint(request, roots.names)?.let { return run(SmokeReason.DYNAMIC_LOADING, it) }
        }
        if (!roots.everything && inGraph.isNotEmpty() && inputs != null) {
            dynamicVeto(DynamicVeto.find(graph, inputs, request.rules, roots.names, unreadable, loaderClasses(request, roots.names)), inGraph)
                ?.let { return run(SmokeReason.DYNAMIC_LOADING, it) }
        }
        if (selection.tests.isNotEmpty()) {
            val first = selection.tests.first()
            return SmokeDecision(
                SmokeReason.REACHED,
                "${selection.tests.size} smoke roots reached, first ${first.className} from ${first.path.origin}",
                selection.tests.take(SmokeDecision.MAX_REACHED).map { it.path },
            )
        }
        if (roots.everything) {
            inGraph.firstOrNull()?.let {
                return run(SmokeReason.REACHED, "${it.origin} declares a class of the smoke classpath, where every class is a root")
            }
        }
        return SmokeDecision(SmokeReason.UNREACHED, "no changed class reaches a smoke root")
    }

    /**
     * Why a plugin jar with a nested jar starts a class no walk starts from, as a sentence; null when the loader manifest
     * of every such jar names a smoke root of its nested jar. The Waves loader loads the manifest entry point of every
     * plugin by name (its own and each dependant's, from code of the Waves jar), so an entry point that is missing,
     * cannot be parsed strictly, lies outside the nested jar or is no root (a name without a package, for one, is no
     * root) starts code that nothing the walk reaches accounts for. This holds whether or not the loader is exempt.
     */
    private fun unrootedEntrypoint(request: SmokeRequest, roots: Collection<String>): String? {
        val rootSet = roots.toHashSet()
        for ((nested, outer) in request.nested.entries.sortedBy { it.value.toString() }) {
            val jar = outer.fileName
            val entrypoint = LoaderManifest.entrypoint(outer)
                ?: return "$jar: its loader manifest names no entry point that can be trusted, and the Waves loader loads the entry point of every plugin by name"
            val inside = (request.scan(listOf(nested)) as? ClassGraphResult.Known)?.graph?.classes
            if (inside == null || entrypoint !in inside) {
                return "$jar: the entry point $entrypoint of its loader manifest is no class of its nested jar, and the Waves loader loads it by name"
            }
            if (entrypoint !in rootSet) {
                return "$jar: the entry point $entrypoint of its loader manifest is no smoke root, and the Waves loader loads it by name"
            }
        }
        return null
    }

    /**
     * The classes of each plugin jar whose nested jar holds the entry point that the loader manifest of the plugin jar
     * names: the loader hands over to that class. A manifest that cannot be parsed strictly (see [LoaderManifest]), or
     * names a class outside the nested jar, or one that is no smoke root, hands nothing over (a root is what the walk
     * starts from, so an entry point that is no root is not known to be reached); a resource of the nested jar does not
     * count, it is not what the loader reads. A jar whose scan fails is not in it.
     */
    private fun loaderClasses(request: SmokeRequest, roots: Collection<String>): Set<String> {
        val loaders = HashSet<String>()
        for ((nested, outer) in request.nested) {
            val inside = (request.scan(listOf(nested)) as? ClassGraphResult.Known)?.graph?.classes ?: continue
            val entrypoint = LoaderManifest.entrypoint(outer) ?: continue
            if (entrypoint !in inside || entrypoint !in roots) continue
            val own = request.scan(listOf(outer)) as? ClassGraphResult.Known ?: continue
            loaders.addAll(own.graph.classes)
        }
        return loaders
    }

    /**
     * What a hit that acts on any class, or on the package of a changed class, makes of the change, as a sentence; null
     * when no hit can act on a changed class. A changed source whose package cannot be told counts as in every scope.
     */
    private fun dynamicVeto(hits: List<DynamicHit>, changed: List<Seed>): String? {
        val packages = changed.map { seed ->
            seed.classes.map(PackageNames::of).ifEmpty { seed.sourceKeys.map { it.substringBeforeLast('/', "").replace('/', '.') } }
        }
        for (hit in hits) {
            val scope = hit.scope
            if (scope !is DynamicScope.Packages) return hit.describe()
            for (seedPackages in packages) {
                if (seedPackages.isEmpty()) return hit.describe()
                seedPackages.firstOrNull(scope::covers)?.let { return hit.describeFor(it) }
            }
        }
        return null
    }

    private fun unknownChanges(detection: ChangeDetection.Unknown): SmokeDecision {
        val failed = FallbackRules.forChanges(detection)?.rule == FullRunRule.ANALYSIS_ERROR
        val reason = if (failed) SmokeReason.ANALYSIS_ERROR else SmokeReason.NO_BASE
        return run(reason, "${detection.reason}: ${detection.detail}")
    }

    private fun redMemory(red: RedState): SmokeDecision? {
        if (!red.fullRunRequired && red.red.isEmpty() && !red.unknownFailure) return null
        val detail = if (red.red.isEmpty()) "a green run of every test class is owed" else "red: ${red.red.sorted().take(SHOWN).joinToString(", ")}"
        return run(SmokeReason.RED_MEMORY, detail)
    }

    /** The rungs decided from the changed files alone: build input, resource, unknown file. */
    private fun changeFiles(detection: ChangeDetection.Known, request: SmokeRequest): SmokeDecision? {
        FallbackRules.forChanges(detection)?.takeIf { it.rule in BUILD_INPUT }?.let {
            return run(SmokeReason.BUILD_INPUT, "${it.rule.id}: ${it.detail}")
        }
        detection.files.firstOrNull { file -> sides(file).any { it == FileKind.BUILD_LOGIC } }?.let {
            return run(SmokeReason.BUILD_INPUT, "build-logic: ${it.path}")
        }
        detection.files.firstOrNull { file -> sides(file).any { it == FileKind.RESOURCE } }?.let {
            return run(SmokeReason.RESOURCE, it.path)
        }
        val unknown = detection.files.firstOrNull { file ->
            FullRunRule.UNKNOWN_FILE_TYPE in FallbackRules.firedBy(detection.copy(files = listOf(file))) &&
                !(isNarrowedData(file) && sides(file).isNotEmpty() && !named(file, request))
        }
        return unknown?.let {
            val byName = isNarrowedData(it) && sides(it).isNotEmpty()
            run(SmokeReason.UNKNOWN_FILE, if (byName) "${it.path} is named by a build script or the build logic" else it.path)
        }
    }

    /**
     * Whether every side of a file is plain data that no configured source folder holds and no smoke set owns: only a
     * string of the smoke classpath can read it, so the seeds answer for it unless a script names it.
     */
    private fun isNarrowedData(file: ChangedFile): Boolean =
        listOfNotNull(file.before, file.after).all { it.kind == FileKind.OTHER && DataFiles.isNarrowed(it) && !smokeSet(it.path) }

    private fun named(file: ChangedFile, request: SmokeRequest): Boolean =
        listOfNotNull(file.before, file.after).any { request.dataNamed(it.path) }

    private fun sides(file: ChangedFile): List<FileKind> = listOfNotNull(file.before?.kind, file.after?.kind)

    /** Whether a changed source declares a class of the classpath, or a source file of it (a relocated copy keeps the name). */
    private fun related(seed: Seed, graph: DependencyGraph, sources: Set<String>): Boolean {
        if (seed.classes.any { graph.facts(it) != null }) return true
        return seed.sourceKeys.any { key -> key in sources || sources.any { it.endsWith("/$key") } }
    }

    /** Whether the walk has a class to start from: a class of the seed that was read, or one compiled from its source file. */
    private fun startsWalk(seed: Seed, graph: DependencyGraph, sources: Set<String>): Boolean =
        seed.classes.any { graph.facts(it) != null } || seed.sourceKeys.any { it in sources }

    /**
     * A class that a changed source declared before the change and no longer does, when the classpath does not hold it
     * either, as a sentence; also a source whose earlier classes cannot be told. Null when no class is gone.
     */
    private fun gone(files: List<ChangedFile>, held: Set<String>): String? {
        for (file in files.sortedBy { it.path }) {
            val before = file.before?.takeIf { it.kind == FileKind.SOURCE } ?: continue
            if (!before.classesResolved) {
                return "the classes ${before.path} declared before the change cannot be told, so one of them may be gone"
            }
            val kept = file.after?.takeIf { it.kind == FileKind.SOURCE }?.classes.orEmpty()
            val name = before.classes.firstOrNull { it !in kept && it !in held } ?: continue
            return "${file.path} no longer declares $name, and the smoke classpath cannot show what used a class that is gone"
        }
        return null
    }

    /** A class of a main-like source that the classpath does not hold while it holds another class of the same source. */
    private fun split(seed: Seed, held: Set<String>): String? {
        if (!mainLike(seed.origin) || seed.classes.none { it in held }) return null
        return seed.classes.firstOrNull { it !in held }
    }

    /** The changed sources that declare a class of the harness elements [scanned], readable or not. */
    private fun harnessSeeds(seeds: List<Seed>, scanned: ClassGraphResult.Known): List<Seed> {
        val graph = scanned.graph
        val unreadable = scanned.unreadable.mapTo(HashSet()) { it.name }
        val sources = graph.classes.mapNotNullTo(HashSet()) { graph.sourceOf(it) }
        return seeds.filter { seed -> related(seed, graph, sources) || seed.classes.any { it in unreadable } }
    }

    /**
     * A source whose classes a smoke run may load without the test framework: below `src/<set>` where the set is not
     * `test` or `jmh` and its name does not end in `Test` or `Tests`. Every other set counts (`main`, `testFixtures`,
     * `bootstrap`, a custom set), and so does a path with no source set.
     */
    private fun mainLike(path: String): Boolean {
        val set = sourceSet(path) ?: return true
        return set !in NOT_MAIN && !set.endsWith("Test") && !set.endsWith("Tests")
    }

    /**
     * A source below a set whose name contains `smoke` (`smokeTest`, `smoke`, `smokeHarness`): the harness, whatever the
     * kind of the set and whether or not its classes are on the classpath.
     */
    private fun smokeSet(path: String): Boolean = sourceSet(path)?.contains("smoke", ignoreCase = true) == true

    private fun sourceSet(path: String): String? {
        val parts = path.replace('\\', '/').split('/')
        val index = parts.indexOf("src")
        return if (index < 0 || index + 1 >= parts.size) null else parts[index + 1]
    }

    private fun unknownReason(reason: SelectionUnknownReason): SmokeReason = when (reason) {
        SelectionUnknownReason.GRAPH_UNKNOWN -> SmokeReason.GRAPH_UNKNOWN
        SelectionUnknownReason.CHANGE_NOT_MAPPED -> SmokeReason.CHANGE_NOT_MAPPED
        SelectionUnknownReason.RESOURCE_NOT_MAPPED -> SmokeReason.RESOURCE_NOT_MAPPED
        SelectionUnknownReason.CHANGES_UNKNOWN,
        SelectionUnknownReason.ANALYSIS_ERROR,
        SelectionUnknownReason.UNSUPPORTED_FRAMEWORK,
        SelectionUnknownReason.UNKNOWN_ENGINE,
        -> SmokeReason.ANALYSIS_ERROR
    }

    private fun describe(problems: List<ClassProblem>): String = shown(problems.map { "${it.location}: ${it.message}" })

    private fun shown(items: List<String>): String {
        val more = items.size - SHOWN
        return items.take(SHOWN).joinToString("; ") + if (more > 0) "; and $more more" else ""
    }

    private fun run(reason: SmokeReason, detail: String): SmokeDecision = SmokeDecision.run(reason, detail)
}
