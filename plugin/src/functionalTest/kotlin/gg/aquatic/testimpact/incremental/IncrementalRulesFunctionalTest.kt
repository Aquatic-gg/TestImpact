package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.fallback.FallbackFixture
import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The snapshot never hides what a run without the setting would have run: a full-run rule, a changed base, toolchain or
 * filter, a file back at its base content, or a missing snapshot gives the git-base selection, and a file edited while
 * the build ran is not recorded as verified.
 */
class IncrementalRulesFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private fun run(vararg args: String) = IncrementalFixture.run(projectDir, *args)

    private fun ran() = IncrementalFixture.ran(projectDir)

    private fun snapshot() = IncrementalFixture.snapshot(projectDir)

    private fun assertMoved(before: ByteArray) {
        val now = assertNotNull(snapshot(), "a green run writes the snapshot")
        assertFalse(before.contentEquals(now), "the green run must move the snapshot")
    }

    @Test
    fun `a changed build script runs everything as without the setting and the green run is recorded`() {
        IncrementalFixture.project(projectDir)
        val recorded = IncrementalFixture.primed(projectDir)
        val script = projectDir.resolve("build.gradle.kts")
        Files.writeString(script, Files.readString(script) + "\n// edited\n")

        val result = run("test")

        assertContains(result.output, "full: build-logic")
        assertEquals(IncrementalFixture.all, ran())
        assertMoved(recorded)
    }

    @Test
    fun `a history marker of another launcher runs everything`() {
        IncrementalFixture.project(projectDir)
        IncrementalFixture.primed(projectDir)
        FallbackFixture.primeHistory(projectDir, toolchain = "other-jdk")

        val result = run("test")

        assertContains(result.output, "full: toolchain-change")
        assertEquals(IncrementalFixture.all, ran())
    }

    @Test
    fun `clean removes the snapshot, the next run is the first run and records a new one`() {
        IncrementalFixture.project(projectDir)
        IncrementalFixture.primed(projectDir)
        FallbackFixture.build(projectDir, "clean")
        assertNull(snapshot())

        val result = run("test")

        assertContains(result.output, "full: first-run")
        assertEquals(IncrementalFixture.all, ran())
        assertNotNull(snapshot())
    }

    @Test
    fun `a changed base ref is a different base and the snapshot is not used`() {
        IncrementalFixture.project(projectDir)
        val base = GitFixture.git(projectDir, "rev-parse", "HEAD").trim()
        val recorded = IncrementalFixture.primed(projectDir)
        GitFixture.commitAll(projectDir, "calc")
        IncrementalFixture.other(projectDir, "other2")

        val result = run("test", "-PtestImpact.baseRef=$base")

        assertContains(result.output, "snapshot ${IncrementalFixture.id(recorded)} not used (base)")
        assertContains(result.output, "selected 2 of 3 test classes")
        assertEquals(setOf("app.CalcTest", "app.OtherTest"), ran())
    }

    @Test
    fun `a missing or damaged snapshot runs as without the setting`() {
        IncrementalFixture.project(projectDir)
        IncrementalFixture.primed(projectDir)
        IncrementalFixture.other(projectDir, "other2")
        Files.delete(IncrementalFixture.snapshotPath(projectDir))

        val missing = run("test")

        assertContains(missing.output, "incremental: no snapshot, measured from the git base")
        assertEquals(setOf("app.CalcTest", "app.OtherTest"), ran())
        assertNotNull(snapshot())

        Files.writeString(IncrementalFixture.snapshotPath(projectDir), "testimpact-incremental 1\nplugin=\u0000broken")
        ImpactFixture.file(projectDir, "src/main/java/app/Third.java", "package app;\n\npublic class Third {\n    public int value() { return 4; }\n}\n")

        val damaged = run("test")

        assertContains(damaged.output, "incremental: no snapshot, measured from the git base")
        assertEquals(IncrementalFixture.all, ran())
    }

    @Test
    fun `a file back at its base content makes the snapshot unusable`() {
        IncrementalFixture.project(projectDir)
        val recorded = IncrementalFixture.primed(projectDir)
        IncrementalFixture.calc(projectDir, 1)
        IncrementalFixture.other(projectDir, "other2")

        val result = run("test")

        assertContains(result.output, "snapshot ${IncrementalFixture.id(recorded)} not used (left-diff)")
        assertEquals(setOf("app.OtherTest"), ran())
    }

    @Test
    fun `a changed test filter makes the snapshot unusable`() {
        val filter = """
            tasks.withType<Test>().configureEach {
                useJUnitPlatform { if (providers.gradleProperty("slow").isPresent) excludeTags("slow") }
            }
        """.trimIndent() + "\n"
        IncrementalFixture.project(projectDir, extra = filter)
        val recorded = IncrementalFixture.primed(projectDir)
        IncrementalFixture.other(projectDir, "other2")

        val result = run("test", "-Pslow")

        assertContains(result.output, "snapshot ${IncrementalFixture.id(recorded)} not used (filter)")
        assertEquals(setOf("app.CalcTest", "app.OtherTest"), ran())
    }

    @Test
    fun `a source edited between compile and selection is selected again at the next run`() {
        val race = """
            if (providers.gradleProperty("raceEdit").isPresent) {
                val other = layout.projectDirectory.file("src/main/java/app/Other.java").asFile
                val edit = tasks.register("editAfterCompile") {
                    mustRunAfter(tasks.named("compileJava"))
                    doLast { other.writeText("package app;\n\npublic class Other {\n    public String name() { return \"other2\"; }\n}\n") }
                }
                tasks.matching { it.name == "testImpactSelectTest" }.configureEach { dependsOn(edit) }
            }
        """.trimIndent() + "\n"
        IncrementalFixture.project(projectDir, extra = race)
        IncrementalFixture.primed(projectDir)

        val raced = run("test", "-PraceEdit")
        assertEquals(setOf("app.OtherTest"), ran())
        val recorded = checkNotNull(snapshot())

        val next = run("test")

        assertContains(next.output, "compared with snapshot ${IncrementalFixture.id(recorded)}")
        assertContains(next.output, "1 of 2 changed files differ")
        assertEquals(setOf("app.OtherTest"), ran(), raced.output)
    }

    @Test
    fun `a source edited while the tests run is not recorded as verified`() {
        val during = """
            tasks.withType<Test>().configureEach {
                if (providers.gradleProperty("editDuring").isPresent) {
                    val other = layout.projectDirectory.file("src/main/java/app/Other.java").asFile
                    doFirst { other.writeText("package app;\n\npublic class Other {\n    public String name() { return \"other3\"; }\n}\n") }
                }
            }
        """.trimIndent() + "\n"
        IncrementalFixture.project(projectDir, extra = during)
        val recorded = IncrementalFixture.primed(projectDir)
        IncrementalFixture.other(projectDir, "other2")

        run("test", "-PeditDuring")
        assertContentEquals(recorded, snapshot(), "the edit during the run must keep the old snapshot")

        val next = run("test")

        assertContains(next.output, "compared with snapshot ${IncrementalFixture.id(recorded)}")
        assertEquals(setOf("app.OtherTest"), ran())
    }
}
