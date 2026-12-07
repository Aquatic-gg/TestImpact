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
import gg.aquatic.testimpact.smoke.NestedJars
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
 * descriptors included, shares `maxTextStrings` distinct strings and `maxTextReferences` kept occurrences (one
 * instance per distinct string is shared by the files) for naming per root: a text file over the cap,
 * over what is left of that budget or not readable as text (a NUL outside of UTF-16 text) is kept as
 * [ResourceFacts.opaque], which leaves the result Known; a descriptor keeps its tokens for the class edges then.
 * UTF-16 text is decoded before it is read. With `entriesOnly` no file is read: the result holds the path of every
 * non-class entry of the class roots and nothing else. With `nestedJars` the entry of a class root that
 * [NestedJars.IMPLEMENTATION_ENTRY] names is a binary path, never read: the smoke reach scans that jar on its own.
 */
internal object SeedScanner {
    const val DEFAULT_MAX_RESOURCE_BYTES: Int = 8 * 1024 * 1024
    const val DEFAULT_MAX_TEXT_BYTES: Long = 64L * 1024 * 1024
    const val DEFAULT_MAX_TEXT_STRINGS: Int = 100_000
    const val DEFAULT_MAX_TEXT_REFERENCES: Int = 400_000

    fun scan(
        classRoots: List<Path>,
        resourceRoots: List<Path>,
        maxClassBytes: Int = ClassGraphScanner.DEFAULT_MAX_CLASS_BYTES,
        maxResourceBytes: Int = DEFAULT_MAX_RESOURCE_BYTES,
        maxRootBytes: Long = ScanBudget.DEFAULT_MAX_ROOT_BYTES,
        entriesOnly: Boolean = false,
        maxTextBytes: Long = DEFAULT_MAX_TEXT_BYTES,
        maxTextStrings: Int = DEFAULT_MAX_TEXT_STRINGS,
        maxTextReferences: Int = DEFAULT_MAX_TEXT_REFERENCES,
        nestedJars: Boolean = false,
    ): SeedResult {
        val classes = ArrayList<SeedFacts>()
        val resources = ArrayList<ResourceFacts>()
        val problems = ArrayList<ClassProblem>()
        val unreadable = ArrayList<UnreadableClass>()
        for (root in classRoots) {
            val budget = ScanBudget(maxRootBytes)
            val texts = TextBudget(maxTextBytes, maxTextStrings, maxTextReferences)
            SeedRoots.walk(root, problems) { entry ->
                if (budget.exceeded) return@walk
                when {
                    entriesOnly -> if (!entry.isClass) resources.add(ResourceFacts(entry.name, emptyList(), false, true))
                    entry.isClass -> readClass(entry, maxClassBytes, budget, classes, unreadable, problems)
                    else -> readResource(entry, maxResourceBytes, budget, texts, resources, problems, true, nestedJars)
                }
            }
            budget.problem(root)?.let(problems::add)
        }
        for (root in resourceRoots) {
            val budget = ScanBudget(maxRootBytes)
            val texts = TextBudget(maxTextBytes, maxTextStrings, maxTextReferences)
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
        nestedJars: Boolean = false,
    ) {
        if (nestedJars && onClassRoot && entry.name == NestedJars.IMPLEMENTATION_ENTRY) {
            resources.add(ResourceFacts(entry.name, emptyList(), false, true))
            return
        }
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
            val kept = text != null && paths.size <= texts.strings && texts.keep((tokens + paths).distinct()) != null
            val facts = if (kept) {
                ResourceFacts(entry.name, texts.share(tokens), true, onClassRoot, texts.share(paths))
            } else {
                ResourceFacts(entry.name, tokens, true, onClassRoot, emptyList(), opaque = true)
            }
            resources.add(facts)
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
                val kept = texts.keep((paths + tokens).distinct()) ?: return@use null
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
    private class TextBudget(private var bytes: Long, val strings: Int, private val references: Int) {
        private val kept = HashMap<String, String>()
        private var referenced = 0L

        fun bytesFor(cap: Int): Int = minOf(cap.toLong(), maxOf(bytes, 0L)).toInt()

        fun spendBytes(size: Int) {
            bytes -= size
        }

        /**
         * Keeps [found] and answers it with one shared instance per distinct string, or null and keeps nothing when
         * it does not fit beside the strings kept so far or when the references kept by all files would pass the cap.
         */
        fun keep(found: List<String>): List<String>? {
            if (kept.size + found.count { it !in kept } > strings) return null
            if (referenced + found.size > references) return null
            referenced += found.size
            return share(found)
        }

        /** The shared instances of [found], which [keep] has kept or which are added to the budget's own strings. */
        fun share(found: List<String>): List<String> = found.map { kept.getOrPut(it) { it } }
    }
}
