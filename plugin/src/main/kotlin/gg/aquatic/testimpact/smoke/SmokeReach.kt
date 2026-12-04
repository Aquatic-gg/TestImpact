package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.SeedInputs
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
 * not configured, no base, analysis error, red memory, build input, resource, unknown file, graph unknown, change not
 * mapped, resource not mapped, outside graph, harness changed, root missing, dynamic loading, reached, and only then unreached.
 */
internal object SmokeReach {
    private const val SHOWN = 5
    private const val TASK = ":smoke"
    private val BUILD_INPUT = setOf(FullRunRule.DEPENDENCY_CHANGE, FullRunRule.TOOLCHAIN_CHANGE, FullRunRule.BUILD_LOGIC)
    private val NOT_MAIN = setOf("test", "testFixtures", "jmh")

    fun decide(request: SmokeRequest): SmokeDecision {
        if (request.universe.isEmpty()) return run(SmokeReason.NOT_CONFIGURED, "no smoke classpath is configured")
        val detection = request.detection
        if (detection is ChangeDetection.Unknown) return unknownChanges(detection)
        detection as ChangeDetection.Known
        redMemory(request.red)?.let { return it }
        changeFiles(detection)?.let { return it }

        val scanned = when (val result = request.scan(request.universe)) {
            is ClassGraphResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
            is ClassGraphResult.Known -> result
        }
        val graph = scanned.graph
        val unreadable = scanned.unreadable.mapTo(HashSet()) { it.name }
        val classes = graph.classes + unreadable
        val topLevel = classes.filter { graph.owner(it) == it }

        val seedResult by lazy { request.seedScan(request.universe) }
        val descriptors = request.descriptors(request.universe)
        val plain = descriptors.entries.isEmpty() && descriptors.problems.isEmpty() && request.patterns.isEmpty()
        val inputs: SeedInputs? = if (plain) null else when (val result = seedResult) {
            is SeedResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
            is SeedResult.Known -> result.inputs
        }
        val roots = SmokeRoots.resolve(classes, topLevel, descriptors, request.patterns, inputs?.resources.orEmpty())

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
        seeds.firstOrNull { mainLike(it.origin) && it !in inGraph }?.let {
            return run(SmokeReason.OUTSIDE_GRAPH, "${it.origin} declares no class of the smoke classpath")
        }
        seeds.firstOrNull { !mainLike(it.origin) && (it in inGraph || smokeSet(it.origin)) }?.let {
            return run(SmokeReason.HARNESS_CHANGED, "${it.origin} is code of the smoke harness")
        }
        // The test framework loads the harness, not the server, so no root reaches it whatever its source set is called.
        val harness = if (descriptors.harness.isEmpty() || inGraph.isEmpty()) emptySet() else {
            when (val result = request.scan(descriptors.harness)) {
                is ClassGraphResult.Unknown -> return run(SmokeReason.GRAPH_UNKNOWN, describe(result.problems))
                is ClassGraphResult.Known -> harnessSeeds(inGraph, result)
            }
        }
        seeds.firstOrNull { it in harness }?.let {
            return run(SmokeReason.HARNESS_CHANGED, "${it.origin} is code of the smoke harness: its classes sit in a class directory without a plugin descriptor")
        }
        if (roots.problems.isNotEmpty()) return run(SmokeReason.ROOT_MISSING, shown(roots.problems))
        if (!roots.everything && inGraph.isNotEmpty() && inputs != null) {
            DynamicVeto.find(graph, inputs, request.rules, roots.names, unreadable)?.let {
                return run(SmokeReason.DYNAMIC_LOADING, it.describe())
            }
        }
        if (selection.tests.isNotEmpty()) {
            val first = selection.tests.first()
            return SmokeDecision(
                SmokeReason.REACHED,
                "${selection.tests.size} smoke roots reached, first ${first.className} from ${first.path.origin}",
                selection.tests.take(SmokeDecision.MAX_REACHED).map { it.path },
            )
        }
        return SmokeDecision(SmokeReason.UNREACHED, "no changed class reaches a smoke root")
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
    private fun changeFiles(detection: ChangeDetection.Known): SmokeDecision? {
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
            FullRunRule.UNKNOWN_FILE_TYPE in FallbackRules.firedBy(detection.copy(files = listOf(file)))
        }
        return unknown?.let { run(SmokeReason.UNKNOWN_FILE, it.path) }
    }

    private fun sides(file: ChangedFile): List<FileKind> = listOfNotNull(file.before?.kind, file.after?.kind)

    /** Whether a changed source declares a class of the classpath, or a source file of it (a relocated copy keeps the name). */
    private fun related(seed: Seed, graph: DependencyGraph, sources: Set<String>): Boolean {
        if (seed.classes.any { graph.facts(it) != null }) return true
        return seed.sourceKeys.any { key -> key in sources || sources.any { it.endsWith("/$key") } }
    }

    /** The changed sources that declare a class of the harness directories [scanned], readable or not. */
    private fun harnessSeeds(seeds: List<Seed>, scanned: ClassGraphResult.Known): Set<Seed> {
        val graph = scanned.graph
        val unreadable = scanned.unreadable.mapTo(HashSet()) { it.name }
        val sources = graph.classes.mapNotNullTo(HashSet()) { graph.sourceOf(it) }
        return seeds.filterTo(HashSet()) { seed -> related(seed, graph, sources) || seed.classes.any { it in unreadable } }
    }

    /** A source of the production code: below `src/<set>` where the set is not a test, fixture or benchmark set. */
    private fun mainLike(path: String): Boolean {
        val set = sourceSet(path) ?: return true
        return set !in NOT_MAIN && !set.endsWith("Test") && !set.endsWith("Tests")
    }

    /** A source below a set named for the smoke run (`smokeTest`, `smoke`): the harness, whether or not its classes are on the classpath. */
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
