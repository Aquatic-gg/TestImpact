package gg.aquatic.testimpact.select

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A `compileOnly` project dependency is not on the test runtime classpath, yet its constants are copied into the
 * classes that use them. The selection must still see the library classes and reach the users.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompileOnlySelectionFunctionalTest {

    private val projectDir: Path = Files.createTempDirectory("compile-only-fixture")

    @BeforeAll
    fun writeFixture() {
        file("settings.gradle.kts", "rootProject.name = \"fixture\"\ndependencyResolutionManagement { repositories { mavenCentral() } }\ninclude(\"lib\", \"user\")\n")
        file("build.gradle.kts", "plugins {\n    id(\"gg.aquatic.testimpact\")\n    id(\"${MultiModuleFixture.PROBE_ID}\") apply false\n}\n")
        file("lib/build.gradle.kts", "plugins { `java-library` }\n")
        file("lib/src/main/java/lib/Limit.java", "package lib;\n\npublic final class Limit {\n    public static final int MAX = 3;\n}\n")
        file(
            "user/build.gradle.kts",
            """
            plugins { `java-library` }
            apply(plugin = "${MultiModuleFixture.PROBE_ID}")
            dependencies { compileOnly(project(":lib")) }
            testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("5.14.4") } } }
            """.trimIndent() + "\n",
        )
        file("user/src/main/java/user/Capped.java", "package user;\n\nimport lib.Limit;\n\npublic class Capped {\n    public int cap() { return Limit.MAX; }\n}\n")
        file(
            "user/src/test/java/user/CappedTest.java",
            "package user;\n\nimport org.junit.jupiter.api.Test;\n\nclass CappedTest {\n    @Test\n    void caps() {\n        new Capped().cap();\n    }\n}\n",
        )
    }

    @AfterAll
    fun cleanUp() {
        projectDir.toFile().deleteRecursively()
    }

    private fun run(): String {
        val result = MultiModuleFixture.runner(projectDir)
            .withArguments(
                "selectionProbe", "-PimpactSeeds=lib.Limit", "--configuration-cache", "--warning-mode=fail",
                "--no-watch-fs", "--stacktrace",
            )
            .forwardOutput()
            .build()
        return result.output
    }

    private fun probe(): List<String> {
        val file = projectDir.resolve("user/build/impact-probe").resolve(SelectionProbeTask.fileName(":user:test"))
        return Files.readAllLines(file).filter(String::isNotBlank)
    }

    @Test
    fun `a changed constant of a compileOnly project reaches its users and survives the configuration cache`() {
        run()
        val lines = probe()
        assertTrue(lines.first().startsWith("known"), lines.toString())
        val picked = lines.drop(1).map { it.split(' ') }
        assertEquals(listOf("user.CappedTest"), picked.map { it[1] }, lines.toString())
        assertTrue(picked.single()[5].contains(":CONSTANT"), lines.toString())

        val second = run()
        assertTrue("Reusing configuration cache" in second, second)
        assertEquals(listOf("user.CappedTest"), probe().drop(1).map { it.split(' ')[1] })
    }

    private fun file(relative: String, content: String) {
        val target = projectDir.resolve(relative)
        Files.createDirectories(target.parent)
        Files.writeString(target, content)
    }
}
