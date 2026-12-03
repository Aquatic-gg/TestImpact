package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.SeedGraph
import java.util.Arrays

/**
 * A key per project class that changes when the class or anything it can reach changes. The reach is the
 * dependency edges of the [DependencyGraph], the edges of the [SeedGraph] (a class named in a string, a service,
 * a resource loader) and the members of a class's top-level owner. Edges to classes outside the graph (libraries)
 * are covered by the library digest, not here.
 *
 * The graph is condensed into strongly connected components with one iterative Tarjan pass, so the cost is linear
 * in classes plus edges and a chain of any depth cannot overflow the stack. The key of a component is the SHA-256
 * of its members (name and content key, sorted) and the keys of the components it points to (sorted), a Merkle hash:
 * every member of a cycle shares one key, and an edit anywhere below changes every key above it.
 *
 * A class whose closure holds a nondeterministic (as the [NondeterminismPolicy] sees it) or dynamic class, or a class
 * without a content key, has no key and a [KeyRefusal] instead. Each component also keeps one witness per reason: the
 * smallest class name that carries the reason itself, else the smallest witness of the components below, so a refusal
 * can name a class to look at. It is one sample: fixing it can reveal the next.
 */
internal class ClosureKeys private constructor(
    private val names: List<String>,
    private val component: Map<String, Int>,
    private val hashes: List<ContentKey>,
    private val flags: IntArray,
    private val nondeterministicWitness: IntArray,
    private val dynamicWitness: IntArray,
) {
    /**
     * The class that makes [name] refuse for [reason] ([KeyRefusal.NONDETERMINISTIC] or [KeyRefusal.DYNAMIC]), or
     * null when [name] has no such reason.
     */
    fun witness(name: String, reason: KeyRefusal): String? {
        val id = component[name] ?: return null
        val index = when (reason) {
            KeyRefusal.NONDETERMINISTIC -> nondeterministicWitness[id]
            KeyRefusal.DYNAMIC -> dynamicWitness[id]
            KeyRefusal.NO_CONTENT_KEY -> -1
        }
        return if (index < 0) null else names[index]
    }

    /** The key of [name], or null when it has a [refusal] or was not part of the graph. */
    fun key(name: String): ContentKey? {
        val id = component[name] ?: return null
        return if (flags[id] == 0) hashes[id] else null
    }

    /** Why [name] has no key; null when it has one. A name outside the graph has no content key. */
    fun refusal(name: String): KeyRefusal? {
        val id = component[name] ?: return KeyRefusal.NO_CONTENT_KEY
        val bits = flags[id]
        return when {
            bits and NONDETERMINISTIC != 0 -> KeyRefusal.NONDETERMINISTIC
            bits and DYNAMIC != 0 -> KeyRefusal.DYNAMIC
            bits and NO_CONTENT != 0 -> KeyRefusal.NO_CONTENT_KEY
            else -> null
        }
    }

    private class IntBuffer {
        var values = IntArray(8)
        var size = 0

        fun add(value: Int) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun distinctSorted(): IntArray {
            val sorted = values.copyOf(size)
            sorted.sort()
            var kept = 0
            for (i in sorted.indices) if (i == 0 || sorted[i] != sorted[i - 1]) sorted[kept++] = sorted[i]
            return sorted.copyOf(kept)
        }
    }

    companion object {
        private const val NONDETERMINISTIC = 1
        private const val DYNAMIC = 2
        private const val NO_CONTENT = 4
        private const val DOMAIN = "testimpact-closure 1"

        fun of(
            graph: DependencyGraph,
            seeds: SeedGraph,
            contents: Map<String, ContentKey>,
            policy: NondeterminismPolicy = NondeterminismPolicy.NONE,
        ): ClosureKeys {
            val names = graph.classes
            val count = names.size
            val index = HashMap<String, Int>(count * 2)
            names.forEachIndexed { i, name -> index[name] = i }
            val scanned = seeds.classes.toHashSet()
            val own = IntArray(count) { i ->
                val name = names[i]
                var bits = 0
                if (policy.refuses(name, seeds.nondeterministicGroups(name))) bits = bits or NONDETERMINISTIC
                if (seeds.isDynamic(name)) bits = bits or DYNAMIC
                if (name !in scanned || name !in contents) bits = bits or NO_CONTENT
                bits
            }
            val adjacency = adjacency(graph, seeds, names, index, own)
            return condense(names, adjacency, own, contents)
        }

        private fun adjacency(
            graph: DependencyGraph,
            seeds: SeedGraph,
            names: List<String>,
            index: Map<String, Int>,
            own: IntArray,
        ): Array<IntArray> {
            val buffers = Array(names.size) { IntBuffer() }
            for ((from, name) in names.withIndex()) {
                for (edge in graph.dependencies(name)) index[edge.to]?.let { if (it != from) buffers[from].add(it) }
                for (member in graph.ownedBy(name)) index[member]?.let { if (it != from) buffers[from].add(it) }
                for (edge in seeds.dependents(name)) {
                    val dependent = index[edge.from] ?: continue
                    if (dependent != from && own[dependent] and DYNAMIC == 0) buffers[dependent].add(from)
                }
            }
            return Array(names.size) { buffers[it].distinctSorted() }
        }

        private fun condense(
            names: List<String>,
            adjacency: Array<IntArray>,
            own: IntArray,
            contents: Map<String, ContentKey>,
        ): ClosureKeys {
            val count = names.size
            val order = IntArray(count) { -1 }
            val low = IntArray(count)
            val onStack = BooleanArray(count)
            val component = IntArray(count) { -1 }
            val open = IntArray(count)
            var openSize = 0
            val callNode = IntArray(count)
            val callEdge = IntArray(count)
            var calls = 0
            var counter = 0
            val hashes = ArrayList<ContentKey>()
            val flags = ArrayList<Int>()
            val nondeterministicWitness = ArrayList<Int>()
            val dynamicWitness = ArrayList<Int>()

            fun smaller(best: Int, candidate: Int): Int =
                if (candidate < 0) best else if (best < 0 || names[candidate] < names[best]) candidate else best

            fun enter(v: Int) {
                order[v] = counter
                low[v] = counter
                counter++
                open[openSize++] = v
                onStack[v] = true
                callNode[calls] = v
                callEdge[calls] = 0
                calls++
            }

            fun close(root: Int) {
                val id = hashes.size
                val start = run {
                    var at = openSize
                    do at-- while (open[at] != root)
                    at
                }
                val members = open.copyOfRange(start, openSize)
                openSize = start
                for (m in members) {
                    onStack[m] = false
                    component[m] = id
                }
                members.sort()
                var bits = 0
                var ownNondeterministic = -1
                var ownDynamic = -1
                var belowNondeterministic = -1
                var belowDynamic = -1
                val children = IntBuffer()
                for (m in members) {
                    bits = bits or own[m]
                    if (own[m] and NONDETERMINISTIC != 0) ownNondeterministic = smaller(ownNondeterministic, m)
                    if (own[m] and DYNAMIC != 0) ownDynamic = smaller(ownDynamic, m)
                    for (w in adjacency[m]) {
                        val c = component[w]
                        if (c != id) {
                            children.add(c)
                            bits = bits or flags[c]
                            belowNondeterministic = smaller(belowNondeterministic, nondeterministicWitness[c])
                            belowDynamic = smaller(belowDynamic, dynamicWitness[c])
                        }
                    }
                }
                hashes.add(hashOf(names, members, contents, children.distinctSorted().map { hashes[it] }))
                flags.add(bits)
                nondeterministicWitness.add(if (ownNondeterministic >= 0) ownNondeterministic else belowNondeterministic)
                dynamicWitness.add(if (ownDynamic >= 0) ownDynamic else belowDynamic)
            }

            for (start in 0 until count) {
                if (order[start] != -1) continue
                enter(start)
                while (calls > 0) {
                    val v = callNode[calls - 1]
                    val next = callEdge[calls - 1]
                    val targets = adjacency[v]
                    if (next < targets.size) {
                        callEdge[calls - 1] = next + 1
                        val w = targets[next]
                        if (order[w] == -1) enter(w) else if (onStack[w]) low[v] = minOf(low[v], order[w])
                        continue
                    }
                    if (low[v] == order[v]) close(v)
                    calls--
                    if (calls > 0) {
                        val parent = callNode[calls - 1]
                        low[parent] = minOf(low[parent], low[v])
                    }
                }
            }
            return ClosureKeys(
                names,
                names.indices.associateBy({ names[it] }, { component[it] }),
                hashes,
                flags.toIntArray(),
                nondeterministicWitness.toIntArray(),
                dynamicWitness.toIntArray(),
            )
        }

        private fun hashOf(
            names: List<String>,
            members: IntArray,
            contents: Map<String, ContentKey>,
            children: List<ContentKey>,
        ): ContentKey {
            val writer = DigestWriter().text(DOMAIN).int(members.size)
            for (m in members) {
                val key = contents[names[m]]
                writer.text(names[m]).bytes(key?.toBytes() ?: ByteArray(0))
            }
            val ordered = children.map { it.toBytes() }.sortedWith { a, b -> Arrays.compareUnsigned(a, b) }
            writer.int(ordered.size)
            for (child in ordered) writer.bytes(child)
            return ContentKey.of(writer.finish())
        }
    }
}
