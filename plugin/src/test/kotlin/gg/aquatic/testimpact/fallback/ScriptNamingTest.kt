package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScriptNamingTest {

    private fun names(path: String, text: String, scriptDir: String = "core") = ScriptNaming.names(path, scriptDir, text)

    @Test
    fun `a code generator source directory names its files`() {
        assertTrue(names("core/src/test/schema/x.json", "jsonSchema2Pojo { source = files(\"src/test/schema\") }"))
        assertTrue(names("core/src/test/schema/x.json", "jsonSchema2Pojo { source = files(\"\$projectDir/src/test/schema\") }"))
        assertTrue(names("core/src/test/schema/x.json", "jsonSchema2Pojo { source = files(\"\${projectDir}/src/test/schema\") }"))
        assertTrue(names("core/src/test/schema/x.json", "source = files('src/test/schema')"))
    }

    @Test
    fun `a directory copied by processResources names its files`() {
        assertTrue(names("core/src/main/templates/x.txt", "tasks.processResources { from(\"src/main/templates\") }"))
        assertTrue(names("core/src/main/templates/x.txt", "tasks.processResources { from(layout.projectDirectory.dir(\"templates\")) }"))
    }

    @Test
    fun `the file name, a path from the top level or from the root project names the file`() {
        assertTrue(names("core/src/test/data/x.json", "inputs.file(\"x.json\")"))
        assertTrue(names("core/src/test/data/x.json", "val f = rootProject.file(\"core/src/test/data\")", scriptDir = ""))
    }

    @Test
    fun `a task, set or project name alone does not name the files below the set`() {
        val script = """
            plugins { id("java") }
            group = "gg.aquatic"
            testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("5.11.0") } } }
            dependencies { implementation(project(":core")) }
            sourceSets["main"]
            val s = 'src'
        """.trimIndent()
        assertFalse(names("core/src/test/data/x.json", script))
        assertFalse(names("core/src/main/docs/notes.md", script))
    }

    @Test
    fun `a project name does not name the ABI dump of its module but a path or the file name does`() {
        val script = "dependencies { implementation(project(\":core\")) }\ninclude(\"core\")\nval m = 'core'"
        assertFalse(names("core/api/core.api", script, scriptDir = ""))
        assertFalse(names("lib/api/jvm/lib.api", "include(\"lib\")", scriptDir = ""))
        assertTrue(names("core/api/core.api", "val f = file(\"api/core.api\")"))
        assertTrue(names("core/api/core.api", "val f = rootProject.file(\"core/api\")", scriptDir = ""))
        assertTrue(names("core/api/core.api", "val f = \"core.api\"", scriptDir = ""))
        assertTrue(names("api/api/api.api", "from(\"api\")", scriptDir = "api"))
    }

    @Test
    fun `a literal of 100,000 characters is read without overflowing the stack`() {
        val plain = "a".repeat(100_000)
        val escaped = "\\\"".repeat(50_000)
        assertFalse(names("core/src/test/data/x.json", "val s = \"$plain\""))
        assertFalse(names("core/src/test/data/x.json", "val s = '$plain'"))
        assertFalse(names("core/src/test/data/x.json", "val s = \"$escaped\""))
        assertTrue(names("core/src/test/data/x.json", "val s = \"$plain\"\nfrom(\"src/test/data\")"))
    }

    @Test
    fun `the scripts above a file run from its directory to the top level`() {
        val scripts = ScriptNaming.scriptsAbove("core/src/test/x.json")
        assertContains(scripts, "core/src/test/build.gradle.kts")
        assertContains(scripts, "core/build.gradle")
        assertContains(scripts, "build.gradle.kts")
        assertFalse(scripts.any { it.startsWith("/") })
    }
}
