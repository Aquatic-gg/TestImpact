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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/**
 * A coordinate-only change of a module build script runs the tasks the module reaches in full and leaves the others to
 * the selection; every other change of a script keeps the full run. Each scenario starts after a real green full run,
 * which records the fingerprints the judgement compares against.
 */
class ModuleScriptReachFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    /** The declaration of `:b` and its edit; the leaf edit resolves to the same jars as before, the gson bump does not. */
    private var oldDeclaration = "implementation(\"org.opentest4j:opentest4j:1.3.0\")"
    private var newDeclaration = "api(\"org.opentest4j:opentest4j:1.3.0\")"

    /**
     * `:b` declares the library. With [classpathShape] `:a` borrows the runtime classpath of `:b` without a project
     * dependency and `:c` is alone; otherwise `:c` depends on `:b` and `:a` is alone.
     */
    private fun fixture(classpathShape: Boolean = false, broad: Boolean = false, projectProperties: Boolean = false) {
        if (classpathShape) {
            oldDeclaration = "implementation(\"com.google.code.gson:gson:2.10.1\")"
            newDeclaration = "implementation(\"com.google.code.gson:gson:2.11.0\")"
        }
        ImpactFixture.file(
            projectDir, "settings.gradle.kts",
            "rootProject.name = \"fixture\"\n" +
                "dependencyResolutionManagement { repositories { mavenCentral() } }\n" +
                "include(\"a\", \"b\", \"c\")\n",
        )
        ImpactFixture.file(projectDir, ".gitignore", "build/\n.gradle/\n.kotlin/\n")
        ImpactFixture.file(projectDir, "build.gradle.kts", "plugins {\n    id(\"gg.aquatic.testimpact\") apply false\n}\n")
        val borrowed = "evaluationDependsOn(\":b\")\ntasks.test { classpath += project(\":b\").configurations[\"runtimeClasspath\"] }"
        module("a", extra = if (classpathShape) borrowed else "", broad = broad)
        module("b", deps = oldDeclaration, broad = broad)
        module("c", deps = if (classpathShape) "" else "implementation(project(\":b\"))", broad = broad)
        if (projectProperties) ImpactFixture.file(projectDir, "gradle.properties", "fixture.flag=1\n")
        GitFixture.init(projectDir)
        val first = run("test", "--continue")
        for (task in listOf(":a:test", ":b:test", ":c:test")) assertContains(consoleLine(first, task), "full: first-run")
    }

    private fun module(name: String, deps: String = "", extra: String = "", broad: Boolean = false) {
        val settings = if (broad) "testImpact { broadRules.add(\"build-logic\") }\n" else ""
        val block = if (deps.isEmpty()) "" else "dependencies {\n    $deps\n}\n"
        ImpactFixture.file(
            projectDir, "$name/build.gradle.kts",
            "plugins {\n    `java-library`\n    id(\"gg.aquatic.testimpact\")\n}\n\n" +
                "testing { suites { named<JvmTestSuite>(\"test\") { useJUnitJupiter(\"${ImpactFixture.JUPITER}\") } } }\n\n" +
                "$settings$block$extra\n",
        )
        val type = name.uppercase()
        ImpactFixture.file(projectDir, "$name/src/main/java/$name/Lib.java", "package $name;\n\npublic class Lib {\n    public int v() { return 1; }\n}\n")
        ImpactFixture.file(
            projectDir, "$name/src/test/java/$name/${type}Test.java",
            "package $name;\n\nimport org.junit.jupiter.api.Test;\n\nclass ${type}Test {\n    @Test\n    void runs() { new Lib().v(); }\n}\n",
        )
    }

    private fun run(vararg args: String, configurationCache: Boolean = true): BuildResult {
        val flags = listOf(if (configurationCache) "--configuration-cache" else "--no-configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace")
        return GradleRunner.create().withProjectDir(projectDir.toFile()).withPluginClasspath()
            .withArguments(args.toList() + flags).forwardOutput().build()
    }

    private fun consoleLine(result: BuildResult, task: String): String {
        val line = result.output.lines().firstOrNull { it.startsWith("TestImpact $task:") }
        return assertNotNull(line, "no console line for $task: ${result.output}")
    }

    private fun assertRunsInFull(result: BuildResult, task: String, detail: String? = null) {
        val line = consoleLine(result, task)
        assertContains(line, "full: build-logic")
        if (detail != null) assertContains(line, detail)
    }

    private fun assertLeftToSelection(result: BuildResult, task: String) {
        val line = consoleLine(result, task)
        assertFalse("full:" in line, line)
        assertContains(line, "selected 0 of 1 test classes")
    }

    private fun bumpDependency() {
        val script = projectDir.resolve("b/build.gradle.kts")
        Files.writeString(script, Files.readString(script).replace(oldDeclaration, newDeclaration))
    }

    private fun append(relative: String, text: String) {
        val file = projectDir.resolve(relative)
        Files.writeString(file, Files.readString(file) + text)
    }

    @Test
    fun `a coordinate change in a leaf module runs the tasks that reach it and leaves the others`() {
        fixture()
        bumpDependency()

        val result = run("test", "--continue")

        assertRunsInFull(result, ":b:test", "reaches this task (the task belongs to the module)")
        assertRunsInFull(result, ":c:test", "reaches this task (its test runtime classpath resolves :b)")
        assertLeftToSelection(result, ":a:test")
    }

    @Test
    fun `a module that borrows the runtime classpath of another project runs in full for its coordinate change`() {
        fixture(classpathShape = true)
        bumpDependency()

        val result = run("test", "--continue")

        assertRunsInFull(result, ":b:test")
        assertRunsInFull(result, ":a:test", "classpath")
        assertLeftToSelection(result, ":c:test")
    }

    @Test
    fun `a project dependency added to a module whose runtime classpath another task borrows runs that task in full`() {
        fixture(classpathShape = true)
        val script = projectDir.resolve("b/build.gradle.kts")
        Files.writeString(script, Files.readString(script).replace(oldDeclaration, "$oldDeclaration\n    implementation(project(\":c\"))"))

        val result = run("test", "--continue")

        assertRunsInFull(result, ":b:test")
        assertRunsInFull(result, ":a:test", "classpath")
        assertLeftToSelection(result, ":c:test")
    }

    @Test
    fun `the configuration cache selects what the storing run selected`() {
        fixture()
        bumpDependency()

        val stored = run("test", "--continue")
        val reused = run("test", "--continue")

        assertContains(reused.output, "Reusing configuration cache")
        for (task in listOf(":a:test", ":b:test", ":c:test")) assertEquals(consoleLine(stored, task), consoleLine(reused, task))
        assertRunsInFull(reused, ":b:test")
        assertLeftToSelection(reused, ":a:test")
    }

    @Test
    fun `without the configuration cache the same tasks are selected and the task graph walk raises no warning`() {
        fixture()
        bumpDependency()

        val result = run("test", "--continue", configurationCache = false)

        assertRunsInFull(result, ":b:test")
        assertRunsInFull(result, ":c:test")
        assertLeftToSelection(result, ":a:test")
        assertFalse("deprecat" in result.output.lowercase(), result.output)
    }

    @Test
    fun `isolated projects cannot show the layout and run every task in full`() {
        fixture()
        bumpDependency()

        val result = run("test", "--continue", "-Dorg.gradle.unsafe.isolated-projects=true")

        for (task in listOf(":a:test", ":b:test", ":c:test")) assertRunsInFull(result, task)
    }

    @Test
    fun `a change of the root build script runs every task in full`() {
        fixture()
        append("build.gradle.kts", "\n// edited\n")

        val result = run("test", "--continue")

        for (task in listOf(":a:test", ":b:test", ":c:test")) assertRunsInFull(result, task)
    }

    @Test
    fun `a change of gradle properties runs every task in full`() {
        fixture(projectProperties = true)
        ImpactFixture.file(projectDir, "gradle.properties", "fixture.flag=2\n")

        val result = run("test", "--continue")

        for (task in listOf(":a:test", ":b:test", ":c:test")) assertRunsInFull(result, task)
    }

    @Test
    fun `a change of a module gradle properties runs every task in full`() {
        fixture()
        ImpactFixture.file(projectDir, "b/gradle.properties", "fixture.flag=2\n")

        val result = run("test", "--continue")

        for (task in listOf(":a:test", ":b:test", ":c:test")) assertRunsInFull(result, task)
    }

    @Test
    fun `broadRules build-logic restores the full run for a coordinate change`() {
        fixture(broad = true)
        bumpDependency()

        val result = run("test", "--continue")

        for (task in listOf(":a:test", ":b:test", ":c:test")) assertRunsInFull(result, task)
    }

    @Test
    fun `a change that is not only a coordinate runs every task in full`() {
        fixture()
        append("b/build.gradle.kts", "\ntasks.test { systemProperty(\"edited\", \"1\") }\n")

        val result = run("test", "--continue")

        for (task in listOf(":a:test", ":b:test", ":c:test")) assertRunsInFull(result, task)
    }
}
