package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals

class PathReachTest {
    private val modules = listOf("a", "b", "b/child", "libs/core")

    private fun leaves(text: String, own: String?, atRoot: Boolean = own == ""): Boolean =
        PathReach.leaves(text, PathReach.Place(own, "", modules, atRoot))

    private fun assertLeaves(texts: List<String>, own: String? = "b", atRoot: Boolean = own == "") {
        for (text in texts) assertEquals(true, leaves(text, own, atRoot), text)
    }

    private fun assertStays(texts: List<String>, own: String? = "b", atRoot: Boolean = own == "") {
        for (text in texts) assertEquals(false, leaves(text, own, atRoot), text)
    }

    @Test
    fun `a constant path into the directory of another project leaves`() {
        assertLeaves(
            listOf(
                "val v = file(\"../a/gradle.properties\").readText()", "val v = file(\"../a/build.gradle.kts\")", "def v = file('../a/gradle.properties')",
                "layout.projectDirectory.file(\"../a/gradle.properties\")", "project.file(\"../a/src/main/resources/x.txt\")",
                "rootProject.file(\"a/gradle.properties\")", "rootProject.layout.projectDirectory.file(\"a/gradle.properties\")",
                "File(rootDir, \"a\")", "new File(rootDir, 'a/build.gradle')", "rootDir.resolve(\"a/gradle.properties\")",
                "rootProject.projectDir.resolve(\"a\")", "val v = \"\$rootDir/a/gradle.properties\"", "\"\${rootProject.projectDir}/a/build.gradle\"",
                "projectDir.resolve(\"../a\")", "File(projectDir, \"../a/gradle.properties\")", "\"\$projectDir/../a/gradle.properties\"",
                "from(\"../libs/core/src\")", "apply(from = \"../a/build.gradle.kts\")",
            ),
        )
    }

    @Test
    fun `a constant path to a project below or to a directory above a project leaves`() {
        assertLeaves(listOf("file(\"child/gradle.properties\")", "file(\"..\")", "rootProject.file(\"libs\")", "rootProject.fileTree(\".\")", "file(\"../libs\")"))
    }

    @Test
    fun `a constant path that lies in no other project stays`() {
        assertStays(
            listOf(
                "val v = file(\"gradle.properties\")", "file(\"src/main/schema\")", "layout.projectDirectory.dir(\"src\")",
                "file(\"../gradle.properties\")", "file(\"../config/detekt.yml\")", "from(\"../LICENSE\")", "file(\"../../outside/x\")",
                "rootProject.file(\"gradle/shared.gradle.kts\")", "rootProject.file(\"gradle.properties\")", "rootProject.file(\"b/config.xml\")",
                "rootDir.resolve(\"config\")", "File(rootDir, \"config/x.xml\")", "apply(from = \"\$rootDir/gradle/x.gradle.kts\")",
                "apply(from = \"../gradle/x.gradle.kts\")", "rootProject.layout.buildDirectory.dir(\"reports\")", "val out = rootProject.buildDir",
                "version = rootProject.version", "description = \"\${rootProject.name} b\"", "// file(\"../a/gradle.properties\")",
            ),
        )
    }

    @Test
    fun `a handle that points outside the project and names no constant place leaves`() {
        assertLeaves(
            listOf(
                "val r = rootDir", "val r = rootDir.toPath()", "fileTree(rootDir)", "rootProject.projectDir", "rootProject.files(\"a\", \"b\")",
                "rootProject.layout.projectDirectory.asFile", "layout.settingsDirectory.asFile", "val r = rootProject", "rootProject.run { file(\"x\") }",
                "projectDir.parentFile", "layout.projectDirectory.asFile.getParentFile()", "projectDir.toPath().parent", "buildFile.parent",
                "projectDir.resolveSibling(\"a\")", "rootProject.buildFile.parentFile", "parent!!.file(\"x\")", "parent?.projectDir", "val p = parent",
                "System.getProperty(\"user.dir\")", "val v = \"\$rootDir\"", "file(\"\$rootDir/\$name/gradle.properties\")", "rootProject.file(name)",
                "rootProject.afterEvaluate { file(\"x\") }", "rootProject.with { file('x') }", "rootProject.copySpec { from(\"x\") }",
                "rootProject.relativePath(name)", "rootProject.delete(name)", "isolated.rootProject.projectDirectory",
                "parent?.takeIf { it.name == \"x\" }?.file(\"y\")", "gradle.startParameter.currentDir", "layout.rootDirectory",
            ),
        )
        assertStays(listOf("project.parent?.name", "id(\"com.acme.parent\")", "val parentName = \"x\"", "val currentDirName = \"x\"", "rootProject.extra"))
    }

    @Test
    fun `the name of a module script counts wherever it is not handed to the own project`() {
        assertLeaves(
            listOf(
                "val f = dir.resolve(\"gradle.properties\")", "File(base, \"build.gradle.kts\")", "File(\"a/gradle.properties\")",
                "fileTree(projectDir) { include(\"**/gradle.properties\") }", "include(\"*.gradle.kts\")", "include(\"build.gradle*\")",
                "file(\"\$name/build.gradle\")", "val p = \"\"\"\n    ../a/gradle.properties\n\"\"\".trim()", "exec { commandLine(\"cat\", \"../a/gradle.properties\") }",
            ),
        )
        assertStays(
            listOf("File(\"config/gradle.properties\")", "include(\"**/*.properties\")", "file(\"gradle/wrapper/gradle-wrapper.properties\")", "id(\"org.gradle.toolchains\")"),
        )
    }

    @Test
    fun `a text that may run for any project keeps only what stays in that project or in the root`() {
        assertLeaves(
            listOf("file(\"../x\")", "file(\"sub/gradle.properties\")", "rootProject.file(\"a/config.xml\")", "target.rootDir", "target.file(\"gradle.properties\")"),
            own = null,
        )
        assertStays(
            listOf(
                "file(\"gradle.properties\")", "file(\"src/main/schema\")", "project.layout.projectDirectory.dir(\"src\")",
                "rootProject.file(\"gradle/x.gradle.kts\")", "target.rootProject.file(\"gradle.properties\")", "file(\"a/../b\")",
            ),
            own = null,
        )
    }

    @Test
    fun `the root handles of a text of the root name its own files`() {
        assertStays(
            listOf("val here = rootDir.absoluteFile.normalize().toPath()", "rootProject.projectDir.resolve(\"config\")", "file(\"gradle/x.gradle.kts\")", "settingsDir"),
            own = "",
        )
        assertLeaves(
            listOf(
                "file(\"a/gradle.properties\")", "rootDir.resolve(\"a/build.gradle.kts\")", "rootDir.resolve(\"a\").resolve(\"gradle.properties\")",
                "rootDir.parentFile", "fileTree(rootDir) { include(\"**/gradle.properties\") }",
            ),
            own = "",
        )
    }

    @Test
    fun `inside a block that walks the projects a path of the root must lie in no project`() {
        val walking = PathReach.Place(null, "", modules, atRoot = true, walks = true)
        val stays = listOf("subprojects { apply(from = rootDir.resolve(\"config/x.gradle\")) }", "subprojects { val r = rootDir }", "subprojects { file(\"src/x\") }")
        for (text in stays) assertEquals(false, PathReach.leaves(text, walking), text)
        val leaves = listOf(
            "subprojects { val s = rootDir.resolve(\"a/src\") }", "subprojects { file(\"../a/gradle.properties\") }",
            "subprojects { seen += file(\"gradle.properties\").readText() }", "subprojects { projectDir.parentFile }",
        )
        for (text in leaves) assertEquals(true, PathReach.leaves(text, walking), text)
    }

    @Test
    fun `a path of a nested build is placed below the root of that build`() {
        val nested = PathReach.Place("build-logic/conventions", "build-logic", listOf("a", "b"))
        val stays = listOf(
            "rootProject.file(\"gradle/x.gradle.kts\")", "rootProject.file(\"../gradle/libs.versions.toml\")", "file(\"../build.gradle.kts\")",
            "files(\"../../gradle/libs.versions.toml\")", "file(\"../../../outside/gradle.properties\")",
        )
        for (text in stays) assertEquals(false, PathReach.leaves(text, nested), text)
        val leaves = listOf("rootProject.file(\"../a/gradle.properties\")", "file(\"../../a/build.gradle.kts\")", "file(\"../../b\")", "val up = rootDir")
        for (text in leaves) assertEquals(true, PathReach.leaves(text, nested), text)
    }
}
