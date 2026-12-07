package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmokeReachFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @Test
    fun `an unconfigured build answers run without reading git`() {
        ImpactFixture.singleModule(projectDir)

        val result = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertContains(result.output, "TestImpact smoke: run (not-configured)")
        val report = SmokeReachFixture.json(projectDir)
        assertEquals(1, report["schemaVersion"])
        assertEquals(false, report["configured"])
        assertEquals("run", report["decision"])
        assertEquals("not-configured", report["reason"])
    }

    @Test
    fun `a change of a test class only is skipped and a change of a loaded class runs`() {
        SmokeReachFixture.configuredModule(projectDir)
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "src/test/java/app/CalcTest.java", ImpactFixture.test("CalcTest", "new Calc().add(2, 3);"))

        val skipped = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertContains(skipped.output, "TestImpact smoke: skip (unreached)")
        val report = SmokeReachFixture.json(projectDir)
        assertEquals(true, report["configured"])
        assertEquals("skip", report["decision"])
        assertEquals("unreached", report["reason"])

        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        val ran = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertContains(ran.output, "TestImpact smoke: run (reached)")
        val reached = SmokeReachFixture.json(projectDir)
        assertEquals("run", reached["decision"])
        @Suppress("UNCHECKED_CAST")
        val changes = reached["changes"] as Map<String, Any?>
        assertContains(changes["files"] as List<*>, "src/main/java/app/Calc.java")
    }

    @Test
    fun `a build script change runs and the report names repository relative paths with a slash`() {
        SmokeReachFixture.configuredModule(projectDir)
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "src/main/java/app/nested/Added.java", "package app.nested;\n\npublic class Added {\n}\n")
        val script = projectDir.resolve("build.gradle.kts")
        Files.writeString(script, Files.readString(script) + "\n// changed\n")

        SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        val text = Files.readString(SmokeReachFixture.reportPath(projectDir))
        assertFalse(text.contains('\\'), text)
        assertFalse(text.contains(projectDir.toString().replace('\\', '/')), text)
        assertEquals("build-input", SmokeReachFixture.json(projectDir)["reason"])
    }

    @Test
    fun `modules and an included build report on their own and parallel projects write one report each`() {
        ImpactFixture.multiModule(projectDir)
        for (module in listOf("c", "k")) {
            val script = projectDir.resolve("$module/build.gradle.kts")
            Files.writeString(script, Files.readString(script) + "\n" + SmokeReachFixture.CONFIGURED + "\n")
        }
        ImpactFixture.file(projectDir, "settings.gradle.kts", Files.readString(projectDir.resolve("settings.gradle.kts")) + "includeBuild(\"conventions\")\n")
        ImpactFixture.file(projectDir, "conventions/settings.gradle.kts", "rootProject.name = \"conventions\"\n")
        ImpactFixture.file(projectDir, "conventions/src/main/java/conv/Conv.java", "package conv;\n\npublic class Conv {\n    int value = 1;\n}\n")
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, UTIL, "package b;\n\npublic class Util {\n    public int twice(int v) { return v * 3; }\n}\n")

        SmokeReachFixture.run(projectDir, null, ":c:testImpactSmokeReach", ":k:testImpactSmokeReach", ":a:testImpactSmokeReach", "--parallel")

        assertEquals("outside-graph", SmokeReachFixture.json(projectDir, "c")["reason"])
        assertEquals("outside-graph", SmokeReachFixture.json(projectDir, "k")["reason"])
        assertEquals("not-configured", SmokeReachFixture.json(projectDir, "a")["reason"])

        GitFixture.git(projectDir, "checkout", "--", UTIL)
        ImpactFixture.file(projectDir, "c/src/test/java/c/CoreUserTest.java", "package c;\n\nclass CoreUserTest {\n}\n")
        ImpactFixture.file(projectDir, "k/src/test/kotlin/k/CallerTest.kt", "package k\n\nclass CallerTest\n")

        SmokeReachFixture.run(projectDir, null, ":c:testImpactSmokeReach", ":k:testImpactSmokeReach", "--parallel")

        assertEquals("skip", SmokeReachFixture.json(projectDir, "c")["decision"])
        assertEquals("skip", SmokeReachFixture.json(projectDir, "k")["decision"])

        ImpactFixture.file(projectDir, "a/src/main/java/a/Core.java", ImpactFixture.core(2))
        SmokeReachFixture.run(projectDir, null, ":c:testImpactSmokeReach", ":k:testImpactSmokeReach", "--parallel")
        assertEquals("run", SmokeReachFixture.json(projectDir, "c")["decision"])
        assertEquals("run", SmokeReachFixture.json(projectDir, "k")["decision"])

        ImpactFixture.file(projectDir, "a/src/main/java/a/Core.java", ImpactFixture.core(1))
        ImpactFixture.file(projectDir, "conventions/src/main/java/conv/Conv.java", "package conv;\n\npublic class Conv {\n    int value = 2;\n}\n")
        SmokeReachFixture.run(projectDir, null, ":c:testImpactSmokeReach")
        val included = SmokeReachFixture.json(projectDir, "c")
        assertEquals("run", included["decision"])
        assertTrue(included["reason"] == "build-input" || included["reason"] == "outside-graph", included.toString())
    }

    @Test
    fun `a plugin jar with a nested implementation jar skips a test change and an unreached nested class and runs a reached one`() {
        SmokeReachFixture.nestedModule(projectDir)
        GitFixture.init(projectDir)

        ImpactFixture.file(projectDir, "src/test/java/app/CalcTest.java", ImpactFixture.test("CalcTest", "new Calc().add(2, 3);"))
        val testOnly = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")
        assertContains(testOnly.output, "TestImpact smoke: skip (unreached)")

        GitFixture.git(projectDir, "checkout", "--", "src/test/java/app/CalcTest.java")
        ImpactFixture.file(projectDir, "src/main/java/app/Other.java", "package app;\n\npublic class Other {\n    public String name() { return \"other2\"; }\n}\n")
        val unreached = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")
        assertContains(unreached.output, "TestImpact smoke: skip (unreached)")
        assertEquals("skip", SmokeReachFixture.json(projectDir)["decision"])

        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        val reached = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")
        assertContains(reached.output, "TestImpact smoke: run (reached)")
        assertEquals("reached", SmokeReachFixture.json(projectDir)["reason"])
    }

    @Test
    fun `an entry point that is no smoke root leaves the loader a veto, so a nested change runs`() {
        SmokeReachFixture.nestedModule(projectDir, entrypoint = "Entry")
        ImpactFixture.file(projectDir, "src/main/java/Entry.java", "public class Entry {\n}\n")
        GitFixture.init(projectDir)

        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        val result = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertContains(result.output, "TestImpact smoke: run (dynamic-loading)")
        assertEquals("dynamic-loading", SmokeReachFixture.json(projectDir)["reason"])
    }

    @Test
    fun `the configuration cache is reused and answers the same for a nested implementation jar`() {
        SmokeReachFixture.nestedModule(projectDir)
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "src/main/java/app/Other.java", "package app;\n\npublic class Other {\n    public String name() { return \"other2\"; }\n}\n")

        val first = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")
        val second = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertContains(first.output, "TestImpact smoke: skip (unreached)")
        assertContains(second.output, "Reusing configuration cache")
        assertContains(second.output, "TestImpact smoke: skip (unreached)")
        assertEquals("unreached", SmokeReachFixture.json(projectDir)["reason"])
    }

    @Test
    fun `an API dump the smoke project script names runs as an unknown file`() {
        SmokeReachFixture.configuredModule(projectDir)
        val script = projectDir.resolve("build.gradle.kts")
        Files.writeString(script, Files.readString(script) + "\nval dump = \"api/core.api\"\n")
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "api/core.api", "public final class app/Calc {\n}\n")

        val result = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertContains(result.output, "TestImpact smoke: run (unknown-file)")
        val detail = SmokeReachFixture.json(projectDir).toString()
        assertContains(detail, "api/core.api is named by a build script or the build logic")
    }

    @Test
    fun `an API dump no script names is no unknown file`() {
        SmokeReachFixture.configuredModule(projectDir)
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "api/core.api", "public final class app/Calc {\n}\n")

        val result = SmokeReachFixture.run(projectDir, null, "testImpactSmokeReach")

        assertFalse(result.output.contains("unknown-file"), result.output)
    }

    private companion object {
        const val UTIL = "b/src/main/java/b/Util.java"
    }
}
