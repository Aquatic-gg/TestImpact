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
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle", "dependencies {\n    api project(':api')\n    testImplementation project(':b')\n}"))
    }

    private fun assertCross(script: String) = assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle.kts", script), script)

    @Test
    fun `a project kept in a variable is a cross project access`() {
        assertCross("val p = project(\":x\")\np.tasks.register(\"t\")")
        assertCross("val p =\n    project(\":x\")")
    }

    @Test
    fun `a project call that is the argument of another call with a block is a cross project access`() {
        assertCross("with(project(\":x\")) { version = \"1\" }")
        assertCross("run(project(\":x\")) { }")
    }

    @Test
    fun `the gradle object is a cross project access also after a dot`() {
        assertCross("project.gradle.taskGraph.whenReady { }")
        assertCross("val g = this.gradle.startParameter")
    }

    @Test
    fun `the parent of a project is a cross project access`() {
        assertCross("parent!!.tasks")
        assertCross("project.parent")
        assertCross("getParent()")
    }

    @Test
    fun `the child projects are a cross project access`() {
        assertCross("childProjects.values")
        assertCross("getChildProjects()")
    }

    @Test
    fun `the getter forms of all and sub projects are a cross project access`() {
        assertCross("getAllprojects()")
        assertCross("getSubprojects().forEach { }")
    }

    @Test
    fun `a task looked up by path is a cross project access`() {
        assertCross("tasks.getByPath(\":x:test\")")
        assertCross("tasks.findByPath(\":x:test\")")
    }

    @Test
    fun `words that only contain a token are not the token`() {
        assertEquals(
            Reach.NOT_REACHED,
            reach("app/build.gradle.kts", "val myallprojects = 1\nval sgradle = 2\nval parentheses = 3\nval childProjectsX = 4"),
        )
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
