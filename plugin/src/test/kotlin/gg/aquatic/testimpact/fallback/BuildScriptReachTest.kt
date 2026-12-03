package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.fallback.BuildScriptReach.Reach
import kotlin.test.Test
import kotlin.test.assertEquals

class BuildScriptReachTest {

    private val core = TaskRoots("", "core", listOf("core/src/main/kotlin", "core/build/classes", "api/build/classes"))

    /** By default the changed file lies in the directory of a project; [projects] lists them otherwise. */
    private fun reach(
        path: String,
        content: String?,
        task: TaskRoots = core,
        below: Map<String, List<String?>> = emptyMap(),
        projects: Set<String>? = setOf(path.replace('\\', '/').substringBeforeLast('/', "")),
    ): Reach = BuildScriptReach.reaches(path, content, task, projects) { below[it] ?: emptyList() }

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

    private fun assertPlain(script: String, path: String = "app/build.gradle.kts") =
        assertEquals(Reach.NOT_REACHED, reach(path, script), script)

    @Test
    fun `a project wrapped in platform, enforced platform or test fixtures is a plain dependency`() {
        assertPlain("dependencies {\n    implementation(platform(project(\":bom\")))\n}")
        assertPlain("dependencies {\n    api(enforcedPlatform(project(\":bom\")))\n}")
        assertPlain("dependencies {\n    testImplementation(testFixtures(project(\":api\")))\n}")
        assertPlain("dependencies {\n    implementation platform(project(':bom'))\n}", "app/build.gradle")
    }

    @Test
    fun `a dependency in a source set dependencies block, over lines or by a string name is plain`() {
        assertPlain("kotlin {\n    sourceSets {\n        commonMain.dependencies {\n            implementation(project(\":api\"))\n        }\n    }\n}")
        assertPlain("dependencies {\n    implementation(\n        project(\":api\")\n    )\n    api(project(\":b\")) // shared\n}")
        assertPlain("dependencies {\n    \"kspJvm\"(project(\":processor\"))\n}")
        assertPlain("dependencies { ksp(project(\":processor\")); testCompileOnly(project(\":b\")) }")
    }

    @Test
    fun `a project passed to a function of the script is a cross project access`() {
        assertCross("dependencies {\n    configureX(project(\":x\"))\n}")
        assertCross("dependencies {\n    configureApi(project(\":x\"))\n}")
        assertCross("fun testApi(p: Any) { }\ndependencies {\n    testApi(project(\":x\"))\n}")
        assertCross("val testApi = { p: Any -> }\ndependencies {\n    testApi(project(\":x\"))\n}")
    }

    @Test
    fun `a lazily kept project is a cross project access`() {
        assertCross("val p by lazy { project(\":x\") }")
        assertCross("dependencies {\n    val p by lazy { project(\":x\") }\n}")
    }

    @Test
    fun `a project in an elvis or an if branch is a cross project access`() {
        assertCross("dependencies {\n    implementation(x ?: project(\":y\"))\n}")
        assertCross("val p = x ?: project(\":y\")")
        assertCross("dependencies {\n    implementation(if (c) project(\":a\") else project(\":b\"))\n}")
        assertCross("dependencies {\n    if (c) project(\":a\") else null\n}")
    }

    @Test
    fun `a project given to a scope function is a cross project access`() {
        for (scope in listOf("with", "run", "apply", "also", "let", "configure")) {
            assertCross("dependencies {\n    $scope(project(\":x\")) { }\n}")
        }
        assertCross("dependencies {\n    implementation(project(\":x\").let { it })\n}")
        assertCross("dependencies {\n    implementation(project(\":x\")).also { }\n}")
    }

    @Test
    fun `a dependency on a project outside a dependencies block is a cross project access`() {
        assertCross("implementation(project(\":x\"))")
        assertCross("dependencies {\n    constraints {\n        implementation(project(\":x\"))\n    }\n}")
        assertCross("tasks.test {\n    implementation(project(\":x\"))\n}")
    }

    @Test
    fun `a dependency on a project with a block or a continued expression is a cross project access`() {
        assertCross("dependencies {\n    implementation(project(\":x\")) { isTransitive = false }\n}")
        assertCross("dependencies {\n    implementation(project(\":x\"))\n        .because(\"y\")\n}")
        assertCross("dependencies {\n    implementation(project(\":x\"), project(\":y\"))\n}")
        assertCross("dependencies {\n    foo.implementation(project(\":x\"))\n}")
        assertCross("dependencies {\n    implementation(platform(platform(project(\":x\"))))\n}")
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
    fun `the roots are asked once and only for a module script that may narrow`() {
        var asked = 0
        val lazy = TaskRoots("", "core") { asked++; listOf("core/build/classes") }
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle.kts", "allprojects { }", lazy))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("build.gradle.kts", "x = 1", lazy))
        assertEquals(0, asked)
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "x = 1", lazy))
        assertEquals(Reach.REACHED, reach("core/build.gradle.kts", "x = 1", lazy))
        assertEquals(1, asked)
    }

    @Test
    fun `unresolved roots keep the script wide`() {
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle.kts", "x = 1", TaskRoots("", "core") { null }))
    }

    @Test
    fun `a parent module directory among the roots reaches a child that lies elsewhere`() {
        val child = TaskRoots("", "relocated/child", listOf("relocated/child/src/test/java", "modules/parent"))
        assertEquals(Reach.REACHED, reach("modules/parent/build.gradle.kts", "extra[\"flag\"] = \"1\"", child))
        assertEquals(Reach.REACHED, reach("modules/parent/gradle.properties", "flag=1", child))
    }

    @Test
    fun `an unreadable side keeps the script wide`() {
        assertEquals(Reach.CROSS_PROJECT, reach("core/build.gradle.kts", null))
    }

    @Test
    fun `backslash paths are read like slash paths`() {
        assertEquals(Reach.REACHED, reach("core\\build.gradle.kts", "x = 1"))
    }

    @Test
    fun `the Groovy getter of the gradle object is a cross project access`() {
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle", "getGradle().taskGraph.whenReady { }"))
    }

    @Test
    fun `a Groovy project call without parentheses is a cross project access`() {
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle", "project ':x', {\n    version = '2'\n}"))
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle", "project \":x\" { }"))
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle", "dependencies { implementation project ':x' }"))
    }

    @Test
    fun `the word project inside a string is not a project call`() {
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "description = \"A project\"\nval s = \"it's a project\""))
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle", "description = 'A sample project'"))
    }

    @Test
    fun `a script that reads the model of another project reads every module`() {
        val reads = listOf(
            "tasks.test { systemProperty(\"v\", project(\":b\").version) }", "val b = findProject(\":b\")",
            "tasks.getByPath(\":b:jar\")", "tasks.findByPath(\":b:jar\")", "rootProject.childProjects[\"b\"]",
            "getChildProjects()", "evaluationDependsOn(\":b\")", "evaluationDependsOnChildren()",
            "rootProject.subprojects.forEach { }", "allprojects.map { it.version }", "getSubprojects().each { }",
            "test { systemProperty 'v', project(':b').version }", "def b = project ':b'",
        )
        for (script in reads) assertEquals(true, BuildScriptReach.readsOtherProjects(script), script)
    }

    @Test
    fun `a plain dependency, a configuration block or a task dependency reads no other model`() {
        val plain = listOf(
            "dependencies { implementation(project(\":b\")) }", "subprojects { apply(plugin = \"java\") }",
            "allprojects { group = \"x\" }", "tasks.test { dependsOn(\":b:jar\") }", "description = \"A project\"",
        )
        for (script in plain) assertEquals(false, BuildScriptReach.readsOtherProjects(script), script)
    }

    @Test
    fun `a task of a build that gets hold of other projects is reached by every module script`() {
        val reader = TaskRoots("", "core", { true }) { error("the roots are not needed") }
        assertEquals(Reach.REACHED, reach("app/build.gradle.kts", "x = 1", reader))
        assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle.kts", "allprojects { }", reader))
    }

    @Test
    fun `a project whose task the test depends on is reached through the roots`() {
        val depending = TaskRoots("", "a", listOf("a/src/test/java", "a", "b"))
        assertEquals(Reach.REACHED, reach("b/build.gradle.kts", "tasks.jar { manifest { } }", depending))
        assertEquals(Reach.NOT_REACHED, reach("k/build.gradle.kts", "x = 1", depending))
    }

    @Test
    fun `an unchanged script at or below the module that writes into an ancestor ends the narrowing`() {
        val writers = listOf(
            "rootProject.extra[\"av\"] = property(\"v\")", "parent!!.extra[\"av\"] = property(\"v\")",
            "rootProject.tasks.named(\"report\") { inputs.property(\"v\", property(\"v\")) }", "rootProject.version = property(\"v\")!!",
            "allprojects { version = \"1\" }", "gradle.projectsEvaluated { }", "System.setProperty(\"v\", property(\"v\").toString())",
        )
        for (writer in writers) {
            assertEquals(Reach.CROSS_PROJECT, reach("app/gradle.properties", "v=2", below = mapOf("app" to listOf(writer))), writer)
            val child = mapOf("app" to listOf("plugins { java }", "", writer))
            assertEquals(Reach.CROSS_PROJECT, reach("app/build.gradle.kts", "version = \"2\"", below = child), writer)
        }
    }

    @Test
    fun `scripts at or below the module that stay in their projects keep the narrowing`() {
        val quiet = mapOf("app" to listOf("plugins { java }\nversion = property(\"v\")!!\n", "", "dependencies { implementation(project(\":api\")) }"))
        assertEquals(Reach.NOT_REACHED, reach("app/gradle.properties", "v=2", below = quiet))
        assertEquals(Reach.NOT_REACHED, reach("app/gradle.properties", "v=2", below = mapOf("other" to listOf("rootProject.extra[\"x\"] = 1"))))
        assertEquals(Reach.REACHED, reach("api/gradle.properties", "v=2", below = mapOf("api" to listOf("version = property(\"v\")!!"))))
    }

    @Test
    fun `a script at or below the module that cannot be read ends the narrowing`() {
        assertEquals(Reach.CROSS_PROJECT, reach("app/gradle.properties", "v=2", below = mapOf("app" to listOf("plugins { java }", null))))
    }

    @Test
    fun `the scripts below are asked for only once the changed side stays in its module`() {
        val unasked: (String) -> List<String?> = { error("the scripts below are not needed") }
        assertEquals(Reach.CROSS_PROJECT, BuildScriptReach.reaches("app/build.gradle.kts", "rootProject.name", core, setOf("app"), unasked))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, BuildScriptReach.reaches("build.gradle.kts", "x = 1", core, setOf("app"), unasked))
        assertEquals(Reach.CROSS_PROJECT, BuildScriptReach.reaches("app/src/test/resources/x/build.gradle.kts", "x = 1", core, setOf("app"), unasked))
    }

    @Test
    fun `a script or property file in no project directory runs in full`() {
        val layout = setOf("core", "app", "api", "relocated/child")
        val outside = listOf(
            "core/src/functionalTest/resources/projects/foo/build.gradle.kts", "core/src/test/resources/fixture/gradle.properties",
            "app/src/main/resources/build.gradle", "sub/gradle.properties", "fixtures/foo/build.gradle.kts", "child/build.gradle.kts",
            "core/docs/build.gradle.kts",
        )
        for (path in outside) {
            assertEquals(Reach.CROSS_PROJECT, reach(path, "x = 1", projects = layout), path)
            assertEquals(Reach.CROSS_PROJECT, reach(path, null, projects = layout), path)
        }
        assertEquals(Reach.NOT_REACHED, reach("app/build.gradle.kts", "x = 1", projects = layout))
        assertEquals(Reach.REACHED, reach("core/gradle.properties", "x=1", projects = layout))
        val child = TaskRoots("", "relocated/child", listOf("relocated/child/src/test/java"))
        assertEquals(Reach.REACHED, reach("relocated/child/build.gradle.kts", "x = 1", child, projects = layout))
    }

    @Test
    fun `an unknown project layout keeps every module script wide`() {
        assertEquals(Reach.CROSS_PROJECT, reach("core/build.gradle.kts", "x = 1", projects = null))
        assertEquals(Reach.NOT_A_MODULE_SCRIPT, reach("build.gradle.kts", "x = 1", projects = null))
    }
}
