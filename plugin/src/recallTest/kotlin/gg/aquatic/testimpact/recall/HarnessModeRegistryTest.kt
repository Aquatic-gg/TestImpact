package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import gg.aquatic.testimpact.gradle.internal.SelectionMode
import java.nio.file.Files
import java.nio.file.Path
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
        assertEquals(setOf(SelectionMode.INCREMENTAL, SelectionMode.RESULT_CACHE), HarnessModes.uncovered(listOf(GitDiffMode)))
        assertEquals(setOf(SelectionMode.RESULT_CACHE), HarnessModes.uncovered(HarnessModes.runnable - ResultCacheMode))
        assertEquals(SelectionMode.entries.toSet(), HarnessModes.uncovered(emptyList()))
    }

    @Test
    fun `a planned mode is not yet a selection mode and its entry goes when the mode arrives`() {
        val modes = SelectionMode.entries.map { it.name }.toSet()
        assertTrue(HarnessModes.planned.none { it.name in modes }, "${HarnessModes.planned} already exist as selection modes")
        assertEquals(emptyList(), HarnessModes.planned.map { it.name })
        assertTrue(HarnessModes.planned.all { it.task.isNotBlank() && it.mutants.isNotBlank() })
    }

    @Test
    fun `the mode ids are unique and every scenario has one`() {
        val ids = HarnessModes.runnable.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(3 + IncrementalScenario.entries.size, ids.size)
    }

    @Test
    fun `the result cache sample is the first eight plus up to four constants of the clocked file, none behind the inserted line`() {
        val directory = Files.createTempDirectory("recall-registry")
        try {
            val file = directory.resolve("a/src/main/kotlin/Defaults.kt")
            Files.createDirectories(file.parent)
            Files.writeString(file, "object Defaults {\n    const val LIMIT = 5\n    const val NAME = \"x\"\n\n    fun f() = 1\n}\n")
            val kinds = MutantKind.entries
            val others = (1..10).map { Mutant(kinds[it % kinds.size], "b/src/main/kotlin/Q$it.kt", it) }
            val constants = (1..8).map { Mutant(MutantKind.CHANGE_CONSTANT, "a/src/main/kotlin/Defaults.kt", it) }
            val planned = others + constants
            val constantFile = HarnessModes.constantFile(directory, planned)
            assertEquals("a/src/main/kotlin/Defaults.kt", constantFile)
            val candidates = HarnessModes.keyInputCandidates(directory, planned)
            assertEquals(listOf("a/src/main/kotlin/Defaults.kt"), candidates[KeyInputEdit.CONSTANT])
            val inputs = mapOf(KeyInputEdit.CONSTANT to "a/src/main/kotlin/Defaults.kt")

            val sample = ResultCacheMode.sample(planned, directory, inputs, Narrowing.CORPUS)

            assertEquals(planned.take(8), sample.take(8).filter { it in planned.take(8) })
            assertTrue(sample.none { it.path == constantFile && it.line > 3 }, "$sample")
            assertEquals(constants.take(3), sample.drop(8))
            assertEquals(sample, ResultCacheMode.sample(planned, directory, inputs, Narrowing.CORPUS))
            assertEquals(planned.take(8), ResultCacheMode.sample(planned))
        } finally {
            Workspace.deleteTree(directory)
        }
    }

    private val unbuilt = object : BuildRuns {
        override fun full(): FullRun = error("not built")
        override fun selecting(): SelectedRun = error("not built")
    }

    @Test
    fun `the duration and trusted edits go to the first two editable production classes, with two more mutants each`() {
        val directory = Files.createTempDirectory("recall-registry")
        try {
            val body = "{\n    fun f(x: Int): Int {\n        if (x > 0) {\n            return 1\n        }\n        return 0\n    }\n}\n"
            val files = mapOf(
                "a/src/main/kotlin/a/Clocked.kt" to "package a\n\nobject Clocked $body".replace("return 0", "return System.nanoTime().toInt()"),
                "a/src/test/kotlin/a/InTest.kt" to "package a\n\nclass InTest $body",
                "a/src/main/kotlin/a/First.kt" to "package a\n\nobject First $body",
                "a/src/main/kotlin/a/Second.kt" to "package a\n\nclass Second $body",
                "a/src/main/kotlin/a/Third.kt" to "package a\n\nclass Third $body",
            )
            for ((path, text) in files) {
                val file = directory.resolve(path)
                Files.createDirectories(file.parent)
                Files.writeString(file, text)
            }
            val kinds = MutantKind.entries
            val head = (1..8).map { Mutant(kinds[it % kinds.size], "b/src/main/kotlin/Q$it.kt", it) }
            val inFiles = files.keys.flatMap { path -> (11 downTo 2).map { Mutant(MutantKind.NEGATE_CONDITION, path, it) } }
            val planned = head + inFiles

            val candidates = HarnessModes.keyInputCandidates(directory, planned)
            val inputs = mapOf(KeyInputEdit.DURATION to "a/src/main/kotlin/a/First.kt", KeyInputEdit.TRUSTED to "a/src/main/kotlin/a/Second.kt")

            assertEquals(listOf("a/src/main/kotlin/a/First.kt", "a/src/main/kotlin/a/Second.kt", "a/src/main/kotlin/a/Third.kt"), candidates[KeyInputEdit.DURATION])
            assertEquals("a.Second", KeyInputEdit.TRUSTED.trust(directory.resolve("a/src/main/kotlin/a/Second.kt")))
            assertNull(KeyInputEdit.DURATION.trust(directory.resolve("a/src/main/kotlin/a/First.kt")))
            val sample = ResultCacheMode.sample(planned, directory, inputs, Narrowing.CORPUS)
            assertEquals(head, sample.take(8))
            val expected = listOf("First", "Second").flatMap { name ->
                listOf(9, 8).map { Mutant(MutantKind.NEGATE_CONDITION, "a/src/main/kotlin/a/$name.kt", it) }
            }
            assertEquals(expected, sample.drop(8), "the inserted line follows line 9, so lines 10 and 11 are left out")

            val services = directory.resolve("a/src/main/resources/META-INF/services/x.Api")
            Files.createDirectories(services.parent)
            Files.writeString(services, "# providers\na.First # the loud one\n")
            assertEquals(
                listOf("a/src/main/kotlin/a/Second.kt", "a/src/main/kotlin/a/Third.kt"),
                HarnessModes.keyInputCandidates(directory, planned)[KeyInputEdit.DURATION],
                "a service provider is reached only through the service loader",
            )

            Files.delete(services)
            val lookup = directory.resolve("c/src/test/java/c/Lookup.java")
            Files.createDirectories(lookup.parent)
            Files.writeString(lookup, "package c;\n\nclass Lookup {\n    Object find() throws Exception { return Class.forName(\"a.Second\"); }\n}\n")
            Files.createDirectories(directory.resolve("a/build/tmp"))
            Files.writeString(directory.resolve("a/build/tmp/Generated.kt"), "val name = \"a.Third\"\n")
            assertEquals(
                listOf("a/src/main/kotlin/a/First.kt", "a/src/main/kotlin/a/Third.kt"),
                HarnessModes.keyInputCandidates(directory, planned)[KeyInputEdit.DURATION],
                "a class named in a string literal is reached only through reflection by name; build output names nothing",
            )
        } finally {
            Workspace.deleteTree(directory)
        }
    }

    @Test
    fun `constants exist but every planned one sits below the clocked edit so another file is picked`() {
        val directory = Files.createTempDirectory("recall-registry")
        try {
            val annotated = directory.resolve("a/src/main/kotlin/Annotated.kt")
            val plain = directory.resolve("b/src/main/kotlin/Plain.kt")
            Files.createDirectories(annotated.parent)
            Files.createDirectories(plain.parent)
            Files.writeString(annotated, "object Annotated {\n    const val A = 1\n\n    @PublishedApi internal const val X = 2\n}\n")
            Files.writeString(plain, "object Plain {\n    const val LIMIT = 5\n\n    fun f() = 1\n}\n")
            val planned = listOf(
                Mutant(MutantKind.CHANGE_CONSTANT, "a/src/main/kotlin/Annotated.kt", 4),
                Mutant(MutantKind.CHANGE_CONSTANT, "b/src/main/kotlin/Plain.kt", 2),
            )

            assertEquals("b/src/main/kotlin/Plain.kt", HarnessModes.constantFile(directory, planned))
            assertNull(HarnessModes.constantFile(directory, planned.take(1)))
        } finally {
            Workspace.deleteTree(directory)
        }
    }

    @Test
    fun `no constant file means no clocked edit and the plain sample`() {
        val planned = mutants()

        assertEquals(planned.take(8), ResultCacheMode.sample(planned, Path.of("."), emptyMap(), Narrowing.CORPUS))
        assertNull(HarnessModes.constantFile(Path.of("."), planned))
        assertEquals(emptyMap(), HarnessModes.keyInputCandidates(Path.of("."), planned))
    }

    private fun mutants(): List<Mutant> {
        val kinds = MutantKind.entries - MutantKind.CHANGE_BUILD_SCRIPT - MutantKind.CHANGE_BUILD_DEPENDENCY -
            MutantKind.CHANGE_CONVENTION_PLUGIN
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
        val convention = Mutant(MutantKind.CHANGE_CONVENTION_PLUGIN, "build-logic/src/main/groovy/corpus.flagged.gradle", 2)
        val planned = listOf(script, convention) + mutants()
        for (scenario in IncrementalScenario.entries) {
            val sampled = IncrementalMode(scenario).sample(planned)
            assertTrue(sampled.none { it.kind == MutantKind.CHANGE_BUILD_SCRIPT || it.kind == MutantKind.CHANGE_CONVENTION_PLUGIN }, scenario.id)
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
