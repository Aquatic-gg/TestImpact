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
    fun `getter forms and the task path lookups escape`() {
        val tokens = listOf(
            "getRootProject()", "getAllprojects()", "getSubprojects()", "getParent()", "getChildProjects()", "childProjects",
            "tasks.getByPath(\":b:test\")", "tasks.findByPath(\":b:test\")", "getExtraProperties()", "getRootDir()", "getProject(\":b\")",
            "getAllTasks(true)", "evaluationDependsOn(\":b\")", "getSharedServices()",
        )
        for (token in tokens) assertNotNull(escapes(clean, "$clean$token\n"), token)
    }

    @Test
    fun `an extension function helper is found under its own name`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to
            "package gg\n\nimport org.gradle.api.Project\n\nfun Project.alignTests() = rootProject.subprojects { }\n"
        val text = "$clean\nalignTests()\n"

        assertTrue(escapes(text, text, logic(helper))!!.contains("alignTests"))
        val property = "build-logic/src/main/kotlin/gg/Props.kt" to "package gg\n\nval Project.everything get() = rootProject\n"
        assertTrue(escapes(clean, "$clean\neverything\n", logic(property))!!.contains("everything"))
    }

    @Test
    fun `typed java and groovy methods are found under their names`() {
        val java = "build-logic/src/main/java/gg/Align.java" to
            "package gg;\n\npublic class Align {\n    public static void run(Object p) {\n        p.getRootProject();\n    }\n}\n"
        val groovy = "build-logic/src/main/groovy/gg/Wide.groovy" to
            "package gg\n\nclass Wide {\n    static String spread(Object p) {\n        p.allprojects { }\n    }\n}\n"

        assertNotNull(escapes(clean, "$clean\nAlign.run(this)\n", logic(java)))
        assertTrue(escapes(clean, "$clean\nspread(this)\n", logic(groovy))!!.contains("spread"))
        assertNull(escapes(clean, "$clean\nrun(this)\n", logic("build-logic/src/main/java/gg/Quiet.java" to "package gg;\n\npublic class Quiet {\n    void other() { }\n}\n")))
    }

    @Test
    fun `a helper that reaches a tainted helper through any depth escapes, and a cycle ends`() {
        val outer = "build-logic/src/main/kotlin/gg/Outer.kt" to "package gg\n\nfun outer() = middle()\n"
        val middle = "build-logic/src/main/kotlin/gg/Middle.kt" to "package gg\n\nfun middle() = inner()\n"
        val inner = "build-logic/src/main/kotlin/gg/Inner.kt" to "package gg\n\nfun inner() = rootProject\n"
        val text = "$clean\nouter()\n"

        assertTrue(escapes(text, text, logic(outer, middle, inner))!!.contains("outer"))

        val ping = "build-logic/src/main/kotlin/gg/Ping.kt" to "package gg\n\nfun ping() = pong()\n"
        val pong = "build-logic/src/main/kotlin/gg/Pong.kt" to "package gg\n\nfun pong() = ping()\n"
        val cyclic = "$clean\nping()\n"
        assertNull(escapes(cyclic, cyclic, logic(ping, pong)))
        val reaching = "build-logic/src/main/kotlin/gg/Pong.kt" to "package gg\n\nfun pong() = ping() + inner()\n"
        assertTrue(escapes(cyclic, cyclic, logic(ping, reaching, inner))!!.contains("ping"))
    }

    @Test
    fun `too many logic sources to follow escape`() {
        val many = (1..2001).associate { "build-logic/src/main/kotlin/gg/F$it.kt" to "package gg\n\nfun f$it() = 1\n" }
        assertNotNull(escapes(clean, clean, LogicSources(many + (path to clean), listOf("build-logic"))))
    }

    @Test
    fun `a multi line apply that changes its plugin escapes`() {
        assertNotNull(escapes("apply(\n    plugin = \"java\"\n)\n", "apply(\n    plugin = \"base\"\n)\n"))
        assertNotNull(escapes("apply plugin: 'java',\n      to: 1\n", "apply plugin: 'java',\n      to: 2\n"))
        assertNull(escapes("apply(\n    plugin = \"java\"\n)\n// a\n", "apply(\n    plugin = \"java\"\n)\n// b\n"))
    }

    @Test
    fun `a plugin applied by a value that can change on its own escapes`() {
        val computed = "val id = \"java\"\napply(plugin = id)\n"
        assertEquals("the script applies a plugin by a value it computes", escapes(computed, computed))
        assertNotNull(escapes("apply(plugin = \"ja\" + \"va\")\n", "apply(plugin = \"ja\" + \"va\")\n"))
        assertNotNull(escapes("apply plugin: id\n", "apply plugin: id\n"))
        assertNull(escapes("apply(plugin = \"java\")\napply plugin: 'base'\napply(JavaPlugin::class.java)\n", "apply(plugin = \"java\")\napply plugin: 'base'\napply(JavaPlugin::class.java)\n"))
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
