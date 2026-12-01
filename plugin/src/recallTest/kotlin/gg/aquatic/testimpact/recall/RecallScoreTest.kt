package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecallScoreTest {
    private fun observation(
        kind: MutantKind = MutantKind.NEGATE_CONDITION,
        line: Int = 1,
        compiled: Boolean = true,
        failing: Set<String> = emptySet(),
        unattributed: Boolean = false,
        executed: Set<String> = emptySet(),
        candidates: Int = 10,
        fullFallback: Boolean = false,
        reproduced: Boolean = true,
    ) = MutantObservation(
        Mutant(kind, "m/src/main/java/A.java", line), compiled, failing, unattributed, executed, candidates, fullFallback, reproduced,
    )

    private fun outcome(o: MutantObservation, baseline: Set<String> = emptySet()) = RecallScore.classify(o, baseline).outcome

    @Test
    fun `every classification`() {
        assertEquals(Outcome.STILLBORN, outcome(observation(compiled = false, failing = setOf("A"))))
        assertEquals(Outcome.SURVIVED, outcome(observation()))
        assertEquals(Outcome.UNATTRIBUTED, outcome(observation(unattributed = true)))
        assertEquals(Outcome.CAUGHT, outcome(observation(failing = setOf("A", "B"), executed = setOf("A", "B", "C"))))
        assertEquals(Outcome.ESCAPED, outcome(observation(failing = setOf("A", "B"), executed = setOf("A"))))
        assertEquals(Outcome.FLAKY, outcome(observation(failing = setOf("A"), executed = emptySet(), reproduced = false)))
    }

    @Test
    fun `the wide-change summary takes the median over killed mutants only`() {
        fun withCases(failing: Set<String>, vararg shares: Double) = observation(failing = failing, executed = failing).copy(
            wideChange = shares.map { WideChangeCase(it, true) },
        )
        val score = RecallScore.of(
            listOf(
                withCases(setOf("A"), 0.2, 0.9),
                withCases(setOf("A"), 0.4),
                withCases(emptySet(), 0.99),
            ),
            emptySet(),
        )
        assertEquals(WideChangeSummary(3, 0.4, 1.0), score.wideChange)
        assertEquals(WideChangeSummary(0, null, null), RecallScore.of(emptyList(), emptySet()).wideChange)
        assertEquals(0.5, WideChangeSummary.of(listOf(WideChangeCase(0.25, true), WideChangeCase(0.75, false))).medianSelectedShare)
    }

    @Test
    fun `the full-run share is the full fallbacks over the killed mutants`() {
        val score = RecallScore.of(
            listOf(
                observation(line = 1, failing = setOf("A"), executed = setOf("A"), fullFallback = true),
                observation(line = 2, failing = setOf("A"), executed = setOf("A")),
                observation(line = 3),
            ),
            emptySet(),
        )
        assertEquals(0.5, score.total.fullShare)
        assertNull(RecallScore.of(emptyList(), emptySet()).total.fullShare)
    }

    @Test
    fun `baseline failures are not held against a mutant`() {
        val baseline = setOf("Broken")
        assertEquals(Outcome.SURVIVED, outcome(observation(failing = setOf("Broken")), baseline))
        assertEquals(Outcome.CAUGHT, outcome(observation(failing = setOf("Broken", "A"), executed = setOf("A")), baseline))
        val escaped = RecallScore.classify(observation(failing = setOf("Broken", "A", "B"), executed = setOf("A")), baseline)
        assertEquals(setOf("A", "B"), escaped.broken)
        assertEquals(setOf("B"), escaped.missed)
    }

    @Test
    fun `recall is not available without a killed mutant`() {
        val score = RecallScore.of(listOf(observation(), observation(line = 2, compiled = false)), emptySet())
        assertNull(score.total.recall)
        assertNull(score.total.precision)
        assertEquals(0, score.total.killed)
    }

    @Test
    fun `recall precision and saving are computed over the right sets`() {
        val observations = listOf(
            observation(line = 1, failing = setOf("A"), executed = setOf("A", "X"), candidates = 10),
            observation(line = 2, failing = setOf("A", "B"), executed = setOf("A"), candidates = 10),
            observation(line = 3, failing = setOf("A"), executed = setOf("A", "B"), candidates = 10, fullFallback = true),
            observation(line = 4, executed = setOf("A"), candidates = 10),
            observation(line = 5, compiled = false, candidates = 99),
            observation(line = 6, failing = setOf("C"), reproduced = false, candidates = 10),
        )
        val total = RecallScore.of(observations, emptySet()).total
        assertEquals(6, total.mutants)
        assertEquals(1, total.stillborn)
        assertEquals(1, total.survived)
        assertEquals(1, total.flaky)
        assertEquals(3, total.killed)
        assertEquals(2, total.caught)
        assertEquals(1, total.escaped)
        assertEquals(1, total.fullFallback)
        assertEquals(2.0 / 3.0, total.recall)
        assertEquals(3.0 / 5.0, total.precision)
        assertEquals(1.0 - 6.0 / 50.0, total.saving)
    }

    @Test
    fun `metrics split per kind and skip kinds without mutants`() {
        val score = RecallScore.of(
            listOf(
                observation(MutantKind.REMOVE_CALL, 1, failing = setOf("A"), executed = setOf("A")),
                observation(MutantKind.CHANGE_CONSTANT, 2, failing = setOf("A"), executed = emptySet()),
            ),
            emptySet(),
        )
        assertEquals(setOf(MutantKind.REMOVE_CALL, MutantKind.CHANGE_CONSTANT), score.perKind.keys)
        assertEquals(1.0, score.perKind.getValue(MutantKind.REMOVE_CALL).recall)
        assertEquals(0.0, score.perKind.getValue(MutantKind.CHANGE_CONSTANT).recall)
        assertEquals(listOf(2), score.escaped.map { it.observation.mutant.line })
    }
}
