package gg.aquatic.testimpact.recall

import java.util.Random

/** Picks the mutants to run: the same candidates and seed always give the same list, whatever order the candidates arrive in. */
internal object MutantSampler {
    private val ORDER = compareBy<Mutant>({ it.path }, { it.line }, { it.kind.ordinal })

    /** Up to [perKind] mutants of each kind (all when null), kinds in declaration order, each kind shuffled by [seed]. */
    fun sample(candidates: Collection<Mutant>, seed: Long, perKind: Int? = null): List<Mutant> {
        require(perKind == null || perKind >= 1) { "perKind must be at least 1, got $perKind" }
        val sorted = candidates.distinctBy { it.id }.sortedWith(ORDER)
        return MutantKind.entries.flatMap { kind ->
            val ofKind = sorted.filter { it.kind == kind }.shuffled(Random(seed xor kind.ordinal.toLong()))
            if (perKind == null) ofKind else ofKind.take(perKind)
        }
    }
}
