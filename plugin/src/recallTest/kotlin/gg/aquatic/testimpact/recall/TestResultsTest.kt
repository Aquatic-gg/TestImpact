package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.io.TempDir
import org.xml.sax.SAXException

class TestResultsTest {
    private fun suite(vararg cases: String) = "<?xml version=\"1.0\"?><testsuite name=\"s\">${cases.joinToString("")}</testsuite>"

    private fun case(owner: String, inner: String = "") = "<testcase name=\"t\" classname=\"$owner\">$inner</testcase>"

    @Test
    fun `failures and errors fail a class and passes only execute it`() {
        val results = TestResults.parse(
            suite(
                case("p.Passing"),
                case("p.Failing", "<failure message=\"m\"/>"),
                case("p.Erroring", "<error message=\"m\"/>"),
            )
        )
        assertEquals(setOf("p.Passing", "p.Failing", "p.Erroring"), results.executed)
        assertEquals(setOf("p.Failing", "p.Erroring"), results.failing)
    }

    @Test
    fun `skipped tests do not count as executed`() {
        val results = TestResults.parse(suite(case("p.Off", "<skipped/>"), case("p.Mixed", "<skipped/>"), case("p.Mixed")))
        assertEquals(setOf("p.Mixed"), results.executed)
        assertEquals(emptySet(), results.failing)
    }

    @Test
    fun `nested classes count as their top level class`() {
        val results = TestResults.parse(
            suite(case("p.Outer\$Inner", "<failure/>"), case("p.Outer\$Inner\$Deeper"), case("p.Other"))
        )
        assertEquals(setOf("p.Outer", "p.Other"), results.executed)
        assertEquals(setOf("p.Outer"), results.failing)
    }

    @Test
    fun `a document type declaration is refused`() {
        val xml = "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><testsuite><testcase classname=\"p.A\">&e;</testcase></testsuite>"
        assertFailsWith<SAXException> { TestResults.parse(xml) }
    }

    @Test
    fun `a directory is merged and a missing one is empty`(@TempDir dir: Path) {
        dir.resolve("TEST-p.A.xml").writeText(suite(case("p.A", "<failure/>")))
        dir.resolve("TEST-p.B.xml").writeText(suite(case("p.B")))
        dir.resolve("binary").createDirectories()
        dir.resolve("notes.xml").writeText("not a report")
        val results = TestResults.read(dir)
        assertEquals(setOf("p.A", "p.B"), results.executed)
        assertEquals(setOf("p.A"), results.failing)
        assertEquals(TestResults.EMPTY, TestResults.read(dir.resolve("absent")))
    }

    @Test
    fun `a broken report names its file`(@TempDir dir: Path) {
        Files.writeString(dir.resolve("TEST-p.A.xml"), "<testsuite>")
        val error = assertFailsWith<IllegalStateException> { TestResults.read(dir) }
        assertEquals(true, error.message?.contains("TEST-p.A.xml"))
    }
}
