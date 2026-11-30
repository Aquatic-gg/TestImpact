package gg.aquatic.testimpact.recall

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecallMainTest {

    @Test
    fun `invalid arguments stop with a message and a non-zero exit`() {
        for (args in listOf(
            listOf("--seed=abc"),
            listOf("--per-kind=0"),
            listOf("--max-mutants=100000"),
            listOf("--budget-minutes=0"),
            listOf("--project=/does/not/exist"),
            listOf("--unknown=1"),
        )) {
            val out = ByteArrayOutputStream()
            val err = ByteArrayOutputStream()
            val code = RecallMain.run(args, PrintStream(out), PrintStream(err))
            assertEquals(2, code, "exit code for $args")
            assertTrue(err.toString().startsWith("recall: "), "message for $args: $err")
            assertEquals("", out.toString(), "nothing is reported for $args")
        }
    }
}
