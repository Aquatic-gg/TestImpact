package gg.aquatic.testimpact.seed

import gg.aquatic.testimpact.graph.ClassGraphScanner
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.ScanBudget
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException
import gg.aquatic.testimpact.seed.internal.ResourceTokens
import gg.aquatic.testimpact.seed.internal.SeedEntry
import gg.aquatic.testimpact.seed.internal.SeedFactsReader
import gg.aquatic.testimpact.seed.internal.SeedRoots
import java.io.IOException
import java.nio.file.Path

/**
 * Reads class roots and resource roots into [SeedInputs]. Inputs are untrusted: any class, archive, link or
 * descriptor that cannot be read becomes a [ClassProblem] and the result is [SeedResult.Unknown], never partial.
 * Class roots supply classes and the resources beside them; resource roots supply resources only. Only descriptors
 * are read, other resources contribute their path; a path found in several roots becomes one resource holding the
 * union of its tokens. The result does not depend on the order of the roots. Each root has its own budget of
 * `maxRootBytes` read in total; a root over it is one problem and the result is Unknown.
 */
internal object SeedScanner {
    const val DEFAULT_MAX_RESOURCE_BYTES: Int = 8 * 1024 * 1024

    fun scan(
        classRoots: List<Path>,
        resourceRoots: List<Path>,
        maxClassBytes: Int = ClassGraphScanner.DEFAULT_MAX_CLASS_BYTES,
        maxResourceBytes: Int = DEFAULT_MAX_RESOURCE_BYTES,
        maxRootBytes: Long = ScanBudget.DEFAULT_MAX_ROOT_BYTES,
    ): SeedResult {
        val classes = ArrayList<SeedFacts>()
        val resources = ArrayList<ResourceFacts>()
        val problems = ArrayList<ClassProblem>()
        for (root in classRoots) {
            val budget = ScanBudget(maxRootBytes)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                if (entry.isClass) readClass(entry, maxClassBytes, budget, classes, problems)
                else readResource(entry, maxResourceBytes, budget, resources, problems)
            }
            budget.problem(root)?.let(problems::add)
        }
        for (root in resourceRoots) {
            val budget = ScanBudget(maxRootBytes)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                if (!entry.isClass) readResource(entry, maxResourceBytes, budget, resources, problems)
            }
            budget.problem(root)?.let(problems::add)
        }
        if (problems.isNotEmpty()) {
            return SeedResult.Unknown(problems.sortedWith(compareBy({ it.location }, { it.message })))
        }
        return SeedResult.Known(SeedInputs(classes.sortedBy { it.name }, mergeByPath(resources)))
    }

    /** Combines the scans of single roots into what one scan of all of them gives. */
    fun merge(parts: List<SeedResult>): SeedResult {
        val problems = parts.filterIsInstance<SeedResult.Unknown>().flatMap { it.problems }
        if (problems.isNotEmpty()) {
            return SeedResult.Unknown(problems.sortedWith(compareBy({ it.location }, { it.message })))
        }
        val inputs = parts.filterIsInstance<SeedResult.Known>().map { it.inputs }
        return SeedResult.Known(
            SeedInputs(inputs.flatMap { it.classes }.sortedBy { it.name }, mergeByPath(inputs.flatMap { it.resources })),
        )
    }

    private fun mergeByPath(resources: List<ResourceFacts>): List<ResourceFacts> =
        resources.groupBy { it.path }.toSortedMap().map { (path, same) ->
            if (same.size == 1) same[0]
            else ResourceFacts(path, same.flatMap { it.tokens }.distinct().sorted(), same.any { it.descriptor })
        }

    private fun readClass(
        entry: SeedEntry,
        cap: Int,
        budget: ScanBudget,
        facts: MutableList<SeedFacts>,
        problems: MutableList<ClassProblem>,
    ) {
        try {
            val bytes = entry.open().use { it.readNBytes(cap + 1) }
            budget.charge(bytes.size)
            if (budget.exceeded) return
            if (bytes.size > cap) {
                problems.add(ClassProblem(entry.location, "class file larger than $cap bytes"))
                return
            }
            facts.add(SeedFactsReader.read(bytes))
        } catch (e: MalformedClassException) {
            problems.add(ClassProblem(entry.location, "malformed class: ${describe(e)}"))
        } catch (e: IOException) {
            problems.add(ClassProblem(entry.location, "cannot read: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(entry.location, "unexpected failure: ${describe(e)}"))
        }
    }

    private fun readResource(
        entry: SeedEntry,
        cap: Int,
        budget: ScanBudget,
        resources: MutableList<ResourceFacts>,
        problems: MutableList<ClassProblem>,
    ) {
        if (!ResourceTokens.isDescriptor(entry.name)) {
            resources.add(ResourceFacts(entry.name, emptyList(), false))
            return
        }
        try {
            val bytes = entry.open().use { it.readNBytes(cap + 1) }
            budget.charge(bytes.size)
            if (budget.exceeded) return
            if (bytes.size > cap) {
                problems.add(ClassProblem(entry.location, "descriptor larger than $cap bytes"))
                return
            }
            resources.add(ResourceFacts(entry.name, ResourceTokens.scan(bytes), true))
        } catch (e: IOException) {
            problems.add(ClassProblem(entry.location, "cannot read: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(entry.location, "unexpected failure: ${describe(e)}"))
        }
    }

    private fun describe(e: Exception): String = e.message ?: e.javaClass.simpleName
}
