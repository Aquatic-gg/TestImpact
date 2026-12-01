package gg.aquatic.testimpact.select

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        file("settings.gradle.kts", "rootProject.name = \"fixture\"\ndependencyResolutionManagement { repositories { mavenCentral() } }\ninclude(\"lib\", \"shared\", \"user\")\n")
        file("build.gradle.kts", "plugins {\n    id(\"gg.aquatic.testimpact\")\n    id(\"${MultiModuleFixture.PROBE_ID}\") apply false\n}\n")
        file("shared/build.gradle.kts", "plugins { `java-library` }\n")
        file("shared/src/main/java/shared/Util.java", "package shared;\n\npublic final class Util {\n    public static int twice(int x) { return x * 2; }\n}\n")
        file("lib/build.gradle.kts", "plugins { `java-library` }\n")
        file("lib/src/main/java/lib/Limit.java", "package lib;\n\npublic final class Limit {\n    public static final int MAX = 3;\n}\n")
        file(
            "user/build.gradle.kts",
            """
            plugins { `java-library` }
            apply(plugin = "${MultiModuleFixture.PROBE_ID}")
            dependencies {
                compileOnly(project(":lib"))
                implementation(project(":shared"))
                compileOnly(project(":shared"))
            }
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

    private fun run(configurationCache: Boolean = true, vararg extra: String): String {
        val result = MultiModuleFixture.runner(projectDir)
            .withArguments(
                "selectionProbe", "-PimpactSeeds=lib.Limit",
                if (configurationCache) "--configuration-cache" else "--no-configuration-cache",
                "--warning-mode=fail", "--no-watch-fs", "--stacktrace", *extra,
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

    private fun roots(): List<String> {
        val file = projectDir.resolve("user/build/impact-probe").resolve(SelectionProbeTask.rootsFileName(":user:test"))
        return Files.readAllLines(file).filter(String::isNotBlank).map { it.replace('\\', '/') }
    }

    @Test
    fun `without the configuration cache the compileOnly project is found and a project on both paths is scanned once`() {
        run(configurationCache = false)
        val lines = probe()
        assertEquals(listOf("user.CappedTest"), lines.drop(1).map { it.split(' ')[1] }, lines.toString())

        val roots = roots()
        assertEquals(1, roots.count { it.contains("/lib/build/classes/") }, roots.toString())
        assertEquals(1, roots.count { it.contains("/shared/build/") }, roots.toString())
        assertTrue(roots.single { it.contains("/shared/build/") }.endsWith(".jar"), roots.toString())
    }

    @Test
    fun `with isolated projects the compileOnly project is found and the plugin reports no problem`() {
        val output = run(true, "-Dorg.gradle.unsafe.isolated-projects=true")
        assertFalse("gg.aquatic.testimpact" in output, output)

        val lines = probe()
        assertTrue(lines.first().startsWith("known"), lines.toString())
        val picked = lines.drop(1).map { it.split(' ') }
        assertEquals(listOf("user.CappedTest"), picked.map { it[1] }, lines.toString())
        assertTrue(picked.single()[5].contains(":CONSTANT"), lines.toString())
    }

    private fun file(relative: String, content: String) {
        val target = projectDir.resolve(relative)
        Files.createDirectories(target.parent)
        Files.writeString(target, content)
    }
}
