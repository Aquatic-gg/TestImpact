package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.compat.CompatMatrix
import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path
import kotlin.test.assertContains
import kotlin.test.assertEquals

class SmokeReachCompatFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @ParameterizedTest(name = "Gradle {0}")
    @MethodSource("versions")
    fun `the decision follows the tree on a reused configuration cache and the task never skips its work`(version: String) {
        SmokeReachFixture.configuredModule(projectDir)
        GitFixture.init(projectDir)
        ImpactFixture.file(projectDir, "src/test/java/app/CalcTest.java", ImpactFixture.test("CalcTest", "new Calc().add(2, 3);"))
        val arguments = arrayOf("testImpactSmokeReach", "--build-cache")

        val first = SmokeReachFixture.run(projectDir, version, *arguments)
        assertContains(first.output, "Configuration cache entry stored")
        assertEquals(TaskOutcome.SUCCESS, first.task(":testImpactSmokeReach")?.outcome, first.output)
        assertEquals("skip", SmokeReachFixture.json(projectDir)["decision"])

        val second = SmokeReachFixture.run(projectDir, version, *arguments)
        assertContains(second.output, "Reusing configuration cache")
        assertEquals(TaskOutcome.SUCCESS, second.task(":testImpactSmokeReach")?.outcome, second.output)
        assertEquals("skip", SmokeReachFixture.json(projectDir)["decision"])

        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        val third = SmokeReachFixture.run(projectDir, version, *arguments)
        assertContains(third.output, "Reusing configuration cache")
        assertEquals(TaskOutcome.SUCCESS, third.task(":testImpactSmokeReach")?.outcome, third.output)
        assertEquals("run", SmokeReachFixture.json(projectDir)["decision"])
    }

    companion object {
        @JvmStatic
        fun versions(): List<String> = CompatMatrix.versionsFor(Runtime.version().feature()).map { it.version }
    }
}
