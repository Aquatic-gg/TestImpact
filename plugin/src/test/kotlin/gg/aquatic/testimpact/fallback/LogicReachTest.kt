package gg.aquatic.testimpact.fallback

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LogicReachTest {
    private val top = Path.of("repo").toAbsolutePath().normalize()
    private val plugin = "ConvXPlugin"
    private val descriptors = mapOf(plugin to setOf("conv.x"))

    private fun dir(vararg parts: String): String = parts.fold(top) { path, part -> path.resolve(part) }.toString()

    private fun applies(vararg entries: String) = entries.toList()

    private val snapshot: Map<String, Pair<String, List<String>>> = mapOf(
        ":" to (dir("build") to applies()),
        ":a" to (dir("a", "build") to applies("$plugin\tfile:/x")),
        ":b" to (dir("b", "build") to applies("Other\tfile:/y")),
        ":c" to (dir("c", "build") to applies()),
    )

    private fun decide(
        own: String,
        path: List<String> = emptyList(),
        inputs: List<String> = emptyList(),
        map: Map<String, Pair<String, List<String>>>? = snapshot,
        known: Map<String, Set<String>> = descriptors,
    ) = LogicReach.decide(setOf("conv.x"), map, known, own, path, inputs, top)

    @Test
    fun `a project that applies the plugin runs in full`() {
        assertEquals(LogicVerdict.Applied, decide(":a"))
    }

    @Test
    fun `a project that neither applies it nor consumes an applier is not reached`() {
        assertEquals(LogicVerdict.NotApplied, decide(":b", path = listOf(dir("b", "build", "classes"))))
    }

    @Test
    fun `the build directory of an applier on the class path reaches the task`() {
        assertEquals(LogicVerdict.Applied, decide(":c", path = listOf(dir("a", "build", "classes", "main"))))
        assertEquals(LogicVerdict.Applied, decide(":c", path = listOf(dir("a", "build", "libs", "a.jar"))))
    }

    @Test
    fun `an applier build directory among the inputs or a system property reaches the task`() {
        assertEquals(LogicVerdict.Applied, decide(":c", inputs = listOf(dir("a", "build", "generated"))))
        assertEquals(LogicVerdict.Applied, decide(":c", inputs = listOf(dir("c", "src", "x"), dir("a", "build", "data.json"))))
    }

    @Test
    fun `an input that is not an absolute path is unresolved`() {
        assertIs<LogicVerdict.Unresolved>(decide(":c", inputs = listOf("a/build/x")))
    }

    @Test
    fun `a plugin class that no project applied is unresolved, not cleared`() {
        val verdict = decide(":b", path = listOf(dir("b", "build", "classes")), map = snapshot.mapValues { it.value.first to applies() })
        assertIs<LogicVerdict.Unresolved>(verdict)
        assertTrue(verdict.detail.contains(plugin), verdict.detail)
    }

    @Test
    fun `a transformed artifact in a build directory is unresolved on the path and among the inputs`() {
        val transformed = dir("c", "build", ".transforms", "abc", "a.jar")
        assertIs<LogicVerdict.Unresolved>(decide(":c", path = listOf(transformed)))
        assertIs<LogicVerdict.Unresolved>(decide(":c", inputs = listOf(transformed)))
    }

    @Test
    fun `a library that applies nothing keeps its own build directory under the root one`() {
        val nested = snapshot + (":lib" to (dir("build", "lib") to applies()))
        assertEquals(LogicVerdict.NotApplied, decide(":c", path = listOf(dir("build", "lib", "libs", "lib.jar")), map = nested))
        assertEquals(LogicVerdict.Applied, decide(":c", path = listOf(dir("a", "build", "libs", "a.jar")), map = nested))
    }

    @Test
    fun `a class path entry in the repository under no build directory is unresolved`() {
        val verdict = decide(":c", path = listOf(dir("c", "libs", "x.jar")))
        assertIs<LogicVerdict.Unresolved>(verdict)
        assertTrue(verdict.detail.contains("no build directory"), verdict.detail)
    }

    @Test
    fun `a class path entry outside the repository is ignored`() {
        val outside = top.parent.resolve("elsewhere").resolve("lib.jar").toString()
        assertEquals(LogicVerdict.NotApplied, decide(":c", path = listOf(outside)))
    }

    private fun withHome(home: Path?, vararg path: String) =
        LogicReach.decide(setOf("conv.x"), snapshot, descriptors, ":c", path.toList(), emptyList(), top, home)

    private val inRepoHome = top.resolve(".gradle-home")

    @Test
    fun `an unowned entry under a gradle user home inside the repository is external`() {
        val jar = inRepoHome.resolve("caches").resolve("x.jar").toString()
        assertEquals(LogicVerdict.NotApplied, withHome(inRepoHome, jar))
        assertIs<LogicVerdict.Unresolved>(withHome(null, jar))
    }

    @Test
    fun `a home equal to the repository or containing it exempts nothing`() {
        val jar = dir("c", "libs", "x.jar")
        assertIs<LogicVerdict.Unresolved>(withHome(top, jar))
        assertIs<LogicVerdict.Unresolved>(withHome(top.parent, jar))
    }

    @Test
    fun `an unowned repository entry outside the home is unresolved`() {
        assertIs<LogicVerdict.Unresolved>(withHome(inRepoHome, dir("c", "libs", "x.jar")))
    }

    @Test
    fun `a build directory inside the home stays owned`() {
        val map = mapOf(
            ":a" to (inRepoHome.resolve("a-build").toString() to applies("$plugin\tfile:/x")),
            ":c" to (dir("c", "build") to applies()),
        )
        val verdict = LogicReach.decide(
            setOf("conv.x"), map, descriptors, ":c", listOf(inRepoHome.resolve("a-build").resolve("classes").toString()),
            emptyList(), top, inRepoHome,
        )
        assertEquals(LogicVerdict.Applied, verdict)
    }

    @Test
    fun `inUserHome follows its conditions`() {
        val inside = inRepoHome.resolve("x.jar")
        assertTrue(LogicReach.inUserHome(inside, top, inRepoHome))
        assertTrue(LogicReach.inUserHome(inRepoHome, top, inRepoHome))
        assertEquals(false, LogicReach.inUserHome(inside, top, null))
        assertEquals(false, LogicReach.inUserHome(inside, top, top))
        assertEquals(false, LogicReach.inUserHome(inside, top, top.parent))
        assertEquals(false, LogicReach.inUserHome(top.resolve("c").resolve("x.jar"), top, inRepoHome))
        assertEquals(false, LogicReach.inUserHome(top.parent.resolve("y.jar"), top, top.parent.resolve("home")))
    }

    @Test
    fun `a missing model is unresolved`() {
        assertIs<LogicVerdict.Unresolved>(decide(":a", map = null))
        assertIs<LogicVerdict.Unresolved>(decide(":a", map = emptyMap()))
        assertIs<LogicVerdict.Unresolved>(decide(":missing"))
    }

    @Test
    fun `an id the descriptors do not list is unresolved even for an applier`() {
        val verdict = decide(":a", known = mapOf(plugin to setOf("conv.y")))
        assertIs<LogicVerdict.Unresolved>(verdict)
        assertTrue(verdict.detail.contains("conv.x"), verdict.detail)
        assertIs<LogicVerdict.Unresolved>(decide(":a", known = emptyMap()))
    }

    @Test
    fun `every changed id must be in the descriptors`() {
        val verdict = LogicReach.decide(setOf("conv.x", "old.x"), snapshot, descriptors, ":a", emptyList(), emptyList(), top)
        assertIs<LogicVerdict.Unresolved>(verdict)
    }

    @Test
    fun `nested projects use the longest build directory`() {
        val nested = mapOf(
            ":" to (dir("build") to applies("$plugin\tfile:/x")),
            ":sub" to (dir("sub", "build") to applies()),
        )
        assertEquals(LogicVerdict.NotApplied, decide(":sub", path = listOf(dir("sub", "build", "classes")), map = nested))
        assertEquals(LogicVerdict.Applied, decide(":sub", path = listOf(dir("build", "classes")), map = nested))
    }

    @Test
    fun `a custom build directory outside the project directory is mapped by its own path`() {
        val custom = mapOf(
            ":a" to (dir("out", "a") to applies("$plugin\tfile:/x")),
            ":c" to (dir("c", "build") to applies()),
        )
        assertEquals(LogicVerdict.Applied, decide(":c", path = listOf(dir("out", "a", "classes")), map = custom))
        assertEquals(LogicVerdict.NotApplied, decide(":c", path = listOf(dir("c", "build", "classes")), map = custom))
        assertEquals(LogicVerdict.Unresolved("the class path entry '${dir("a", "build", "classes")}' lies in the repository under no build directory"), decide(":c", path = listOf(dir("a", "build", "classes")), map = custom))
    }
}
