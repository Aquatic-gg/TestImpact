package gg.aquatic.testimpact.seed

import gg.aquatic.testimpact.graph.ClassGraphScanner
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.ScanBudget
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.graph.internal.ClassEntryName
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException
import gg.aquatic.testimpact.seed.internal.ResourceTokens
import gg.aquatic.testimpact.seed.internal.SeedEntry
import gg.aquatic.testimpact.seed.internal.SeedFactsReader
import gg.aquatic.testimpact.seed.internal.SeedRoots
import java.io.IOException
import java.nio.file.Path

/**
 * Reads class roots and resource roots into [SeedInputs]. Inputs are untrusted: a class that cannot be read but
 * has a name derived from its entry path becomes an [UnreadableClass] and the result stays [SeedResult.Known]; any
 * other archive, link, descriptor or class (`module-info.class`) that cannot be read becomes a [ClassProblem] and
 * the result is [SeedResult.Unknown], never partial.
 * Class roots supply classes and the resources beside them; resource roots supply resources only. Descriptors are
 * read for their tokens and paths, other text files for their paths only, binary files contribute their path; a path
 * found in several roots becomes one resource holding the
 * union of its tokens and paths. The result does not depend on the order of the roots. Each root has its own budget of
 * `maxRootBytes` read in total; a root over it is one problem and the result is Unknown. With `entriesOnly` no file is
 * read: the result holds the path of every non-class entry of the class roots and nothing else.
 */
internal object SeedScanner {
    const val DEFAULT_MAX_RESOURCE_BYTES: Int = 8 * 1024 * 1024

    fun scan(
        classRoots: List<Path>,
        resourceRoots: List<Path>,
        maxClassBytes: Int = ClassGraphScanner.DEFAULT_MAX_CLASS_BYTES,
        maxResourceBytes: Int = DEFAULT_MAX_RESOURCE_BYTES,
        maxRootBytes: Long = ScanBudget.DEFAULT_MAX_ROOT_BYTES,
        entriesOnly: Boolean = false,
    ): SeedResult {
        val classes = ArrayList<SeedFacts>()
        val resources = ArrayList<ResourceFacts>()
        val problems = ArrayList<ClassProblem>()
        val unreadable = ArrayList<UnreadableClass>()
        for (root in classRoots) {
            val budget = ScanBudget(maxRootBytes)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                when {
                    entriesOnly -> if (!entry.isClass) resources.add(ResourceFacts(entry.name, emptyList(), false, true))
                    entry.isClass -> readClass(entry, maxClassBytes, budget, classes, unreadable, problems)
                    else -> readResource(entry, maxResourceBytes, budget, resources, problems, true)
                }
            }
            budget.problem(root)?.let(problems::add)
        }
        for (root in resourceRoots) {
            val budget = ScanBudget(maxRootBytes)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                if (!entry.isClass) readResource(entry, maxResourceBytes, budget, resources, problems, false)
            }
            budget.problem(root)?.let(problems::add)
        }
        if (problems.isNotEmpty()) {
            return SeedResult.Unknown(problems.sortedWith(compareBy({ it.location }, { it.message })))
        }
        return SeedResult.Known(
            SeedInputs(classes.sortedBy { it.name }, mergeByPath(resources)),
            unreadable.sortedWith(UnreadableClass.ORDER),
        )
    }

    /** Combines the scans of single roots into what one scan of all of them gives. */
    fun merge(parts: List<SeedResult>): SeedResult {
        val problems = parts.filterIsInstance<SeedResult.Unknown>().flatMap { it.problems }
        if (problems.isNotEmpty()) {
            return SeedResult.Unknown(problems.sortedWith(compareBy({ it.location }, { it.message })))
        }
        val known = parts.filterIsInstance<SeedResult.Known>()
        val inputs = known.map { it.inputs }
        return SeedResult.Known(
            SeedInputs(inputs.flatMap { it.classes }.sortedBy { it.name }, mergeByPath(inputs.flatMap { it.resources })),
            known.flatMap { it.unreadable }.sortedWith(UnreadableClass.ORDER),
        )
    }

    private fun mergeByPath(resources: List<ResourceFacts>): List<ResourceFacts> =
        resources.groupBy { it.path }.toSortedMap().map { (path, same) ->
            if (same.size == 1) same[0]
            else ResourceFacts(
                path,
                same.flatMap { it.tokens }.distinct().sorted(),
                same.any { it.descriptor },
                same.any { it.onClassRoot },
                same.flatMap { it.paths }.distinct().sorted(),
            )
        }

    private fun readClass(
        entry: SeedEntry,
        cap: Int,
        budget: ScanBudget,
        facts: MutableList<SeedFacts>,
        unreadable: MutableList<UnreadableClass>,
        problems: MutableList<ClassProblem>,
    ) {
        val className = ClassEntryName.of(entry.name)
        fun fail(message: String) {
            if (className != null) unreadable.add(UnreadableClass(className, entry.location, message))
            else problems.add(ClassProblem(entry.location, message))
        }
        try {
            val bytes = entry.open().use { it.readNBytes(cap + 1) }
            budget.charge(bytes.size)
            if (budget.exceeded) return
            if (bytes.size > cap) {
                fail("class file larger than $cap bytes")
                return
            }
            facts.add(SeedFactsReader.read(bytes))
        } catch (e: MalformedClassException) {
            fail("malformed class: ${describe(e)}")
        } catch (e: IOException) {
            fail("cannot read: ${describe(e)}")
        } catch (e: RuntimeException) {
            fail("unexpected failure: ${describe(e)}")
        }
    }

    private fun readResource(
        entry: SeedEntry,
        cap: Int,
        budget: ScanBudget,
        resources: MutableList<ResourceFacts>,
        problems: MutableList<ClassProblem>,
        onClassRoot: Boolean,
    ) {
        if (!ResourceTokens.isDescriptor(entry.name)) {
            readText(entry, cap, budget, resources, problems, onClassRoot)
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
            resources.add(ResourceFacts(entry.name, ResourceTokens.scan(bytes), true, onClassRoot, ResourceTokens.paths(bytes)))
        } catch (e: IOException) {
            problems.add(ClassProblem(entry.location, "cannot read: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(entry.location, "unexpected failure: ${describe(e)}"))
        }
    }

    /**
     * A resource that is no descriptor is read for the paths and dotted names it holds when its start looks like text
     * (a schema, a script, a template that includes another file); a binary file contributes its path only. Only its
     * first [cap] bytes are read and a larger file is no problem: what it holds only tells that it may name another
     * resource, it is never a dependency edge.
     */
    private fun readText(
        entry: SeedEntry,
        cap: Int,
        budget: ScanBudget,
        resources: MutableList<ResourceFacts>,
        problems: MutableList<ClassProblem>,
        onClassRoot: Boolean,
    ) {
        try {
            val bytes = entry.open().use { stream ->
                val head = stream.readNBytes(minOf(cap, ResourceTokens.TEXT_SNIFF_BYTES))
                if (ResourceTokens.looksLikeText(head)) head + stream.readNBytes(cap - head.size) else null
            }
            if (bytes == null || bytes.isEmpty()) {
                resources.add(ResourceFacts(entry.name, emptyList(), false, onClassRoot))
                return
            }
            budget.charge(bytes.size)
            if (budget.exceeded) return
            val paths = (ResourceTokens.paths(bytes) + ResourceTokens.scan(bytes)).distinct().sorted()
            resources.add(ResourceFacts(entry.name, emptyList(), false, onClassRoot, paths))
        } catch (e: IOException) {
            problems.add(ClassProblem(entry.location, "cannot read: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(entry.location, "unexpected failure: ${describe(e)}"))
        }
    }

    private fun describe(e: Exception): String = e.message ?: e.javaClass.simpleName
}
