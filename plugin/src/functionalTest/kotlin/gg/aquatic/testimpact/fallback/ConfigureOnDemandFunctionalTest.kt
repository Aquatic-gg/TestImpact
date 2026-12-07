package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/**
 * Under configure-on-demand a project that Gradle never configures records no plugins. A path in its build directory
 * could then be taken for an unowned one, so a convention plugin change must run the tasks in full, without configuring it.
 */
class ConfigureOnDemandFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private val script = "build-logic/src/main/groovy/conv.gradle"

    /** `:a` reads a path inside `:lib`, which applies `conv` like `:b` does; `:c` is unrelated. */
    private fun fixture() {
        ImpactFixture.file(
            projectDir, "settings.gradle.kts",
            "pluginManagement { includeBuild(\"build-logic\") }\nrootProject.name = \"fixture\"\ninclude(\"a\", \"b\", \"c\", \"lib\")\n",
        )
        ImpactFixture.file(projectDir, ".gitignore", ".gradle/\nbuild/\n")
        ImpactFixture.file(projectDir, "build.gradle.kts", "plugins { id(\"gg.aquatic.testimpact\") apply false }\n")
        ImpactFixture.file(projectDir, "build-logic/settings.gradle", "rootProject.name = 'build-logic'\n")
        ImpactFixture.file(projectDir, "build-logic/build.gradle", "plugins { id 'groovy-gradle-plugin' }\n")
        ImpactFixture.file(projectDir, script, "tasks.withType(Test).configureEach { systemProperty 'conv.flag', 'on' }\n")
        module("a", "", "tasks.test { systemProperty(\"lib.out\", file(\"../lib/build/out\").absolutePath) }")
        module("b", "id(\"conv\")")
        module("c", "")
        module("lib", "id(\"conv\")", "println(\"configured lib\")")
        GitFixture.init(projectDir)
        listOf("a", "b", "c", "lib").forEach { FallbackFixture.primeHistory(projectDir, it) }
        Files.writeString(projectDir.resolve(script), Files.readString(projectDir.resolve(script)).replace("'on'", "'enabled'"))
    }

    private fun module(name: String, plugins: String, extra: String = "") {
        ImpactFixture.file(
            projectDir, "$name/build.gradle.kts",
            "plugins {\n    `java-library`\n    $plugins\n    id(\"gg.aquatic.testimpact\")\n}\n\n" +
                "repositories { mavenCentral() }\n\n" +
                "testing { suites { named<JvmTestSuite>(\"test\") { useJUnitJupiter(\"${ImpactFixture.JUPITER}\") } } }\n\n$extra\n",
        )
        val type = name.replaceFirstChar { it.uppercase() }
        ImpactFixture.file(projectDir, "$name/src/main/java/$name/Lib.java", "package $name;\n\npublic class Lib {\n    public int v() { return 1; }\n}\n")
        ImpactFixture.file(
            projectDir, "$name/src/test/java/$name/${type}Test.java",
            "package $name;\n\nimport org.junit.jupiter.api.Test;\n\nclass ${type}Test {\n    @Test\n    void runs() { new Lib().v(); }\n}\n",
        )
    }

    private fun run(vararg args: String): BuildResult =
        GradleRunner.create().withProjectDir(projectDir.toFile()).withPluginClasspath()
            .withArguments(args.toList() + listOf("--warning-mode=fail", "--no-watch-fs", "--stacktrace", "--continue"))
            .forwardOutput().build()

    private fun consoleLine(result: BuildResult, task: String): String =
        assertNotNull(result.output.lines().firstOrNull { it.startsWith("TestImpact $task:") }, "no console line for $task: ${result.output}")

    private fun assertFull(result: BuildResult, task: String) = assertContains(consoleLine(result, task), "full: build-logic")

    @Test
    fun `a project that configure-on-demand never configures does not narrow the plugin change`() {
        fixture()

        val result = run(":a:test", ":b:test", "-Dorg.gradle.configureondemand=true")

        assertFalse("configured lib" in result.output, result.output)
        assertFull(result, ":a:test")
        assertFull(result, ":b:test")
    }

    @Test
    fun `the same build without configure-on-demand runs the same tasks in full`() {
        fixture()

        val result = run(":a:test", ":b:test", "-Dorg.gradle.configureondemand=false")

        assertContains(result.output, "configured lib")
        assertFull(result, ":a:test")
        assertFull(result, ":b:test")
    }

    @Test
    fun `configure-on-demand with every project configured still narrows`() {
        fixture()

        val result = run("test", "-Dorg.gradle.configureondemand=true")

        assertFull(result, ":b:test")
        assertFull(result, ":lib:test")
        assertContains(consoleLine(result, ":c:test"), "selected 0 of 1 test classes")
    }
}
