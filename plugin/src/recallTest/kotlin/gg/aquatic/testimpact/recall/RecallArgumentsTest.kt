package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class RecallArgumentsTest {

    @TempDir
    lateinit var temp: Path

    @Test
    fun `no argument gives the defaults`() {
        val parsed = RecallArguments.parse(emptyList())
        assertEquals(RecallArguments.DEFAULT_SEED, parsed.seed)
        assertNull(parsed.project)
        assertNull(parsed.perKind)
        assertNull(parsed.maxMutants)
        assertNull(parsed.budgetMinutes)
    }

    @Test
    fun `every argument is read`() {
        Files.createDirectory(temp.resolve(".git"))
        val parsed = RecallArguments.parse(
            listOf(
                "--seed=-7", "--project=$temp", "--per-kind=3", "--max-mutants=40", "--budget-minutes=90",
                "--report-dir=${temp.resolve("out")}",
            )
        )
        assertEquals(-7L, parsed.seed)
        assertEquals(temp.toAbsolutePath().normalize(), parsed.project)
        assertEquals(3, parsed.perKind)
        assertEquals(40, parsed.maxMutants)
        assertEquals(90, parsed.budgetMinutes)
        assertEquals(temp.resolve("out"), parsed.reportDir)
    }

    @Test
    fun `an invalid seed is rejected`() {
        assertRejected("--seed=abc", "--seed")
        assertRejected("--seed=1.5", "--seed")
        assertRejected("--seed=99999999999999999999", "--seed")
    }

    @Test
    fun `counts and the budget are bounded`() {
        assertRejected("--per-kind=0", "--per-kind")
        assertRejected("--per-kind=-1", "--per-kind")
        assertRejected("--per-kind=10001", "--per-kind")
        assertRejected("--max-mutants=0", "--max-mutants")
        assertRejected("--max-mutants=x", "--max-mutants")
        assertRejected("--budget-minutes=0", "--budget-minutes")
        assertRejected("--budget-minutes=1441", "--budget-minutes")
        assertEquals(10_000, RecallArguments.parse(listOf("--per-kind=10000")).perKind)
        assertEquals(1_440, RecallArguments.parse(listOf("--budget-minutes=1440")).budgetMinutes)
    }

    @Test
    fun `a project that is missing or not a git work tree is rejected`() {
        assertRejected("--project=${temp.resolve("missing")}", "--project")
        assertRejected("--project=$temp", "--project")
        assertRejected("--project=a\u0000b", "--project")
    }

    @Test
    fun `unknown, repeated, empty and malformed arguments are rejected`() {
        assertRejected("--nope=1", "Unknown")
        assertRejected("--seed=1", "--seed=2", expected = "twice")
        assertRejected("--seed=", expected = "no value")
        assertRejected("seed=1", expected = "--name=value")
        assertRejected("--seed", expected = "--name=value")
    }

    @Test
    fun `control characters of a rejected value are not echoed`() {
        val failure = assertFailsWith<IllegalArgumentException> { RecallArguments.parse(listOf("--seed=a\nb\u001b[31m")) }
        assertTrue(failure.message.orEmpty().none { it.isISOControl() })
    }

    private fun assertRejected(vararg args: String, expected: String = args.first().substringBefore('=')) {
        val failure = assertFailsWith<IllegalArgumentException> { RecallArguments.parse(args.toList()) }
        assertTrue(expected in failure.message.orEmpty(), "message '${failure.message}' should mention '$expected'")
    }
}
