package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectAccessTest {

    private fun assertReaches(scripts: List<String>, shared: Boolean = false) {
        for (script in scripts) assertEquals(true, ProjectAccess.reaches(script, shared), script)
    }

    private fun assertStays(scripts: List<String>, shared: Boolean = false) {
        for (script in scripts) assertEquals(false, ProjectAccess.reaches(script, shared), script)
    }

    @Test
    fun `a Groovy spread over the projects is a read of them`() {
        assertReaches(
            listOf(
                "def versions = allprojects*.version", "println subprojects*.name", "def names = getAllprojects()*.name",
                "getSubprojects()*.version", "allprojects *. version", "rootProject.allprojects*.group",
            ),
        )
    }

    @Test
    fun `a write of the system properties or a build service is shared with every project`() {
        assertReaches(
            listOf(
                "System.setProperty(\"shared.mode\", \"x\")", "java.lang.System.setProperty(\"m\", v)", "System.getProperties().put(\"m\", v)",
                "System.properties['m'] = 'x'", "System.setProperties(p)", "System.clearProperty(\"m\")", "val set = System::setProperty",
                "import java.lang.System.setProperty", "import static java.lang.System.*",
                "gradle.sharedServices.registerIfAbsent(\"s\", S::class.java) { }", "services.registerIfAbsent(\"s\", S) { }",
                "abstract val registry: BuildServiceRegistry", "project.getGradle().getSharedServices()",
            ),
        )
        assertStays(listOf("val m = System.getProperty(\"m\")", "val home = System.getenv(\"HOME\")", "System.out.println(\"x\")"))
    }

    @Test
    fun `a Kotlin safe call chain over the projects is a read of them`() {
        assertReaches(
            listOf(
                "val v = parent?.subprojects?.find { it.name == \"b\" }?.version", "rootProject?.allprojects?.size",
                "project.parent?.childProjects?.get(\"b\")", "parent!!.subprojects.first().version",
            ),
        )
    }

    @Test
    fun `a walk name counts unless a block follows it directly`() {
        assertReaches(
            listOf(
                "allprojects.forEach { println(it.version) }", "subprojects.map { it.name }", "configure(subprojects) { }",
                "val all = allprojects", "subprojects\n    .filter { it.name != \"x\" }\n    .forEach { }", "allprojects()",
                "subprojects.each { }", "configure(subprojects.findAll { it.name != 'x' }) { }", "println(allprojects)",
                "def walk = this.&subprojects", "val walk = ::allprojects", "subprojects(action)", "subprojects",
            ),
        )
        assertStays(
            listOf(
                "allprojects { group = \"x\" }", "subprojects {\n    apply(plugin = \"java\")\n}", "subprojects\n{\n}",
                "subprojects { p -> p.group = 'x' }", "allprojects{ }", "val subprojectsOnly = 1", "val x = \"my_allprojects_x\"",
            ),
        )
    }

    @Test
    fun `a walk block reached through another project is a read`() {
        assertReaches(
            listOf(
                "rootProject.subprojects { }", "project.allprojects { }", "parent?.subprojects { }",
                "project(\":b\").subprojects { }", "rootProject\n    .allprojects { }",
            ),
        )
    }

    @Test
    fun `every gateway name counts in any form`() {
        assertReaches(
            listOf(
                "findProject(\":b\")", "project.findProject(':b')?.version", "evaluationDependsOn(\":b\")",
                "evaluationDependsOnChildren()", "childProjects[\"b\"]", "getChildProjects().b", "getAllprojects()",
                "getSubprojects()", "tasks.getByPath(\":b:jar\")", "tasks.findByPath(':b:jar')", "getAllTasks(true)",
                "getTasksByName(\"jar\", true)", "(dep as ProjectDependency).dependencyProject", "dep.getDependencyProject()",
                "(project as ProjectInternal).services", "val find = ::findProject", "this.&findProject",
            ),
        )
    }

    @Test
    fun `a project call is allowed only as a plain dependency argument`() {
        assertStays(
            listOf(
                "dependencies { implementation(project(\":b\")) }", "dependencies {\n    api(platform(project(\":p\")))\n}",
                "dependencies {\n    testImplementation(testFixtures(project(\":b\")))\n}",
                "dependencies {\n    implementation project(':b')\n}",
                "dependencies {\n    implementation(project(\":b\")) // the core\n    implementation(project(\":c\"))\n}",
                "description = \"A project\"",
            ),
        )
        assertReaches(
            listOf(
                "project(\":b\").version", "val b = project(\":b\")", "tasks.test { systemProperty(\"v\", project(\":b\").version) }",
                "project(\":b\") { }", "def b = project ':b'", "dependencies {\n    implementation(project(\":b\")) // the core\n        .version\n}",
                "dependencies {\n    implementation(project(\":b\"))\n    // note\n        .also { }\n}",
                "dependencies {\n    implementation(project(\":b\")) /* a */ /* b */\n    ?.let { }\n}",
                "val call = ::project", "def call = this.&project", "listOf(\":a\", \":b\").map(::project)",
            ),
        )
    }

    @Test
    fun `a typesafe project accessor is allowed only as a plain dependency argument`() {
        assertStays(
            listOf(
                "dependencies { implementation(projects.core) }", "dependencies {\n    api(projects.core.api)\n}",
                "dependencies {\n    implementation projects.core\n}", "val subprojectsDir = 1",
            ),
        )
        assertReaches(
            listOf(
                "val v = projects.core.version", "tasks.test { systemProperty(\"v\", projects.b.version) }",
                "project.projects.b.dependencyProject", "dependencies {\n    implementation(projects.core)\n        .because(\"x\")\n}",
                "println(projects.b)",
            ),
        )
    }

    @Test
    fun `the Gradle object counts unless it is read for the invocation only`() {
        assertReaches(
            listOf(
                "gradle.taskGraph.whenReady { }", "gradle.projectsEvaluated { }", "gradle.rootProject.allprojects", "getGradle()",
                "project.gradle.sharedServices", "getGradle().taskGraph", "val g = gradle", "gradle.allprojects { }",
                "gradle\n    .taskGraph", "gradle?.includedBuilds", "gradle.beforeProject { }", "println(gradle)",
                "getGradle().getTaskGraph()", "project.getGradle().startParameter.taskNames + gradle.parent",
            ),
        )
        assertStays(
            listOf(
                "gradle.startParameter.isOffline", "val v = gradle.gradleVersion", "gradle.gradleUserHomeDir", "gradle.gradleHomeDir",
                "getGradle().getStartParameter().isOffline()", "getGradle().startParameter", "project.gradle.startParameter.taskNames",
            ),
        )
    }

    @Test
    fun `the word gradle in a package, a file name, a coordinate or a host is no access`() {
        assertStays(
            listOf(
                "import org.gradle.api.tasks.testing.Test", "package gg.gradle.conventions", "tasks.withType<org.gradle.api.tasks.testing.Test> { }",
                "plugins { id(\"com.gradle.plugin-publish\") version \"1\" }", "plugins { `java-gradle-plugin` }",
                "apply(plugin = \"org.gradle.java\")", "val f = file(\"build.gradle.kts\")", "file('build.gradle')",
                "file(\"gradle.properties\")", "file(\"gradle/libs.versions.toml\")", "uri(\"https://plugins.gradle.org/m2\")",
                "implementation(\"com.x:gradle:1.0\")", "implementation(\"dev.gradleplugins:gradle-api:8\")", "gradlePlugin { }",
                "classpath(\"com.android.tools.build:gradle:8.0\")", "file(\"\$rootDir/gradle/x.txt\")", "implementation(gradleApi())",
                "val wrapper = \"gradle-wrapper.jar\"", "url = uri(\"https://services.gradle.org/distributions\")",
            ),
        )
    }

    @Test
    fun `rootProject and parent in the script of one project count only next to a walk block`() {
        val uses = listOf(
            "val flag = rootProject.extra[\"flag\"]", "parent?.extra?.get(\"flag\")", "rootProject.tasks.named(\"x\")",
            "project.parent!!.extensions", "getRootProject().ext.flag", "val root = rootProject", "getParent()",
        )
        assertStays(uses)
        assertReaches(uses, shared = true)
        assertReaches(uses.map { "subprojects { }\n$it" })
        assertReaches(uses.map { "allprojects {\n    $it\n}" })
    }

    @Test
    fun `rootProject and parent followed by a member that reads a place or a name never count`() {
        val inert = listOf(
            "rootProject.name", "rootProject.projectDir.resolve(\"x\")", "rootProject.file(\"config/x.xml\")", "parent?.name",
            "rootProject.layout.projectDirectory", "getRootProject().getProjectDir()", "rootProject.version", "parent!!.path",
            "rootProject.findProperty(\"x\")", "rootProject.rootDir", "rootProject.libs", "rootProject.fileTree(\"x\")",
            "dependencies { implementation(rootProject) }", "rootProject\n    .name",
        )
        assertStays(inert, shared = true)
        assertStays(inert.map { "subprojects { }\n$it" })
    }

    @Test
    fun `an assignment through rootProject or parent counts where the text is shared`() {
        assertReaches(listOf("rootProject.version = \"2\"", "parent.group = 'x'", "rootProject.description = \"d\""), shared = true)
        assertStays(listOf("if (rootProject.version == \"2\") { }"), shared = true)
    }

    @Test
    fun `a comment line is not read and a comment next to code is`() {
        assertStays(
            listOf(
                "// allprojects.forEach, see project(\":b\").version", "    // gradle.taskGraph\nversion = \"1\"",
                "/*\n * findProject(\":b\") was used here\n */\nversion = \"1\"", "/* getByPath */\nversion = \"1\"",
                "/**\n * Reads [Project.getSubprojects].\n */\nclass X",
            ),
        )
        assertReaches(
            listOf(
                "version = \"1\" // findProject(\":b\")", "val x = 1 /* allprojects.size */", "/* a */ findProject(\":b\")",
                "val s = \"\"\"\n// \${findProject(\":b\")}\n\"\"\"", "/*\n * a\n */ findProject(\":b\")",
                "/*\nfindProject(\":b\")\n*/", "// \"\"\"\nfindProject(\":b\")",
            ),
        )
    }

    @Test
    fun `a settings script counts only for the Gradle object`() {
        assertEquals(true, ProjectAccess.hooks("gradle.beforeProject { }"))
        assertEquals(true, ProjectAccess.hooks("gradle.allprojects { version = \"1\" }"))
        assertEquals(true, ProjectAccess.hooks("getGradle().projectsLoaded { }"))
        assertEquals(false, ProjectAccess.hooks("rootProject.name = \"x\"\ninclude(\"a\")\nproject(\":a\").projectDir = file(\"x\")"))
        assertEquals(false, ProjectAccess.hooks("pluginManagement { repositories { gradlePluginPortal() } }"))
        assertEquals(false, ProjectAccess.hooks("plugins { id(\"com.gradle.develocity\") version \"4\" }"))
        assertEquals(false, ProjectAccess.hooks("// gradle.beforeProject\ninclude(\"a\")"))
    }
}
