package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.gradle.SelectedEntry
import gg.aquatic.testimpact.gradle.TaskOutcome
import gg.aquatic.testimpact.gradle.TaskSelection
import gg.aquatic.testimpact.results.KeyRefusal
import gg.aquatic.testimpact.results.ResultStore
import gg.aquatic.testimpact.results.Taint
import gg.aquatic.testimpact.select.SelectReason
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ResultCacheLookupTest {
    @TempDir
    lateinit var root: Path

    private val repo = "a".repeat(64)
    private val clock = Instant.parse("2026-03-04T05:06:07Z")

    private fun key(name: String): String = name.hashCode().toUInt().toString(16).padStart(8, '0').repeat(8)

    private fun store(run: String) = ResultStore(root, repo, run, { clock })

    private fun passed(vararg names: String, builds: Int) {
        for (build in 1..builds) {
            val store = store("build-$build")
            names.forEach { store.recordGreen(key(it), ":test") }
        }
    }

    private fun entry(name: String) = SelectedEntry(name, SelectReason.REACHED, true, "o", name, emptyList(), emptyList())

    private fun selected(vararg names: String) = TaskSelection(
        taskPath = ":test",
        mode = TestImpactMode.AUTO,
        outcome = TaskOutcome.SELECTED,
        changedFiles = listOf("x"),
        candidateCount = 5,
        selected = names.map(::entry),
        fullRule = null,
        fullDetail = null,
        analysisMillis = 1,
    )

    private fun full(rule: String = FullRunRule.FIRST_RUN.id) = selected().copy(
        outcome = TaskOutcome.FULL, changedFiles = null, fullRule = rule,
    )

    private fun keys(
        cacheable: List<String>,
        topLevel: List<String> = cacheable,
        refused: Map<String, KeyRefusal> = emptyMap(),
    ) = ResultCacheLookup.Keys.Available(
        cacheable = cacheable,
        topLevel = topLevel,
        keyOf = { if (it in refused) null else key(it) },
        refusalOf = refused::get,
    )

    private fun apply(
        decision: TaskSelection,
        keys: ResultCacheLookup.Keys,
        red: RedState = RedState.NONE,
        mode: TestImpactMode = TestImpactMode.AUTO,
        fired: Set<FullRunRule> = emptySet(),
    ) = ResultCacheLookup.apply(decision, mode, red, store("now"), fired) { keys }

    @Test
    fun `a class that passed three builds is left out of a selection`() {
        passed("a.ATest", builds = 3)

        val result = apply(selected("a.ATest", "a.BTest"), keys(listOf("a.ATest", "a.BTest")))

        assertEquals(listOf("a.BTest"), result.decision.selected.map { it.className })
        assertEquals(listOf("a.ATest"), result.decision.cached.map { it.className })
        assertEquals(3, result.decision.cached.single().runs)
        assertEquals(ResultCacheOutcome(1, misses = 1, missed = listOf(ClassMiss("a.BTest", MissReason.NO_ENTRY))), result.outcome)
        assertEquals(mapOf("a.BTest" to key("a.BTest")), result.keys, "only the class that still runs is offered for recording")
        assertEquals(TaskOutcome.SELECTED, result.decision.outcome)
    }

    @Test
    fun `fewer than three builds is a miss and changes nothing`() {
        passed("a.ATest", builds = 2)
        val decision = selected("a.ATest")

        val result = apply(decision, keys(listOf("a.ATest")))

        assertSame(decision, result.decision)
        assertEquals(
            ResultCacheOutcome(0, misses = 1, missed = listOf(ClassMiss("a.ATest", MissReason.FEW_RUNS, 2))),
            result.outcome,
        )
    }

    @Test
    fun `every reason is named once, sorted, and reused or unkeyed classes are named in none`() {
        passed("a.FewTest", builds = 1)
        passed("a.OneMoreTest", builds = 2)
        passed("a.RedTest", "a.ReusedTest", builds = 3)
        store("red").markRed("a.RedTest", ":test")
        val names = listOf("a.FewTest", "a.NewTest", "a.OneMoreTest", "a.RedTest", "a.ReusedTest", "a.UnkeyedTest")

        val result = apply(
            selected(*names.toTypedArray()),
            keys(names, refused = mapOf("a.UnkeyedTest" to KeyRefusal.NONDETERMINISTIC)),
        )

        assertEquals(
            listOf(
                ClassMiss("a.FewTest", MissReason.FEW_RUNS, 1),
                ClassMiss("a.NewTest", MissReason.NO_ENTRY),
                ClassMiss("a.OneMoreTest", MissReason.FEW_RUNS, 2),
                ClassMiss("a.RedTest", MissReason.RED),
            ),
            result.outcome.missed,
        )
        assertEquals(result.outcome.blocked + result.outcome.misses, result.outcome.missed.size)
    }

    @Test
    fun `a selection of only reused classes becomes empty`() {
        passed("a.ATest", "a.BTest", builds = 3)

        val result = apply(selected("a.ATest", "a.BTest"), keys(listOf("a.ATest", "a.BTest")))

        assertEquals(TaskOutcome.EMPTY, result.decision.outcome)
        assertTrue(result.decision.selected.isEmpty())
        assertEquals(2, result.decision.cached.size)
    }

    @Test
    fun `a red mark blocks a class with a good entry`() {
        passed("a.ATest", builds = 3)
        store("red").markRed("a.ATest", ":test")

        val result = apply(selected("a.ATest"), keys(listOf("a.ATest")))

        assertEquals(ResultCacheOutcome(0, blocked = 1, missed = listOf(ClassMiss("a.ATest", MissReason.RED))), result.outcome)
        assertEquals(listOf("a.ATest"), result.decision.selected.map { it.className })
    }

    @Test
    fun `the taints of refused classes are counted and the top five listed by count, source and reason`() {
        val names = (1..8).map { "a.T${it}Test" }
        val refused = names.associateWith { KeyRefusal.NONDETERMINISTIC }
        val taintsOf: (String) -> List<Taint> = { name ->
            val index = name.removePrefix("a.T").removeSuffix("Test").toInt()
            when {
                index <= 3 -> listOf(Taint("p.Zed", KeyRefusal.NONDETERMINISTIC))
                index <= 5 -> listOf(Taint("p.Alpha", KeyRefusal.NONDETERMINISTIC), Taint("p.Alpha", KeyRefusal.DYNAMIC))
                else -> listOf(Taint("p.Solo$index", KeyRefusal.NONDETERMINISTIC))
            }
        }
        val available = ResultCacheLookup.Keys.Available(names, names, { null }, refused::get, taintsOf)

        val result = apply(selected(*names.toTypedArray()), available)

        assertEquals(
            listOf(
                Tainting(Taint("p.Zed", KeyRefusal.NONDETERMINISTIC), 3),
                Tainting(Taint("p.Alpha", KeyRefusal.NONDETERMINISTIC), 2),
                Tainting(Taint("p.Alpha", KeyRefusal.DYNAMIC), 2),
                Tainting(Taint("p.Solo6", KeyRefusal.NONDETERMINISTIC), 1),
                Tainting(Taint("p.Solo7", KeyRefusal.NONDETERMINISTIC), 1),
            ),
            result.outcome.tainting,
        )
    }

    @Test
    fun `an empty decision reuses and records nothing and leaves the store alone`() {
        passed("a.ATest", builds = 3)
        val decision = selected().copy(outcome = TaskOutcome.EMPTY)

        val result = apply(decision, keys(listOf("a.ATest")))

        assertEquals(ResultCacheOutcome(0, "no class is selected"), result.outcome)
        assertTrue(result.keys.isEmpty())
        assertSame(decision, result.decision)
        assertEquals(3, store("later").green(key("a.ATest"))?.runs)
    }

    @Test
    fun `classes without a key are counted by reason`() {
        passed("a.ATest", builds = 3)
        val refused = mapOf("a.BTest" to KeyRefusal.NONDETERMINISTIC, "a.CTest" to KeyRefusal.NONDETERMINISTIC)

        val result = apply(selected("a.ATest", "a.BTest", "a.CTest"), keys(listOf("a.ATest", "a.BTest", "a.CTest"), refused = refused))

        assertEquals(mapOf(KeyRefusal.NONDETERMINISTIC to 2), result.outcome.notCacheable)
        assertEquals(1, result.outcome.reused)
    }

    @Test
    fun `a first run leaves out reused classes and lists the rest`() {
        passed("a.ATest", builds = 3)
        val keys = keys(listOf("a.ATest", "a.BTest"), topLevel = listOf("a.ATest", "a.BTest", "a.Helper"))

        val result = apply(full(), keys)

        assertEquals(TaskOutcome.FULL, result.decision.outcome)
        assertEquals(listOf("a.BTest", "a.Helper"), result.decision.runClasses)
        assertEquals(listOf("a.ATest"), result.decision.cached.map { it.className })
    }

    @Test
    fun `a full run where every class is reused becomes empty`() {
        passed("a.ATest", "a.BTest", builds = 3)

        val result = apply(full(), keys(listOf("a.ATest", "a.BTest")))

        assertEquals(TaskOutcome.EMPTY, result.decision.outcome)
        assertNull(result.decision.fullRule)
        assertTrue(result.decision.runClasses.isEmpty())
    }

    @Test
    fun `every full run rule that no request or failure caused is eligible`() {
        passed("a.ATest", builds = 3)
        val rules = listOf(
            FullRunRule.FIRST_RUN, FullRunRule.BUILD_LOGIC, FullRunRule.WIDE_CHANGE,
            FullRunRule.DEPENDENCY_CHANGE, FullRunRule.TOOLCHAIN_CHANGE,
        )

        for (rule in rules) {
            val result = apply(full(rule.id), keys(listOf("a.ATest", "a.BTest")))

            assertEquals(1, result.outcome.reused, rule.id)
        }
    }

    @Test
    fun `any other full run rule is refused`() {
        passed("a.ATest", builds = 3)
        val allowed = setOf(
            FullRunRule.FIRST_RUN, FullRunRule.BUILD_LOGIC, FullRunRule.WIDE_CHANGE,
            FullRunRule.DEPENDENCY_CHANGE, FullRunRule.TOOLCHAIN_CHANGE,
        )

        for (rule in FullRunRule.entries - allowed) {
            val decision = full(rule.id)
            val result = apply(decision, keys(listOf("a.ATest")))

            assertSame(decision, result.decision, rule.id)
            assertTrue(result.outcome.refusal != null, rule.id)
        }
        val unknown = apply(full("mode-full"), keys(listOf("a.ATest")))
        assertTrue(unknown.outcome.refusal != null)
    }

    @Test
    fun `one fired rule outside the cacheable set refuses a full run that names a cacheable one`() {
        passed("a.ATest", builds = 3)
        val decision = full(FullRunRule.BUILD_LOGIC.id)

        val both = apply(decision, keys(listOf("a.ATest")), fired = setOf(FullRunRule.BUILD_LOGIC, FullRunRule.UNKNOWN_FILE_TYPE))
        assertSame(decision, both.decision)
        assertTrue(both.outcome.refusal.orEmpty().contains(FullRunRule.UNKNOWN_FILE_TYPE.id), both.outcome.refusal)

        val only = apply(decision, keys(listOf("a.ATest")), fired = setOf(FullRunRule.BUILD_LOGIC, FullRunRule.DEPENDENCY_CHANGE))
        assertEquals(1, only.outcome.reused)
    }

    @Test
    fun `a data file change refuses a selection too`() {
        passed("a.ATest", builds = 3)
        val decision = selected("a.ATest")

        val result = apply(decision, keys(listOf("a.ATest")), fired = setOf(FullRunRule.UNKNOWN_FILE_TYPE))

        assertSame(decision, result.decision)
        assertTrue(result.outcome.refusal != null)
    }

    @Test
    fun `classes that use the network, a random source or a container are never left out of a full run`() {
        passed("a.NetTest", "a.RandomTest", "a.ContainerTest", "a.PureTest", builds = 5)
        val names = listOf("a.NetTest", "a.RandomTest", "a.ContainerTest", "a.PureTest")
        val refused = names.take(3).associateWith { KeyRefusal.NONDETERMINISTIC }

        val result = apply(full(), keys(names, refused = refused))

        assertEquals(listOf("a.ContainerTest", "a.NetTest", "a.RandomTest"), result.decision.runClasses.sorted())
        assertEquals(listOf("a.PureTest"), result.decision.cached.map { it.className })
        assertTrue(result.keys.isEmpty(), "a class without a key is never recorded")
    }

    @Test
    fun `a mode other than auto and an empty selection are refused`() {
        passed("a.ATest", builds = 3)
        val decision = selected("a.ATest")

        assertTrue(apply(decision, keys(listOf("a.ATest")), mode = TestImpactMode.FULL).outcome.refusal != null)
        assertTrue(apply(decision.copy(outcome = TaskOutcome.EMPTY, selected = emptyList()), keys(listOf("a.ATest"))).outcome.refusal != null)
    }

    @Test
    fun `any red memory refuses the cache`() {
        passed("a.ATest", builds = 3)
        val decision = selected("a.ATest")
        val states = listOf(
            RedState.CORRUPT,
            RedState.NONE.copy(fullRunRequired = true),
            RedState.NONE.copy(unknownFailure = true),
            RedState.NONE.copy(red = setOf("a.BTest")),
            RedState.NONE.copy(lastPhase = RunPhase.QUICK, lastResult = RunResult.RED),
            RedState.NONE.copy(lastPhase = RunPhase.QUICK, lastResult = RunResult.RUNNING),
        )

        for (state in states) {
            val result = apply(decision, keys(listOf("a.ATest")), red = state)

            assertSame(decision, result.decision, state.toString())
            assertTrue(result.outcome.refusal != null, state.toString())
        }
    }

    @Test
    fun `a green last run does not refuse`() {
        passed("a.ATest", builds = 3)
        val state = RedState.NONE.copy(lastPhase = RunPhase.FULL, lastResult = RunResult.GREEN)

        assertEquals(1, apply(selected("a.ATest"), keys(listOf("a.ATest")), red = state).outcome.reused)
    }

    @Test
    fun `keys that are unavailable refuse with their reason and are not computed on an earlier refusal`() {
        val decision = selected("a.ATest")

        val unavailable = apply(decision, ResultCacheLookup.Keys.Unavailable("the classes are unreadable"))
        assertEquals("the classes are unreadable", unavailable.outcome.refusal)
        assertSame(decision, unavailable.decision)

        var computed = false
        ResultCacheLookup.apply(decision, TestImpactMode.FULL, RedState.NONE, store("now")) {
            computed = true
            keys(emptyList())
        }
        assertEquals(false, computed)
    }
}
