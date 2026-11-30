package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class MutantSamplerTest {
    private val candidates = (1..30).flatMap { line ->
        listOf(
            Mutant(MutantKind.NEGATE_CONDITION, "a/src/main/java/A.java", line),
            Mutant(MutantKind.RETURN_DEFAULT, "b/src/main/kotlin/B.kt", line),
        )
    }

    @Test
    fun `same seed gives the same list whatever the input order`() {
        val first = MutantSampler.sample(candidates, 7).map { it.id }
        assertEquals(first, MutantSampler.sample(candidates.reversed(), 7).map { it.id })
        assertEquals(first, MutantSampler.sample(candidates.shuffled(java.util.Random(99)), 7).map { it.id })
    }

    @Test
    fun `another seed gives another order of the same mutants`() {
        val one = MutantSampler.sample(candidates, 1).map { it.id }
        val two = MutantSampler.sample(candidates, 2).map { it.id }
        assertNotEquals(one, two)
        assertEquals(one.toSet(), two.toSet())
    }

    @Test
    fun `perKind caps each kind separately and keeps kind order`() {
        val sampled = MutantSampler.sample(candidates, 3, perKind = 4)
        assertEquals(8, sampled.size)
        assertEquals(listOf(MutantKind.NEGATE_CONDITION to 4, MutantKind.RETURN_DEFAULT to 4), sampled.groupBy { it.kind }.map { it.key to it.value.size })
        assertEquals(sampled.map { it.kind }, sampled.map { it.kind }.sortedBy { it.ordinal })
    }

    @Test
    fun `a capped sample is a prefix of the shuffled kind`() {
        val all = MutantSampler.sample(candidates, 5).filter { it.kind == MutantKind.RETURN_DEFAULT }
        val capped = MutantSampler.sample(candidates, 5, perKind = 3).filter { it.kind == MutantKind.RETURN_DEFAULT }
        assertEquals(all.take(3), capped)
    }

    @Test
    fun `duplicates are dropped and a zero cap is rejected`() {
        assertEquals(candidates.size, MutantSampler.sample(candidates + candidates, 1).size)
        assertFailsWith<IllegalArgumentException> { MutantSampler.sample(candidates, 1, perKind = 0) }
    }

    @Test
    fun `a mutant path with a backslash is rejected so ids never depend on the separator`() {
        assertFailsWith<IllegalArgumentException> { Mutant(MutantKind.REMOVE_CALL, "a\\b.kt", 1) }
    }
}
