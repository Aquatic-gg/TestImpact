package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import gg.aquatic.testimpact.gradle.internal.SelectionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HarnessModeRegistryTest {

    @Test
    fun `every selection mode of the plugin has a runnable harness mode`() {
        assertEquals(emptySet(), HarnessModes.uncovered())
    }

    @Test
    fun `a selection mode no harness mode measures is reported`() {
        assertEquals(setOf(SelectionMode.INCREMENTAL), HarnessModes.uncovered(listOf(GitDiffMode)))
        assertEquals(SelectionMode.entries.toSet(), HarnessModes.uncovered(emptyList()))
    }

    @Test
    fun `a planned mode is not yet a selection mode and its entry goes when the mode arrives`() {
        val modes = SelectionMode.entries.map { it.name }.toSet()
        assertTrue(HarnessModes.planned.none { it.name in modes }, "${HarnessModes.planned} already exist as selection modes")
        assertEquals(listOf("BASELINE", "RESULT_CACHE"), HarnessModes.planned.map { it.name })
        assertTrue(HarnessModes.planned.all { it.task.isNotBlank() && it.mutants.isNotBlank() })
    }

    @Test
    fun `the mode ids are unique and every scenario has one`() {
        val ids = HarnessModes.runnable.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(1 + IncrementalScenario.entries.size, ids.size)
    }

    private fun mutants(): List<Mutant> {
        val kinds = MutantKind.entries - MutantKind.CHANGE_BUILD_SCRIPT
        return (1..30).map { Mutant(kinds[it % kinds.size], if (it % 3 == 1) "a/src/main/kotlin/P.kt" else "b/src/main/kotlin/Q$it.kt", it) }
    }

    @Test
    fun `the incremental sample is the first eight plus at most two more in the prior file`() {
        val planned = mutants()
        val prior = HarnessModes.priorFile(planned)
        assertEquals(planned.first().path, prior)
        val sample = IncrementalMode(IncrementalScenario.FRESH).sample(planned)
        assertEquals(planned.take(8), sample.take(8))
        val extra = sample.drop(8)
        assertEquals(2, extra.size)
        assertTrue(extra.all { it.path == prior })
        assertEquals(sample, IncrementalMode(IncrementalScenario.FRESH).sample(planned))
        assertEquals(planned, GitDiffMode.sample(planned))
    }

    @Test
    fun `a build script mutant is measured by the git diff mode only`() {
        val script = Mutant(MutantKind.CHANGE_BUILD_SCRIPT, "core/build.gradle.kts", 3)
        val planned = listOf(script) + mutants()
        for (scenario in IncrementalScenario.entries) {
            assertTrue(IncrementalMode(scenario).sample(planned).none { it.kind == MutantKind.CHANGE_BUILD_SCRIPT }, scenario.id)
        }
        assertEquals(planned, GitDiffMode.sample(planned))
        assertEquals(IncrementalMode(IncrementalScenario.FRESH).sample(mutants()), IncrementalMode(IncrementalScenario.FRESH).sample(planned))
    }

    @Test
    fun `the prior file is the first code file and a resource is never one`() {
        val resource = Mutant(MutantKind.CHANGE_RESOURCE, "a/src/main/resources/x.yml", 1)
        val code = Mutant(MutantKind.NEGATE_CONDITION, "a/src/main/java/A.java", 2)
        assertEquals(code.path, HarnessModes.priorFile(listOf(resource, code)))
        assertNull(HarnessModes.priorFile(listOf(resource)))
    }

    private fun used(delta: Int) = IncrementalLine(State.USED, delta = delta)

    @Test
    fun `each scenario accepts the state it promises and nothing else`() {
        assertNull(IncrementalScenario.FRESH.expect(used(1), false))
        assertNotNull(IncrementalScenario.FRESH.expect(used(3), false))
        assertNull(IncrementalScenario.STALE.expect(used(2), false))
        assertNull(IncrementalScenario.STALE.expect(used(1), true))
        assertNotNull(IncrementalScenario.STALE.expect(used(1), false))
        assertNull(IncrementalScenario.ABSENT.expect(IncrementalLine(State.NONE), false))
        assertNotNull(IncrementalScenario.ABSENT.expect(used(1), false))
        assertNotNull(IncrementalScenario.OTHER_WORKTREE.expect(IncrementalLine(State.IGNORED, reason = "toolchain"), false))
        assertNull(IncrementalScenario.OTHER_WORKTREE.expect(used(2), false))
        assertNotNull(IncrementalScenario.OTHER_WORKTREE.expect(used(1), false))
        assertNull(IncrementalScenario.OTHER_WORKTREE.expect(used(1), true))
        assertNotNull(IncrementalScenario.OTHER_WORKTREE.expect(used(2), true))
        assertNotNull(IncrementalScenario.OTHER_WORKTREE.expect(IncrementalLine(State.NONE), false))
        assertNull(IncrementalScenario.OTHER_BASE.expect(IncrementalLine(State.IGNORED, reason = "base"), false))
        assertNotNull(IncrementalScenario.OTHER_BASE.expect(IncrementalLine(State.IGNORED, reason = "filter"), false))
    }

    @Test
    fun `a fresh snapshot is used with the mutant and, outside the prior file, possibly the file that consumes it`() {
        assertNull(IncrementalScenario.FRESH.expect(used(1), true))
        assertNotNull(IncrementalScenario.FRESH.expect(used(2), true))
        assertNull(IncrementalScenario.FRESH.expect(used(1), false))
        assertNull(IncrementalScenario.FRESH.expect(used(2), false))
        assertNotNull(IncrementalScenario.FRESH.expect(used(3), false))
        assertNotNull(IncrementalScenario.FRESH.expect(used(0), false))
        assertNotNull(IncrementalScenario.FRESH.expect(IncrementalLine(State.NONE), false))
    }

    @Test
    fun `a snapshot of another worktree is used, never refused`() {
        for (reason in listOf("toolchain", "settings", "filter", "left-diff", "red-memory", "selection-unknown", "base", "task", "plugin-version", "rule", null)) {
            assertNotNull(IncrementalScenario.OTHER_WORKTREE.expect(IncrementalLine(State.IGNORED, reason = reason), false), "$reason")
        }
    }

    @Test
    fun `a missing line is a fault in every scenario`() {
        for (scenario in IncrementalScenario.entries) assertNotNull(scenario.expect(null, false), scenario.id)
    }
}
