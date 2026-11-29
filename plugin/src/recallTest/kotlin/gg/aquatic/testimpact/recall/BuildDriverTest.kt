package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals

class BuildDriverTest {

    @Test
    fun `a gradle task path maps to the key of its reports`() {
        assertEquals("a/b:test", BuildDriver.resultKey(":a:b:test"))
        assertEquals("m:integrationTest", BuildDriver.resultKey(":m:integrationTest"))
        assertEquals(":test", BuildDriver.resultKey(":test"))
    }

    @Test
    fun `a crashed task is flagged even when another module has failing tests`() {
        val results = mapOf(
            "a:test" to TestResults(setOf("ATest"), setOf("ATest")),
            "b:test" to TestResults(setOf("BTest"), emptySet()),
        )
        assertEquals(listOf("b:test"), BuildDriver.tasksWithoutVerdict(listOf("a:test", "b:test"), results))
    }

    @Test
    fun `a task that left no report is flagged and failing tests clear it`() {
        val results = mapOf("a:test" to TestResults(setOf("ATest"), setOf("ATest")))
        assertEquals(listOf("c:test"), BuildDriver.tasksWithoutVerdict(listOf("a:test", "c:test"), results))
        assertEquals(emptyList(), BuildDriver.tasksWithoutVerdict(listOf("a:test"), results))
        assertEquals(emptyList(), BuildDriver.tasksWithoutVerdict(emptyList(), results))
    }
}
