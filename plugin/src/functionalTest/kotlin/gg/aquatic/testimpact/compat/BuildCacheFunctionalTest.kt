package gg.aquatic.testimpact.compat

import gg.aquatic.testimpact.fallback.FallbackFixture
import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.isDirectory
import kotlin.io.path.relativeTo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuildCacheFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @TempDir
    lateinit var cacheDir: Path

    @TempDir
    lateinit var otherDir: Path

    @Test
    fun `a cached partial run is restored only for the same selection`() {
        prepare()

        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)

        val restored = cleanTest(projectDir)
        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertTrue(Files.exists(report(projectDir, "app.CalcTest")))
        assertFalse(Files.exists(report(projectDir, "app.OtherTest")))

        val script = Files.readString(projectDir.resolve(BUILD_SCRIPT))
        Files.writeString(projectDir.resolve(BUILD_SCRIPT), script + WIDER_SELECTION)
        val wider = cleanTest(projectDir)
        assertEquals(TaskOutcome.SUCCESS, wider.task(":test")?.outcome, wider.output)
        assertTrue(Files.exists(report(projectDir, "app.OtherTest")))

        Files.writeString(projectDir.resolve(BUILD_SCRIPT), script)
        val back = cleanTest(projectDir)
        assertEquals(TaskOutcome.FROM_CACHE, back.task(":test")?.outcome, back.output)
        assertFalse(Files.exists(report(projectDir, "app.OtherTest")))
    }

    @Test
    fun `a relocated checkout with the same change restores the cached run`() {
        prepare()
        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)

        copyTree(projectDir, otherDir)
        val relocated = cleanTest(otherDir)

        assertEquals(TaskOutcome.FROM_CACHE, relocated.task(":test")?.outcome, relocated.output)
        assertTrue(Files.exists(report(otherDir, "app.CalcTest")))
        assertFalse(Files.exists(report(otherDir, "app.OtherTest")))
    }

    @Test
    fun `a relocated checkout with another selection runs the tests`() {
        prepare()
        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)

        copyTree(projectDir, otherDir)
        Files.writeString(otherDir.resolve(BUILD_SCRIPT), Files.readString(otherDir.resolve(BUILD_SCRIPT)) + WIDER_SELECTION)
        val relocated = cleanTest(otherDir)

        assertEquals(TaskOutcome.SUCCESS, relocated.task(":test")?.outcome, relocated.output)
        assertTrue(Files.exists(report(otherDir, "app.OtherTest")))
    }

    @Test
    fun `a full run restored from the cache after clean writes the marker again`() {
        prepare(prime = false)

        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)
        assertTrue(Files.exists(marker(projectDir)))

        run(projectDir, "clean")
        assertFalse(Files.exists(marker(projectDir)))
        val restored = run(projectDir, "test")
        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertContains(restored.output, "Reusing configuration cache")
        assertTrue(Files.exists(marker(projectDir)), restored.output)
        assertTrue(Files.exists(report(projectDir, "app.OtherTest")))

        val next = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, next.task(":test")?.outcome, next.output)
        assertContains(next.output, "selected 1 of 2 test classes")
        assertFalse(Files.exists(report(projectDir, "app.OtherTest")))
    }

    @Test
    fun `a subset run restored from the cache leaves the marker alone`() {
        prepare()
        run(projectDir, "test")
        run(projectDir, "clean")
        val old = ageMarker(projectDir)

        val restored = run(projectDir, "test")

        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertEquals(old, Files.getLastModifiedTime(marker(projectDir)), restored.output)
    }

    @Test
    fun `a tests option run restored from the cache leaves the marker alone`() {
        prepare()
        run(projectDir, "test", "--tests", "app.CalcTest")
        run(projectDir, "clean")
        val old = ageMarker(projectDir)

        val restored = run(projectDir, "test", "--tests", "app.CalcTest")

        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertEquals(old, Files.getLastModifiedTime(marker(projectDir)), restored.output)
    }

    @Test
    fun `an up to date run leaves the marker alone`() {
        prepare()
        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)
        val old = ageMarker(projectDir)

        val repeat = run(projectDir, "test")

        assertEquals(TaskOutcome.UP_TO_DATE, repeat.task(":test")?.outcome, repeat.output)
        assertEquals(old, Files.getLastModifiedTime(marker(projectDir)), repeat.output)
    }

    @Test
    fun `a full run with ignored failures restored from the cache leaves no marker`() {
        prepare(prime = false, extra = "tasks.test { ignoreFailures = true }\n")
        ImpactFixture.file(projectDir, "src/test/java/app/CalcTest.java", ImpactFixture.test("CalcTest", "org.junit.jupiter.api.Assertions.fail(\"red\");"))

        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)

        run(projectDir, "clean")
        assertFalse(Files.exists(marker(projectDir)))
        val restored = run(projectDir, "test")

        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertFalse(Files.exists(marker(projectDir)), restored.output)
    }

    @Test
    fun `an included build gets only its own marker when both runs are restored from the cache`() {
        prepareComposite()
        val first = run(projectDir, "test")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)
        assertEquals(TaskOutcome.SUCCESS, first.task(":incl:test")?.outcome, first.output)

        run(projectDir, "clean")
        assertFalse(Files.exists(marker(projectDir)))
        assertFalse(Files.exists(marker(includedDir())))
        val restored = run(projectDir, "test")

        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":incl:test")?.outcome, restored.output)
        assertTrue(Files.exists(marker(projectDir)), restored.output)
        assertTrue(Files.exists(marker(includedDir())), restored.output)
    }

    @Test
    fun `an included build restored from the cache does not mark an up to date root build`() {
        prepareComposite()
        run(projectDir, "test")
        Files.delete(marker(projectDir))
        run(projectDir, "cleanIncluded")
        assertFalse(Files.exists(marker(includedDir())))

        val restored = run(projectDir, "test")

        assertEquals(TaskOutcome.UP_TO_DATE, restored.task(":test")?.outcome, restored.output)
        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":incl:test")?.outcome, restored.output)
        assertTrue(Files.exists(marker(includedDir())), restored.output)
        assertFalse(Files.exists(marker(projectDir)), restored.output)
    }

    private fun includedDir(): Path = projectDir.resolve("incl")

    private fun prepareComposite() {
        prepare(
            prime = false,
            extra = """
                tasks.test { dependsOn(gradle.includedBuild("incl").task(":test")) }
                tasks.register("cleanIncluded") { dependsOn(gradle.includedBuild("incl").task(":clean")) }
                tasks.clean { dependsOn(gradle.includedBuild("incl").task(":clean")) }
            """.trimIndent() + "\n",
            settingsExtra = "includeBuild(\"incl\")\n",
        )
        ImpactFixture.singleModule(includedDir())
        ImpactFixture.file(includedDir(), "settings.gradle.kts", "rootProject.name = \"incl\"\n")
        GitFixture.commitAll(projectDir, "included build")
    }

    private fun prepare(prime: Boolean = true, extra: String = "", settingsExtra: String = "") {
        val cache = cacheDir.toString().replace('\\', '/')
        ImpactFixture.singleModule(
            projectDir,
            extra = extra,
            settingsExtra = "buildCache { local { directory = file(\"$cache\") } }\n$settingsExtra",
        )
        GitFixture.init(projectDir)
        if (prime) FallbackFixture.primeHistory(projectDir)
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
    }

    private fun marker(root: Path): Path = root.resolve("build/testimpact/history/test.properties")

    /** Makes sure a marker exists and sets its time far back, so a rewrite shows. */
    private fun ageMarker(root: Path): FileTime {
        if (!Files.exists(marker(root))) FallbackFixture.primeHistory(root)
        val old = FileTime.from(Instant.parse("2001-01-01T00:00:00Z"))
        Files.setLastModifiedTime(marker(root), old)
        return Files.getLastModifiedTime(marker(root))
    }

    /** `clean` removes the history marker, so it is written again before the test run. */
    private fun cleanTest(dir: Path): BuildResult {
        run(dir, "clean")
        FallbackFixture.primeHistory(dir)
        return run(dir, "test")
    }

    private fun copyTree(from: Path, to: Path) {
        Files.walk(from).use { paths ->
            paths.filter { it.relativeTo(from).firstOrNull()?.toString() !in BUILD_STATE }.forEach { source ->
                val target = to.resolve(source.relativeTo(from).toString())
                if (source.isDirectory()) target.createDirectories() else source.copyTo(target, overwrite = true)
            }
        }
    }

    private fun report(root: Path, className: String): Path = root.resolve("build/test-results/test/TEST-$className.xml")

    private fun run(dir: Path, vararg args: String): BuildResult =
        GradleRunner.create()
            .withProjectDir(dir.toFile())
            .withPluginClasspath()
            .withArguments(args.toList() + listOf("--build-cache", "--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace"))
            .forwardOutput()
            .build()

    private companion object {
        val BUILD_STATE = setOf("build", ".gradle", ".kotlin")

        const val BUILD_SCRIPT = "build.gradle.kts"
        const val WIDER_SELECTION = "\ntestImpact { alwaysRun.add(\"*OtherTest\") }\n"
    }
}
