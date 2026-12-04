package gg.aquatic.testimpact.escalation.internal

import gg.aquatic.testimpact.escalation.state.RunPhase
import org.gradle.api.tasks.testing.TestDescriptor
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Path
import kotlin.test.assertEquals

class RedRecorderTest {
    @TempDir
    lateinit var temp: Path

    private val root: TestDescriptor =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TestDescriptor::class.java)) { _, method, _ ->
            when (method.name) {
                "getName", "getDisplayName" -> "root"
                "isComposite" -> false
                "toString" -> "descriptor"
                else -> null
            }
        } as TestDescriptor

    private fun warningsOf(phase: RunPhase?, label: String?): List<String> {
        val fixture = EscalationTestProject(temp)
        val task = fixture.task("quickLike")
        val warnings = mutableListOf<String>()
        val recorder = RedRecorder(fixture.state("not a state file"), fixture.service, ":test", phase, emptySet(), label)
        recorder.listenerFor(task) { warnings.add(it) }.beforeSuite(root)
        return warnings
    }

    @Test
    fun `a quick phase recorder logs the user task path`() {
        val warnings = warningsOf(RunPhase.QUICK, ":test")
        assertEquals(true, warnings.isNotEmpty())
        assertEquals(true, warnings.all { it.startsWith("TestImpact :test: ") })
    }

    @Test
    fun `a recorder without a label logs its own task path`() {
        val warnings = warningsOf(RunPhase.FULL, null)
        assertEquals(true, warnings.isNotEmpty())
        assertEquals(true, warnings.all { it.startsWith("TestImpact :quickLike: ") })
    }
}
