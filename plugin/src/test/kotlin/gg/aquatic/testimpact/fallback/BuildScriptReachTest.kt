package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.fallback.BuildScriptReach.Reach
import kotlin.test.Test
import kotlin.test.assertEquals

class BuildScriptReachTest {

    private val core = TaskRoots("", "core", listOf("core/src/main/kotlin", "core/build/classes", "api/build/classes"))

    private fun reach(path: String, content: String?, task: TaskRoots = core): Reach = BuildScriptReach.reaches(path, content, task)

    @Test
    fun `a module script that stays in its module reaches its own task`() {
        assertEquals(Reach.REACHED, reach("core/build.gradle.kts", "tasks.test { systemProperty(\"a\", \"b\") }"))
    }

    @Test
    fun `a script of a project the task does not read is not reached`() {
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "version = \"2\""))
    }

    @Test
    fun `a script of a project whose output the task reads is reached`() {
        assertEquals(Reach.REACHED, reach("api/build.gradle.kts", "version = \"2\""))
        assertEquals(Reach.REACHED, reach("api/gradle.properties", "a=b"))
    }

    @Test
    fun `a sibling directory with the same prefix is not below the script directory`() {
        assertEquals(Reach.NOT_REACHED, reach("co/build.gradle.kts", "x = 1"))
    }

    @Test
    fun `the root script, settings and logic directories are not module scripts`() {
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("build.gradle.kts", "x = 1"))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("gradle.properties", "x=1"))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("settings.gradle.kts", "x = 1"))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("core/gradle/libs.gradle.kts", "x = 1"))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("buildSrc/build.gradle.kts", "x = 1"))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("build-logic/core/build.gradle.kts", "x = 1"))
    }

    @Test
    fun `a build below a nested settings directory has its own root`() {
        val nested = TaskRoots("tools", "tools/core", listOf("tools/core/src"))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("tools/build.gradle.kts", "x = 1", nested))
        assertEquals(Reach.REACHED, reach("tools/core/build.gradle.kts", "x = 1", nested))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("core/build.gradle.kts", "x = 1", nested))
    }

    @Test
    fun `every cross project token keeps the script wide`() {
        val tokens = listOf(
            "allprojects { }", "subprojects { }", "rootProject.name", "getRootProject()", "findProject(\":a\")",
            "evaluationDependsOn(\":a\")", "evaluationDependsOnChildren()", "configure(listOf(a)) { }", "gradle.projectsLoaded { }",
            "project(\":a\").tasks", "project(\":a\") { }", "project(\":a\")?.name", "project(\":a\")!!",
            "project(\":a\"", "project (\":b\") .x",
        )
        for (token in tokens) assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle.kts", token), token)
    }

    @Test
    fun `a dependency on a project is not a cross project access`() {
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "dependencies { api(project(\":api\")) }"))
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "dependencies { implementation(project(path = \":api\")) }"))
    }

    @Test
    fun `words that only contain a token are not the token`() {
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "val myallprojects = 1\nval sgradle = 2\nfoo.gradle.bar()"))
    }

    @Test
    fun `an unreadable side keeps the script wide`() {
        assertEquals(Reach.CROSS_PROJECT, reach("core/build.gradle.kts", null))
    }

    @Test
    fun `backslash paths are read like slash paths`() {
        assertEquals(Reach.REACHED, reach("core\\build.gradle.kts", "x = 1"))
    }
}
