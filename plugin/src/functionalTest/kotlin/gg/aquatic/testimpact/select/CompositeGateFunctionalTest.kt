package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.fallback.FallbackFixture
import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A root build and an included build both have a `:test`. The selection gate of one build must not read the
 * selection mark of the other: a build whose select task did not run keeps its stale selection file unused.
 */
class CompositeGateFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private val included: Path get() = projectDir.resolve("incl")

    @Test
    fun `an included build whose select task is skipped runs every class`() {
        prepare()
        val first = run(configurationCache = true, "test")
        assertTrue(Files.exists(report(included, "app.CalcTest")), first.output)
        assertFalse(Files.exists(report(included, "app.OtherTest")), first.output)

        clearResults()
        Files.createFile(included.resolve(SKIP_SELECT))
        run(configurationCache = true, "test")

        assertTrue(Files.exists(report(included, "app.OtherTest")), "the included build must not apply a selection its select task did not mark")
    }

    @Test
    fun `an included build whose select task is skipped runs every class without the configuration cache`() {
        prepare()
        run(configurationCache = false, "test")

        clearResults()
        Files.createFile(included.resolve(SKIP_SELECT))
        run(configurationCache = false, "test")

        assertTrue(Files.exists(report(included, "app.OtherTest")))
    }

    @Test
    fun `a root build whose select task is skipped runs every class while the included build keeps its selection`() {
        prepare(changeIncluded = false)
        val first = run(configurationCache = true, "test")
        assertTrue(Files.exists(report(projectDir, "app.CalcTest")), first.output)
        assertFalse(Files.exists(report(projectDir, "app.OtherTest")), first.output)

        clearResults()
        Files.createFile(projectDir.resolve(SKIP_SELECT))
        val second = run(configurationCache = true, "test")

        assertTrue(Files.exists(report(projectDir, "app.OtherTest")), "the root build must not apply a selection its select task did not mark")
        assertEquals(TaskOutcome.SUCCESS, second.task(":incl:test")?.outcome, second.output)
        assertTrue(Files.exists(report(included, "app.CalcTest")), second.output)
        assertFalse(Files.exists(report(included, "app.OtherTest")), "the included build keeps the selection its own select task marked")
    }

    private fun prepare(changeRoot: Boolean = true, changeIncluded: Boolean = true) {
        ImpactFixture.singleModule(
            projectDir,
            extra = SKIP_SCRIPT + "tasks.test { dependsOn(gradle.includedBuild(\"incl\").task(\":test\")) }\n",
            settingsExtra = "includeBuild(\"incl\")\n",
        )
        ImpactFixture.singleModule(included, extra = SKIP_SCRIPT)
        ImpactFixture.file(included, "settings.gradle.kts", "rootProject.name = \"incl\"\n")
        GitFixture.init(projectDir)
        FallbackFixture.primeHistory(projectDir)
        FallbackFixture.primeHistory(included)
        if (changeRoot) ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        if (changeIncluded) ImpactFixture.file(included, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun clearResults() {
        for (root in listOf(projectDir, included)) root.resolve("build/test-results").takeIf(Files::exists)?.deleteRecursively()
    }

    private fun report(root: Path, className: String): Path = root.resolve("build/test-results/test/TEST-$className.xml")

    private fun run(configurationCache: Boolean, vararg args: String): BuildResult =
        GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments(
                args.toList() + listOf(
                    if (configurationCache) "--configuration-cache" else "--no-configuration-cache",
                    "--warning-mode=fail", "--no-watch-fs", "--stacktrace",
                ),
            )
            .forwardOutput()
            .build()

    private companion object {
        const val SKIP_SELECT = "skip-select"

        /** Skips the select task of a build that holds a `skip-select` file, the same gate effect as `-x`. */
        val SKIP_SCRIPT = """
            tasks.matching { it.name == "testImpactSelectTest" }.configureEach {
                val flag = layout.projectDirectory.file("$SKIP_SELECT").asFile
                onlyIf { !flag.exists() }
            }

        """.trimIndent() + "\n"
    }
}
