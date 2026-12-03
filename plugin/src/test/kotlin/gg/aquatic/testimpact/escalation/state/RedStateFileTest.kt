package gg.aquatic.testimpact.escalation.state

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RedStateFileTest {
    @TempDir
    lateinit var temp: Path

    private fun read(text: String): RedState {
        val file = temp.resolve("x.state")
        Files.writeString(file, text)
        return RedStateFile.read(file)
    }

    private val valid = "testimpact-escalation 1\nfull-run-required=true\nunknown-failure=false\n"

    @Test
    fun `round trip`() {
        val state = RedState(true, setOf("app.B", "app.A\$Inner"), true, RunPhase.PARTIAL, RunResult.RED)
        assertEquals(state, read(RedStateFile.render(state)))
        val green = RedState(false, emptySet(), false, RunPhase.FULL, RunResult.GREEN)
        assertEquals(green, read(RedStateFile.render(green)))
        assertEquals(RedState.NONE, read(RedStateFile.render(RedState.NONE)))
    }

    @Test
    fun `render is sorted and stable`() {
        val state = RedState(true, setOf("b.B", "a.A"), false, RunPhase.QUICK, RunResult.GREEN)
        val text = RedStateFile.render(state)
        assertEquals(
            "testimpact-escalation 1\nfull-run-required=true\nunknown-failure=false\nlast-phase=quick\nlast-result=green\nred=a.A\nred=b.B\n",
            text,
        )
        assertEquals(text, RedStateFile.render(read(text)))
    }

    @Test
    fun `a stopped quick run round trips its not-run count after last-result`() {
        val state = RedState(true, setOf("a.A", "b.B"), false, RunPhase.QUICK, RunResult.RED, quickNotRun = 1)
        val text = RedStateFile.render(state)
        assertEquals(
            "testimpact-escalation 1\nfull-run-required=true\nunknown-failure=false\nlast-phase=quick\nlast-result=red\n" +
                "quick-not-run=1\nred=a.A\nred=b.B\n",
            text,
        )
        assertEquals(state, read(text))
        assertEquals(0, read(text.replace("quick-not-run=1", "quick-not-run=0")).quickNotRun)
    }

    @Test
    fun `a file without the key reads null and renders without it`() {
        val state = RedState(true, setOf("a.A"), false, RunPhase.QUICK, RunResult.RED)
        assertEquals(null, read(RedStateFile.render(state)).quickNotRun)
        assertFalse("quick-not-run" in RedStateFile.render(state))
    }

    @Test
    fun `a bad or repeated not-run count reads as corrupt`() {
        val cases = listOf("-1", "x", "", "10001", "+1", "1 ", "99999999999", "1.0")
        for (value in cases) assertTrue(read(valid + "quick-not-run=$value\n").isCorrupt(), "value '$value'")
        assertTrue(read(valid + "quick-not-run=1\nquick-not-run=1\n").isCorrupt(), "repeated")
        assertEquals(10_000, read(valid + "quick-not-run=10000\n").quickNotRun)
    }

    @Test
    fun `a missing file is none`() {
        assertSame(RedState.NONE, RedStateFile.read(temp.resolve("absent.state")))
    }

    @Test
    fun `a crlf file reads`() {
        val state = RedState(true, setOf("a.A"), false, RunPhase.FULL, RunResult.RED)
        assertEquals(state, read(RedStateFile.render(state).replace("\n", "\r\n")))
    }

    @Test
    fun `damaged files read as corrupt`() {
        val cases = mapOf(
            "empty" to "",
            "other header" to "something\nfull-run-required=true\nunknown-failure=false\n",
            "version 2" to "testimpact-escalation 2\nfull-run-required=true\nunknown-failure=false\n",
            "unknown key" to valid + "color=blue\n",
            "bad boolean" to "testimpact-escalation 1\nfull-run-required=yes\nunknown-failure=false\n",
            "bad phase" to valid + "last-phase=sideways\n",
            "bad result" to valid + "last-result=blue\n",
            "missing required key" to "testimpact-escalation 1\nunknown-failure=false\n",
            "duplicate key" to valid + "full-run-required=false\n",
            "no equals" to valid + "red\n",
            "blank line" to valid + "\nred=a.A\n",
            "glob" to valid + "red=a*b\n",
            "empty name" to valid + "red=\n",
            "long name" to valid + "red=" + "a".repeat(1_025) + "\n",
        )
        for ((label, text) in cases) assertTrue(read(text).isCorrupt(), label)
        for ((label, name) in refusedNames) assertTrue(RedStateFile.parse(valid + "red=$name\n").isCorrupt(), label)
    }

    private val refusedNames = mapOf(
        "line feed" to "a\nb",
        "carriage return" to "a\rb",
        "control char" to "a\u0001b",
        "next line" to "a\u0085b",
        "line separator" to "a\u2028b",
        "format char" to "a\u200Bb",
        "lone surrogate" to "a\uD800b",
        "semicolon" to "a;b",
        "bracket" to "a[b",
        "slash" to "a/b",
        "glob" to "a*b",
        "empty" to "",
        "long" to "a".repeat(1_025),
    )

    private val acceptedNames = setOf(
        "app.x() says y",
        "app.Calc (1)",
        "app.\$Odd name",
        "app.Ünï",
        "app.a=b",
        " app.Padded ",
        "app.😀",
    )

    @Test
    fun `names with spaces, parentheses and other printable characters round trip`() {
        val state = RedState(true, acceptedNames, false, RunPhase.FULL, RunResult.RED)
        assertEquals(state, read(RedStateFile.render(state)))
        val (state2, leftOut) = written(acceptedNames)
        assertFalse(leftOut)
        assertEquals(acceptedNames, state2.red)
    }

    @Test
    fun `fit leaves out each refused name and the file stays readable`() {
        for ((label, name) in refusedNames) {
            val (state, leftOut) = written(setOf("app.CalcTest", name))
            assertTrue(leftOut, label)
            assertFalse(state.isCorrupt(), label)
            assertEquals(setOf("app.CalcTest"), state.red, label)
        }
    }

    @Test
    fun `name limits`() {
        assertEquals(setOf("a".repeat(1_024)), read(valid + "red=" + "a".repeat(1_024) + "\n").red)
        val many = (1..10_000).joinToString("") { "red=c.C$it\n" }
        assertEquals(10_000, read(valid + many).red.size)
        assertTrue(read(valid + many + "red=c.Extra\n").isCorrupt())
    }

    private fun written(failures: Set<String>): Pair<RedState, Boolean> {
        val (kept, leftOut) = RedStateFile.fit(failures)
        val file = temp.resolve("fit.state")
        Files.writeString(file, RedStateFile.render(RedState(true, kept, leftOut, RunPhase.FULL, RunResult.RED)))
        return RedStateFile.read(file) to leftOut
    }

    @Test
    fun `fit leaves out what the reader would reject`() {
        val (state, leftOut) = written(setOf("app.CalcTest", "Login\nworks", "", "a".repeat(1_025)))
        assertTrue(leftOut)
        assertEquals(setOf("app.CalcTest"), state.red)
        assertFalse(state.isCorrupt())
        assertFalse(written(setOf("app.CalcTest", "app.A\$B")).second)
    }

    @Test
    fun `fit keeps the file within the count and size limits`() {
        val countLimited = (1..10_500).map { "c.C$it" }.toSet()
        val (byCount, countLeftOut) = written(countLimited)
        assertTrue(countLeftOut)
        assertEquals(10_000, byCount.red.size)
        val sizeLimited = (1..9_000).map { "p." + "a".repeat(200) + it }.toSet()
        val (bySize, sizeLeftOut) = written(sizeLimited)
        assertTrue(sizeLeftOut)
        assertFalse(bySize.isCorrupt())
        assertTrue(bySize.red.size in 1 until 9_000)
    }

    @Test
    fun `an oversized file is corrupt`() {
        val file = temp.resolve("big.state")
        Files.write(file, ByteArray(2 shl 20) { 'a'.code.toByte() })
        assertTrue(RedStateFile.read(file).isCorrupt())
    }

    @Test
    fun `invalid utf-8 is corrupt`() {
        val file = temp.resolve("bad.state")
        Files.write(file, byteArrayOf(0xC3.toByte(), 0x28))
        assertTrue(RedStateFile.read(file).isCorrupt())
    }

    @Test
    fun `a directory in place of the file is corrupt`() {
        val dir = Files.createDirectories(temp.resolve("dir.state"))
        assertTrue(RedStateFile.read(dir).isCorrupt())
    }
}
