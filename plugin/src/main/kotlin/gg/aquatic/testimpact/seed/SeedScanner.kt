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
 * `maxRootBytes` read in total for classes and descriptors; a root over it is one problem and the result is Unknown.
 * Text files that are no descriptor have a budget of their own per root, `maxTextBytes` read; every text file,
 * descriptors included, shares `maxTextStrings` distinct strings kept for naming per root: a text file over the cap,
 * over what is left of that budget or not readable as text (a NUL outside of UTF-16 text) is kept as
 * [ResourceFacts.opaque], which leaves the result Known; a descriptor keeps its tokens for the class edges then.
 * UTF-16 text is decoded before it is read. With `entriesOnly` no file is read: the result holds the path of every
 * non-class entry of the class roots and nothing else.
 */
internal object SeedScanner {
    const val DEFAULT_MAX_RESOURCE_BYTES: Int = 8 * 1024 * 1024
    const val DEFAULT_MAX_TEXT_BYTES: Long = 64L * 1024 * 1024
    const val DEFAULT_MAX_TEXT_STRINGS: Int = 100_000

    fun scan(
        classRoots: List<Path>,
        resourceRoots: List<Path>,
        maxClassBytes: Int = ClassGraphScanner.DEFAULT_MAX_CLASS_BYTES,
        maxResourceBytes: Int = DEFAULT_MAX_RESOURCE_BYTES,
        maxRootBytes: Long = ScanBudget.DEFAULT_MAX_ROOT_BYTES,
        entriesOnly: Boolean = false,
        maxTextBytes: Long = DEFAULT_MAX_TEXT_BYTES,
        maxTextStrings: Int = DEFAULT_MAX_TEXT_STRINGS,
    ): SeedResult {
        val classes = ArrayList<SeedFacts>()
        val resources = ArrayList<ResourceFacts>()
        val problems = ArrayList<ClassProblem>()
        val unreadable = ArrayList<UnreadableClass>()
        for (root in classRoots) {
            val budget = ScanBudget(maxRootBytes)
            val texts = TextBudget(maxTextBytes, maxTextStrings)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                when {
                    entriesOnly -> if (!entry.isClass) resources.add(ResourceFacts(entry.name, emptyList(), false, true))
                    entry.isClass -> readClass(entry, maxClassBytes, budget, classes, unreadable, problems)
                    else -> readResource(entry, maxResourceBytes, budget, texts, resources, problems, true)
                }
            }
            budget.problem(root)?.let(problems::add)
        }
        for (root in resourceRoots) {
            val budget = ScanBudget(maxRootBytes)
            val texts = TextBudget(maxTextBytes, maxTextStrings)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                if (!entry.isClass) readResource(entry, maxResourceBytes, budget, texts, resources, problems, false)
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
                same.any { it.opaque },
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
        texts: TextBudget,
        resources: MutableList<ResourceFacts>,
        problems: MutableList<ClassProblem>,
        onClassRoot: Boolean,
    ) {
        if (!ResourceTokens.isDescriptor(entry.name)) {
            readText(entry, cap, texts, resources, problems, onClassRoot)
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
            val text = when {
                ResourceTokens.isUtf16(bytes) -> ResourceTokens.fromUtf16(bytes)
                ResourceTokens.hasTextExtension(entry.name) && bytes.contains(0) -> null
                else -> bytes
            }
            val tokens = ResourceTokens.scan(text ?: bytes)
            val paths = if (text == null) emptyList() else ResourceTokens.paths(text, texts.strings)
            val kept = text != null && paths.size <= texts.strings && texts.keep((tokens + paths).distinct())
            resources.add(ResourceFacts(entry.name, tokens, true, onClassRoot, if (kept) paths else emptyList(), opaque = !kept))
        } catch (e: IOException) {
            problems.add(ClassProblem(entry.location, "cannot read: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(entry.location, "unexpected failure: ${describe(e)}"))
        }
    }

    /**
     * A resource that is no descriptor is read for the paths and dotted names it holds when its start looks like text
     * (a schema, a script, a template that includes another file); a binary file contributes its path only. A text
     * file larger than [cap] or than what is left of the root's [texts] budget, or holding more strings than that
     * budget keeps, is [ResourceFacts.opaque] and no problem: what it holds only tells that it may name another
     * resource, it is never a dependency edge, and an opaque file may name any.
     */
    private fun readText(
        entry: SeedEntry,
        cap: Int,
        texts: TextBudget,
        resources: MutableList<ResourceFacts>,
        problems: MutableList<ClassProblem>,
        onClassRoot: Boolean,
    ) {
        try {
            val facts = entry.open().use { stream ->
                val head = stream.readNBytes(minOf(cap, ResourceTokens.TEXT_SNIFF_BYTES))
                val utf16 = ResourceTokens.isUtf16(head)
                if (head.isEmpty() || !utf16 && !ResourceTokens.looksLikeText(head)) {
                    return@use ResourceFacts(entry.name, emptyList(), false, onClassRoot)
                }
                val room = texts.bytesFor(cap)
                if (head.size > room) return@use null
                val bytes = head + stream.readNBytes(room - head.size + 1)
                texts.spendBytes(bytes.size)
                if (bytes.size > room) return@use null
                val text = if (utf16) ResourceTokens.fromUtf16(bytes) ?: return@use null else bytes
                val paths = ResourceTokens.paths(text, texts.strings)
                val tokens = if (paths.size > texts.strings) emptyList() else ResourceTokens.scan(text, texts.strings)
                val kept = (paths + tokens).distinct()
                if (!texts.keep(kept)) return@use null
                ResourceFacts(entry.name, emptyList(), false, onClassRoot, kept.sorted())
            }
            resources.add(facts ?: ResourceFacts(entry.name, emptyList(), false, onClassRoot, opaque = true))
        } catch (e: IOException) {
            problems.add(ClassProblem(entry.location, "cannot read: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(entry.location, "unexpected failure: ${describe(e)}"))
        }
    }

    private fun describe(e: Exception): String = e.message ?: e.javaClass.simpleName

    /**
     * What the text files of one root may still cost: bytes read of the files that are no descriptor, and [strings]
     * distinct strings kept for naming by every text file, descriptors included. Distinct, since each one costs a
     * reading once per graph, however many files hold it (the same keys in every locale of a bundle).
     */
    private class TextBudget(private var bytes: Long, val strings: Int) {
        private val kept = HashSet<String>()

        fun bytesFor(cap: Int): Int = minOf(cap.toLong(), maxOf(bytes, 0L)).toInt()

        fun spendBytes(size: Int) {
            bytes -= size
        }

        /** Keeps [found] and answers true when it fits beside the strings kept so far, else keeps nothing. */
        fun keep(found: Collection<String>): Boolean {
            if (kept.size + found.count { it !in kept } > strings) return false
            kept.addAll(found)
            return true
        }
    }
}
