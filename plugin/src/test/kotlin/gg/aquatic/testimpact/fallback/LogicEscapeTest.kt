package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LogicEscapeTest {

    private val path = "build-logic/src/main/kotlin/conv.gradle.kts"
    private val clean = "plugins { java }\ntasks.withType<Test>().configureEach { systemProperty(\"a\", \"b\") }\n"

    private fun logic(vararg extra: Pair<String, String>) = LogicSources(mapOf(path to clean) + extra, listOf("build-logic"))

    private fun escapes(before: String?, after: String?, logic: LogicSources = logic()) = LogicEscape.escapes(path, before, after, logic)

    @Test
    fun `a clean edit does not escape`() {
        assertNull(escapes(clean, clean.replace("\"b\"", "\"c\"")))
    }

    @Test
    fun `an import of the gradle api is not a token`() {
        val text = "import org.gradle.api.tasks.testing.Test\nimport org.gradle.api.Project\n$clean"
        assertNull(escapes(text, text))
    }

    @Test
    fun `each token escapes, on either side`() {
        val tokens = listOf(
            "rootProject.name", "project.parent", "allprojects { }", "subprojects { }", "project(\":a\")", "project ':a'", "findProject(\":a\")",
            "gradle.rootProject", "getGradle()", "settings.x", "System.getProperty(\"x\")", "gradle.sharedServices", "registerIfAbsent(\"a\")",
            "apply(from = \"x.gradle\")", "apply from: 'x.gradle'", "Class.forName(\"x\")", "ext.x = 1", "extra[\"x\"]", "list*.name", "rootDir",
        )
        for (token in tokens) {
            val tainted = "$clean$token\n"
            assertNotNull(escapes(tainted, clean), "after: $token")
            assertNotNull(escapes(clean, tainted), "before: $token")
        }
    }

    @Test
    fun `a changed plugin application escapes`() {
        assertEquals("the script changes its plugin applications", escapes(clean, clean.replace("java", "java\n    `maven-publish`")))
        assertNotNull(escapes("apply(plugin = \"java\")\n", "apply(plugin = \"base\")\n"))
        assertNotNull(escapes("apply plugin: 'java'\n", "apply plugin: 'base'\n"))
        assertNotNull(escapes("pluginManager.apply(\"java\")\n", ""))
    }

    @Test
    fun `an unchanged plugin application does not escape`() {
        assertNull(escapes("plugins {\n    java\n}\n// a\n", "plugins {\n    java // b\n}\n"))
    }

    @Test
    fun `a call to a helper whose text holds a token escapes`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to "package gg\n\nfun reachAll(p: Any) = p.rootProject\n"
        val text = "$clean\nreachAll(this)\n"

        assertTrue(escapes(text, text, logic(helper))!!.contains("reachAll"))
        assertNull(escapes(clean, clean, logic(helper)))
    }

    @Test
    fun `a call to a clean helper does not escape`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to "package gg\n\nfun harmless() = 1\n"
        val text = "$clean\nharmless()\n"

        assertNull(escapes(text, text, logic(helper)))
    }

    @Test
    fun `unreadable logic or a side that cannot be read escapes`() {
        assertNotNull(escapes(clean, clean, LogicSources(null)))
        assertNotNull(escapes(null, clean))
        assertNotNull(escapes(clean, null))
    }
}
