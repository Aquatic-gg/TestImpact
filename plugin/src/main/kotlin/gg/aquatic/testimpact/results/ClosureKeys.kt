package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.graph.EdgeKind
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedKind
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
 *
 * Taint follows only the edges along which code can run. A [EdgeKind.CONSTANT] or [EdgeKind.TYPEALIAS] edge exists only
 * when the user's class file has no trace of the definer: the constant was folded (reading it does not initialise the
 * definer) or the alias was erased (the aliased type shows as its own reference). Such an edge carries a value, never a
 * call, so it stays in the hash and in the missing content check (the value sits in the definer's bytes) but is left out
 * of a second condensation that collects the nondeterministic and dynamic flags and their witnesses. A static final
 * that is not a compile time constant is read with getstatic or a getter, so it is a reference and its taint flows.
 * The hash path is the same as before the split, so keys of classes that were keyed stay byte-identical.
 */
internal class ClosureKeys private constructor(
    private val names: List<String>,
    private val index: Map<String, Int>,
    private val hashes: Array<ContentKey>,
    private val flags: IntArray,
    private val nondeterministicWitness: IntArray,
    private val dynamicWitness: IntArray,
) {
    /**
     * The class that makes [name] refuse for [reason] ([KeyRefusal.NONDETERMINISTIC] or [KeyRefusal.DYNAMIC]), or
     * null when [name] has no such reason.
     */
    fun witness(name: String, reason: KeyRefusal): String? {
        val id = index[name] ?: return null
        val found = when (reason) {
            KeyRefusal.NONDETERMINISTIC -> nondeterministicWitness[id]
            KeyRefusal.DYNAMIC -> dynamicWitness[id]
            KeyRefusal.NO_CONTENT_KEY -> -1
        }
        return if (found < 0) null else names[found]
    }

    /** The key of [name], or null when it has a [refusal] or was not part of the graph. */
    fun key(name: String): ContentKey? {
        val id = index[name] ?: return null
        return if (flags[id] == 0) hashes[id] else null
    }

    /** Why [name] has no key; null when it has one. A name outside the graph has no content key. */
    fun refusal(name: String): KeyRefusal? {
        val id = index[name] ?: return KeyRefusal.NO_CONTENT_KEY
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
            policy: NondeterminismPolicy,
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
                if (seeds.isCacheDynamic(name)) bits = bits or DYNAMIC
                if (name !in scanned || name !in contents) bits = bits or NO_CONTENT
                bits
            }
            val edges = adjacency(graph, seeds, names, index, own)
            val full = components(edges.full)
            val behaviour = components(edges.behaviour)
            val keys = hashes(names, edges.full, full, contents)
            val noContent = missing(edges.full, full, own)
            val taint = taint(names, edges.behaviour, behaviour, own)
            return ClosureKeys(
                names,
                index,
                Array(count) { keys[full.of[it]] },
                IntArray(count) { taint.flags[behaviour.of[it]] or noContent[full.of[it]] },
                IntArray(count) { taint.nondeterministicWitness[behaviour.of[it]] },
                IntArray(count) { taint.dynamicWitness[behaviour.of[it]] },
            )
        }

        /** [full] holds every edge; [behaviour] leaves out the constant and typealias edges, along which no code runs. */
        private class Edges(val full: Array<IntArray>, val behaviour: Array<IntArray>)

        /**
         * Strongly connected components: [of] maps a class to its component, [members] lists each component's classes in
         * ascending order. Ids follow the order Tarjan closes them, so every component points only to lower ids.
         */
        private class Components(val of: IntArray, val members: Array<IntArray>)

        private class Taint(val flags: IntArray, val nondeterministicWitness: IntArray, val dynamicWitness: IntArray)

        private fun adjacency(
            graph: DependencyGraph,
            seeds: SeedGraph,
            names: List<String>,
            index: Map<String, Int>,
            own: IntArray,
        ): Edges {
            val full = Array(names.size) { IntBuffer() }
            val behaviour = Array(names.size) { IntBuffer() }
            fun link(from: Int, to: Int, runs: Boolean) {
                full[from].add(to)
                if (runs) behaviour[from].add(to)
            }
            for ((from, name) in names.withIndex()) {
                for (edge in graph.dependencies(name)) {
                    index[edge.to]?.let { if (it != from) link(from, it, edge.kind.runsCode) }
                }
                for (member in graph.ownedBy(name)) index[member]?.let { if (it != from) link(from, it, runs = true) }
                for (edge in seeds.dependents(name)) {
                    // The package reach of a reflector is for selection; a class that is not cache-dynamic only looks up
                    // constant names, which the literal edges already link.
                    if (edge.kind == SeedKind.DYNAMIC) continue
                    val dependent = index[edge.from] ?: continue
                    if (dependent != from && own[dependent] and DYNAMIC == 0) link(dependent, from, runs = true)
                }
            }
            return Edges(Array(names.size) { full[it].distinctSorted() }, Array(names.size) { behaviour[it].distinctSorted() })
        }

        private fun components(adjacency: Array<IntArray>): Components {
            val count = adjacency.size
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
            var closed = 0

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
                do {
                    val m = open[--openSize]
                    onStack[m] = false
                    component[m] = closed
                } while (m != root)
                closed++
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
            val sizes = IntArray(closed)
            for (c in component) sizes[c]++
            val members = Array(closed) { IntArray(sizes[it]) }
            val filled = IntArray(closed)
            for (v in 0 until count) {
                val c = component[v]
                members[c][filled[c]++] = v
            }
            return Components(component, members)
        }

        /** The Merkle hash of every component over [adjacency], children first. */
        private fun hashes(
            names: List<String>,
            adjacency: Array<IntArray>,
            parts: Components,
            contents: Map<String, ContentKey>,
        ): List<ContentKey> {
            val hashes = ArrayList<ContentKey>(parts.members.size)
            for ((id, members) in parts.members.withIndex()) {
                val children = IntBuffer()
                for (m in members) for (w in adjacency[m]) parts.of[w].let { if (it != id) children.add(it) }
                hashes.add(hashOf(names, members, contents, children.distinctSorted().map { hashes[it] }))
            }
            return hashes
        }

        /** [NO_CONTENT] for a component that holds or reaches a class without a content key over [adjacency], else 0. */
        private fun missing(adjacency: Array<IntArray>, parts: Components, own: IntArray): IntArray {
            val missing = IntArray(parts.members.size)
            for ((id, members) in parts.members.withIndex()) {
                var bits = 0
                for (m in members) {
                    bits = bits or (own[m] and NO_CONTENT)
                    for (w in adjacency[m]) bits = bits or missing[parts.of[w]]
                }
                missing[id] = bits
            }
            return missing
        }

        /** The nondeterministic and dynamic flags of every component over [adjacency], with one witness per reason. */
        private fun taint(names: List<String>, adjacency: Array<IntArray>, parts: Components, own: IntArray): Taint {
            val size = parts.members.size
            val flags = IntArray(size)
            val nondeterministicWitness = IntArray(size)
            val dynamicWitness = IntArray(size)

            fun smaller(best: Int, candidate: Int): Int =
                if (candidate < 0) best else if (best < 0 || names[candidate] < names[best]) candidate else best

            for ((id, members) in parts.members.withIndex()) {
                var bits = 0
                var ownNondeterministic = -1
                var ownDynamic = -1
                var belowNondeterministic = -1
                var belowDynamic = -1
                for (m in members) {
                    val mine = own[m] and (NONDETERMINISTIC or DYNAMIC)
                    bits = bits or mine
                    if (mine and NONDETERMINISTIC != 0) ownNondeterministic = smaller(ownNondeterministic, m)
                    if (mine and DYNAMIC != 0) ownDynamic = smaller(ownDynamic, m)
                    for (w in adjacency[m]) {
                        val c = parts.of[w]
                        if (c != id) {
                            bits = bits or flags[c]
                            belowNondeterministic = smaller(belowNondeterministic, nondeterministicWitness[c])
                            belowDynamic = smaller(belowDynamic, dynamicWitness[c])
                        }
                    }
                }
                flags[id] = bits
                nondeterministicWitness[id] = if (ownNondeterministic >= 0) ownNondeterministic else belowNondeterministic
                dynamicWitness[id] = if (ownDynamic >= 0) ownDynamic else belowDynamic
            }
            return Taint(flags, nondeterministicWitness, dynamicWitness)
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
