package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.escalation.EscalationFixture
import gg.aquatic.testimpact.fallback.FallbackFixture
import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import groovy.json.JsonSlurper
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * A module with three tested classes (`Calc`, `Other`, `Third`) and `incremental` on, committed and with a history
 * marker so no scenario starts on the first-run rule. `Calc` and `Other` are the files the scenarios edit: `Other` can be
 * turned red or made to kill the test JVM.
 */
internal object IncrementalFixture {
    val all = setOf("app.CalcTest", "app.OtherTest", "app.ThirdTest")

    fun project(root: Path, incremental: Boolean = true, extra: String = "", settingsExtra: String = "") {
        val setting = if (incremental) "testImpact { incremental.set(true) }\n" else ""
        ImpactFixture.singleModule(root, extra = setting + extra, settingsExtra = settingsExtra)
        other(root, "other")
        ImpactFixture.file(
            root, "src/test/java/app/OtherTest.java",
            ImpactFixture.test("OtherTest", "org.junit.jupiter.api.Assertions.assertTrue(new Other().name().startsWith(\"other\"));"),
        )
        ImpactFixture.file(root, "src/main/java/app/Third.java", "package app;\n\npublic class Third {\n    public int value() { return 3; }\n}\n")
        ImpactFixture.file(root, "src/test/java/app/ThirdTest.java", ImpactFixture.test("ThirdTest", "new Third().value();"))
        GitFixture.init(root)
        FallbackFixture.primeHistory(root)
    }

    fun calc(root: Path, constant: Int) = ImpactFixture.file(root, "src/main/java/app/Calc.java", ImpactFixture.calc(constant))

    /** `Other` returning [name]; `bad` fails its test. */
    fun other(root: Path, name: String) = ImpactFixture.file(root, OTHER, otherSource("return \"$name\";"))

    /** `Other` that kills the JVM it runs in. */
    fun otherCrash(root: Path) = ImpactFixture.file(root, OTHER, otherSource("System.exit(1); return \"other\";"))

    private fun otherSource(body: String) = "package app;\n\npublic class Other {\n    public String name() { $body }\n}\n"

    /** Runs a green build with the results of an earlier run removed, so [ran] shows what this build ran. */
    fun run(root: Path, vararg args: String): BuildResult {
        EscalationFixture.clearResults(root)
        return FallbackFixture.build(root, *args)
    }

    /** Like [run], with [environment] added to the environment of the build. */
    fun runWithEnvironment(root: Path, environment: Map<String, String>, vararg args: String): BuildResult {
        EscalationFixture.clearResults(root)
        return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
            .withEnvironment(System.getenv() + environment)
            .withArguments(args.toList() + listOf("--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace"))
            .forwardOutput().build()
    }

    fun runAndFail(root: Path, vararg args: String): BuildResult {
        EscalationFixture.clearResults(root)
        return FallbackFixture.buildAndFail(root, *args)
    }

    /** `Calc` edited and one green `test` run: the snapshot of a run that verified exactly that. */
    fun primed(root: Path, vararg args: String): ByteArray {
        calc(root, 2)
        run(root, "test", *args)
        return checkNotNull(snapshot(root)) { "the first green run wrote no snapshot" }
    }

    fun snapshotPath(root: Path, task: String = "test"): Path = root.resolve("build/testimpact/incremental/$task.snapshot")

    fun snapshot(root: Path, task: String = "test"): ByteArray? =
        snapshotPath(root, task).takeIf(Files::exists)?.let(Files::readAllBytes)

    fun id(snapshot: ByteArray): String = SnapshotFile.id(String(snapshot, Charsets.UTF_8))

    /** The test classes whose result file the last run of [task] left. */
    fun ran(root: Path, task: String = "test"): Set<String> {
        val dir = root.resolve("build/test-results/$task")
        if (!Files.exists(dir)) return emptySet()
        return dir.listDirectoryEntries("TEST-*.xml").map { it.name.removePrefix("TEST-").removeSuffix(".xml") }.toSet()
    }

    @Suppress("UNCHECKED_CAST")
    fun reportJson(root: Path): Map<String, Any?> =
        JsonSlurper().parseText(Files.readString(root.resolve("build/reports/testimpact/report.json"))) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun reportTask(root: Path, path: String = ":test"): Map<String, Any?> =
        (reportJson(root)["tasks"] as List<Map<String, Any?>>).single { it["path"] == path }

    private const val OTHER = "src/main/java/app/Other.java"
}
