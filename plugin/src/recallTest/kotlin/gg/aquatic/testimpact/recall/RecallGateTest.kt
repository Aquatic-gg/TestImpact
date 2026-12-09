package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecallGateTest {

    private fun mutant(line: Int) = Mutant(MutantKind.NEGATE_CONDITION, "m/src/main/java/a/A.java", line)

    private fun observation(line: Int, executed: Set<String>, reproduced: Boolean = true) = MutantObservation(
        mutant = mutant(line),
        compiled = true,
        failing = setOf("ATest"),
        executed = executed,
        candidates = 2,
        reproduced = reproduced,
    )

    private fun mode(
        id: String,
        observations: List<MutantObservation>,
        faults: List<String> = emptyList(),
        planned: Int = observations.size,
    ) = ModeRun(id, RecallScore.of(observations, emptySet()), faults, planned, observations.size)

    private fun run(vararg modes: ModeRun, partial: Boolean = false) = RecallRun(
        score = modes.first().score,
        mismatches = modes.flatMap { it.faults },
        partial = partial,
        measured = modes.first().measured,
        planned = modes.first().planned,
        perMode = modes.associateBy { it.id },
    )

    private val caught = listOf(observation(3, setOf("ATest")))

    @Test
    fun `a run in which every mode catches what it kills passes`() {
        assertEquals(emptyList(), RecallGate.failures(run(mode("git-diff", caught), mode("incremental-fresh", caught))))
    }

    @Test
    fun `an escape in one mode names the mode and the mutant`() {
        val failures = RecallGate.failures(
            run(mode("git-diff", caught), mode("incremental-stale", listOf(observation(5, setOf("BTest"))))),
        )
        assertEquals(1, failures.size, failures.toString())
        assertTrue("incremental-stale" in failures.single() && mutant(5).id in failures.single(), failures.single())
        assertTrue("ATest" in failures.single(), failures.single())
    }

    @Test
    fun `a flaky mutant fails the gate`() {
        val failures = RecallGate.failures(run(mode("git-diff", listOf(observation(7, setOf("BTest"), reproduced = false)))))
        assertTrue(failures.any { "git-diff: flaky ${mutant(7).id}" == it }, failures.toString())
    }

    @Test
    fun `a harness fault fails the gate with its mode`() {
        val failures = RecallGate.failures(
            run(mode("git-diff", caught), mode("incremental-fresh", caught, faults = listOf("harness fault, wrong state"))),
        )
        assertEquals(listOf("incremental-fresh: harness fault, wrong state"), failures)
    }

    @Test
    fun `a partial run and a mode that measured less than it planned fail the gate`() {
        assertTrue(RecallGate.failures(run(mode("git-diff", caught), partial = true)).any { "stopped early" in it })
        val failures = RecallGate.failures(run(mode("git-diff", caught, planned = 3)))
        assertTrue(failures.any { "measured 1 of 3" in it }, failures.toString())
    }

    @Test
    fun `a mode that killed nothing is vacuous and fails the gate`() {
        val survived = listOf(MutantObservation(mutant(9), compiled = true, executed = setOf("ATest"), candidates = 2))
        val failures = RecallGate.failures(run(mode("git-diff", caught), mode("incremental-absent", survived)))
        assertEquals(1, failures.size, failures.toString())
        assertTrue(failures.single().startsWith("incremental-absent: no mutant was killed"), failures.single())
    }

    @Test
    fun `a skipped edit is not a fault and does not fail the gate`() {
        val skipped = ModeRun("result-cache", RecallScore.of(caught, emptySet()), emptyList(), 1, 1, listOf("the trusted clock-reading class edit skipped: no file qualified"))
        assertEquals(emptyList(), RecallGate.failures(run(mode("git-diff", caught), skipped)))
    }

    @Test
    fun `a run without any mode fails the gate`() {
        val none = RecallRun(RecallScore.of(emptyList(), emptySet()), emptyList(), false, 0, 0)
        assertEquals(listOf("no harness mode ran"), RecallGate.failures(none))
    }
}
