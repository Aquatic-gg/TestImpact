package gg.aquatic.testimpact.fallback

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ModuleReachTest {
    private val root = Path.of("/repo")
    private val layout = mapOf(
        ":" to root,
        ":lib" to root.resolve("lib"),
        ":lib:inner" to root.resolve("lib/inner"),
        ":app" to root.resolve("app"),
        ":other" to root.resolve("other"),
    )
    private val script = "lib/build.gradle.kts"
    private val scriptDir = root.resolve("lib")
    private val record = RunRecord("tc", classpath = "c".repeat(64), config = "d".repeat(64))

    private fun facts(
        components: Set<String> = setOf("org.x:y:1"),
        closure: Set<String>? = setOf(":app", ":other"),
        inputRoots: Set<Path> = setOf(root.resolve("app/src")),
        classpath: String = "c".repeat(64),
        config: String = "d".repeat(64),
    ) = ModelFacts(components, closure, inputRoots, classpath, config)

    private fun judge(
        taskPath: String = ":app:test",
        record: RunRecord? = this.record,
        model: ModelFacts? = facts(),
        layout: Map<String, Path>? = this.layout,
        scriptDir: Path = this.scriptDir,
        named: Boolean = false,
    ) = ModuleReach.judge(script, scriptDir, ModuleReach.Task(taskPath, record, model, layout) { named })

    private fun full(reach: ScriptReach) = assertIs<ScriptReach.Full>(reach)

    @Test
    fun `a module the task cannot reach is unreached`() {
        assertEquals(ScriptReach.Unreached, judge())
    }

    @Test
    fun `the task of the module itself is reached`() {
        val reach = full(judge(taskPath = ":lib:test"))
        assertTrue(reach.perTask)
        assertTrue("belongs to the module" in reach.detail, reach.detail)
    }

    @Test
    fun `a task of a child project below the module directory is reached`() {
        assertTrue("belongs to the module" in full(judge(taskPath = ":lib:inner:test")).detail)
    }

    @Test
    fun `a classpath that resolves the module is reached, a source-less component of another project is not`() {
        assertTrue(":lib" in full(judge(model = facts(components = setOf(":lib")))).detail)
        assertEquals(ScriptReach.Unreached, judge(model = facts(components = setOf(":other", "org.bom:platform:2"))))
    }

    @Test
    fun `a task graph that runs a task of the module is reached`() {
        assertTrue(":lib" in full(judge(model = facts(closure = setOf(":app", ":lib")))).detail)
    }

    @Test
    fun `a task graph that could not be read keeps the full run`() {
        assertTrue(full(judge(model = facts(closure = null))).perTask)
    }

    @Test
    fun `an input root above or below the module directory is reached`() {
        assertTrue("overlaps" in full(judge(model = facts(inputRoots = setOf(root)))).detail)
        assertTrue("overlaps" in full(judge(model = facts(inputRoots = setOf(root.resolve("lib/data"))))).detail)
    }

    @Test
    fun `a string that names the script is reached`() {
        assertTrue("names the script" in full(judge(named = true)).detail)
    }

    @Test
    fun `the name is not asked when the model already reaches the task`() {
        var asked = false
        ModuleReach.judge(script, scriptDir, ModuleReach.Task(":lib:test", record, facts(), layout) { asked = true; true })
        assertFalse(asked)
    }

    @Test
    fun `a fingerprint that differs from the last full run keeps the full run`() {
        assertTrue(full(judge(model = facts(classpath = "e".repeat(64)))).perTask)
        assertTrue(full(judge(model = facts(config = "e".repeat(64)))).perTask)
    }

    @Test
    fun `a marker without fingerprints or without a model keeps the full run`() {
        assertTrue("no fingerprint" in full(judge(record = RunRecord("tc"))).detail)
        assertTrue("no fingerprint" in full(judge(record = null)).detail)
        assertTrue("could not be read" in full(judge(model = null)).detail)
    }

    @Test
    fun `an unknown layout, a script outside the projects and the root script keep the full run`() {
        assertTrue("not known" in full(judge(layout = null)).detail)
        assertTrue("not known" in full(judge(layout = emptyMap())).detail)
        assertTrue("outside every project" in full(judge(scriptDir = root.resolve("fixtures/lib"))).detail)
        assertTrue("root project" in full(judge(scriptDir = root)).detail)
    }
}
